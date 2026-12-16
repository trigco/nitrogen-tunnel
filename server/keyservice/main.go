// Nitrogen Tunnel server-key service.
//
// Stores per-profile random keys (encrypted at rest with a server
// master key) and releases a profile key only to the first device
// that binds to the profile, wrapped via ephemeral ECDH so every
// response differs and captured traffic cannot be replayed
// (nonce + timestamp + device signature, nonce cache).
//
// Config (root-only, default /etc/nitrogen-keyservice/config.json):
//   {"adminTokenHash":"<sha256 hex>","masterKey":"<base64 32 bytes>"}
// If the config is absent it is generated on first start and the
// admin token is written once to /root/nitrogen-admin-token.txt
// (0600) for the owner to copy into the app. The token itself is
// never stored, only its SHA-256 hash.
//
// Endpoints (behind Cloudflare at apk.nitrogen.bond/keyapi/):
//   POST /keyapi/v1/profiles  admin: register {profileId,key,expiresAtEpochMs,boundHwid?}
//   POST /keyapi/v1/revoke    admin: {profileId}
//   POST /keyapi/v1/fetch     device: {profileId,devicePub,nonce,timestamp,signature,hwid?}
//   GET  /keyapi/v1/health
package main

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

type Config struct {
	AdminTokenHash string `json:"adminTokenHash"`
	MasterKey      string `json:"masterKey"`
	// IntegrityMode: "warn" (default; sideloaded installs may have
	// no Play verdict), "require" (token must verify with Google),
	// "off". SignalPolicy: "flag" (default, audit only) or
	// "refuse" (root/emulator/debug/hook signals are refused).
	IntegrityMode string `json:"integrityMode,omitempty"`
	SignalPolicy  string `json:"signalPolicy,omitempty"`
	PackageName   string `json:"packageName,omitempty"`
	// Path to Google service-account JSON for Play Integrity
	// decode; required for IntegrityMode=require verification.
	ServiceAccountPath string `json:"serviceAccountPath,omitempty"`
}

type Record struct {
	IPs        []string `json:"ips,omitempty"`
	Flagged    bool     `json:"flagged,omitempty"`
	KeyEnc     string `json:"keyEnc"` // b64 iv|ciphertext under master key
	ExpiresAt  int64  `json:"expiresAtEpochMs"`
	DeviceHash string `json:"deviceHash,omitempty"`
	// SHA-256 hex of the bound HWID (compact form); "" = unbound.
	// The HWID itself is never stored.
	BoundHwidHash string `json:"boundHwidHash,omitempty"`
	Revoked    bool   `json:"revoked,omitempty"`
	CreatedAt  int64  `json:"createdAtEpochMs"`
}

type Store struct {
	mu      sync.Mutex
	path    string
	records map[string]*Record
	nonces  map[string]int64
	hits    map[string][]int64
	master  []byte
	adminH  string
	cfg     *Config
	auditPath string
}

func b64(b []byte) string { return base64.StdEncoding.EncodeToString(b) }
func unb64(s string) ([]byte, error) {
	return base64.StdEncoding.DecodeString(s)
}

func hkdf(secret, salt, info []byte, length int) []byte {
	if salt == nil {
		salt = make([]byte, sha256.Size)
	}
	extract := hmac.New(sha256.New, salt)
	extract.Write(secret)
	prk := extract.Sum(nil)
	var out, t []byte
	for i := byte(1); len(out) < length; i++ {
		h := hmac.New(sha256.New, prk)
		h.Write(t)
		h.Write(info)
		h.Write([]byte{i})
		t = h.Sum(nil)
		out = append(out, t...)
	}
	return out[:length]
}

func aesGcm(key, iv, aad, plain []byte) ([]byte, error) {
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	g, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return g.Seal(nil, iv, plain, aad), nil
}

func aesGcmOpen(key, iv, aad, ct []byte) ([]byte, error) {
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	g, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return g.Open(nil, iv, ct, aad)
}

func loadOrCreateConfig(path string) (*Config, error) {
	data, err := os.ReadFile(path)
	if err == nil {
		var c Config
		if err := json.Unmarshal(data, &c); err != nil {
			return nil, err
		}
		return &c, nil
	}
	// First start: generate master key + admin token.
	master := make([]byte, 32)
	tokenRaw := make([]byte, 24)
	if _, err := rand.Read(master); err != nil {
		return nil, err
	}
	if _, err := rand.Read(tokenRaw); err != nil {
		return nil, err
	}
	token := "nit_" + base64.RawURLEncoding.EncodeToString(tokenRaw)
	sum := sha256.Sum256([]byte(token))
	c := &Config{AdminTokenHash: hex.EncodeToString(sum[:]), MasterKey: b64(master)}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return nil, err
	}
	enc, _ := json.MarshalIndent(c, "", "  ")
	if err := os.WriteFile(path, enc, 0o600); err != nil {
		return nil, err
	}
	// Owner retrieves this once, enters it in the app, then deletes it.
	if err := os.WriteFile("/root/nitrogen-admin-token.txt", []byte(token+"\n"), 0o600); err != nil {
		log.Printf("WARN: could not write admin token file: %v", err)
	}
	log.Printf("generated config %s and /root/nitrogen-admin-token.txt", path)
	return c, nil
}

func NewStore(cfg *Config, dbPath string) (*Store, error) {
	master, err := unb64(cfg.MasterKey)
	if err != nil || len(master) != 32 {
		return nil, fmt.Errorf("masterKey must be base64 32 bytes")
	}
	s := &Store{
		path: dbPath, records: map[string]*Record{},
		nonces: map[string]int64{}, hits: map[string][]int64{},
		master: master, adminH: cfg.AdminTokenHash, cfg: cfg,
		auditPath: envOr("KEYSERVICE_AUDIT", "/var/log/nitrogen-keyservice/audit.jsonl"),
	}
	if data, err := os.ReadFile(dbPath); err == nil {
		if err := json.Unmarshal(data, &s.records); err != nil {
			return nil, err
		}
	}
	return s, nil
}

func (s *Store) saveLocked() error {
	if err := os.MkdirAll(filepath.Dir(s.path), 0o700); err != nil {
		return err
	}
	enc, _ := json.MarshalIndent(s.records, "", "  ")
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, enc, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.path)
}

func (s *Store) rateOK(key string, limit int, windowMs int64) bool {
	now := time.Now().UnixMilli()
	s.mu.Lock()
	defer s.mu.Unlock()
	var kept []int64
	for _, t := range s.hits[key] {
		if now-t < windowMs {
			kept = append(kept, t)
		}
	}
	if len(kept) >= limit {
		s.hits[key] = kept
		return false
	}
	s.hits[key] = append(kept, now)
	return true
}

func (s *Store) isAdmin(r *http.Request) bool {
	auth := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	if auth == "" {
		return false
	}
	sum := sha256.Sum256([]byte(auth))
	return subtle.ConstantTimeCompare([]byte(hex.EncodeToString(sum[:])), []byte(s.adminH)) == 1
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func readJSON(r *http.Request, v any) error {
	defer r.Body.Close()
	return json.NewDecoder(http.MaxBytesReader(nil, r.Body, 64*1024)).Decode(v)
}

func validID(id string) bool {
	if len(id) < 16 || len(id) > 64 {
		return false
	}
	for _, c := range id {
		if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_') {
			return false
		}
	}
	return true
}

// normalizeHwid strips grouping and uppercases; returns "" for
// empty input and ok=false for anything that is not 32 hex chars.
func normalizeHwid(raw string) (string, bool) {
	var b strings.Builder
	for _, c := range strings.ToUpper(raw) {
		if c == '-' || c == ' ' || c == '\t' {
			continue
		}
		if !(c >= '0' && c <= '9' || c >= 'A' && c <= 'F') {
			return "", false
		}
		b.WriteRune(c)
	}
	out := b.String()
	if out == "" {
		return "", true
	}
	if len(out) != 32 {
		return "", false
	}
	return out, true
}

func hwidHash(compact string) string {
	sum := sha256.Sum256([]byte("nitrogen-hwid|" + compact))
	return hex.EncodeToString(sum[:])
}

func (s *Store) handleRegister(w http.ResponseWriter, r *http.Request) {
	if !s.isAdmin(r) {
		writeJSON(w, 401, map[string]string{"error": "admin token required"})
		return
	}
	var req struct {
		ProfileID string `json:"profileId"`
		Key       string `json:"key"`
		ExpiresAt int64  `json:"expiresAtEpochMs"`
		BoundHwid string `json:"boundHwid,omitempty"`
	}
	if err := readJSON(r, &req); err != nil || !validID(req.ProfileID) {
		writeJSON(w, 400, map[string]string{"error": "bad request"})
		return
	}
	boundHwid, hwidOK := normalizeHwid(req.BoundHwid)
	if !hwidOK {
		writeJSON(w, 400, map[string]string{"error": "boundHwid must be a 32-hex HWID"})
		return
	}
	key, err := unb64(req.Key)
	if err != nil || len(key) != 32 {
		writeJSON(w, 400, map[string]string{"error": "key must be base64 32 bytes"})
		return
	}
	iv := make([]byte, 12)
	rand.Read(iv)
	ct, err := aesGcm(s.master, iv, []byte(req.ProfileID), key)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "encrypt failed"})
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, exists := s.records[req.ProfileID]; exists {
		writeJSON(w, 409, map[string]string{"error": "profile id already registered"})
		return
	}
	rec := &Record{
		KeyEnc: b64(append(iv, ct...)), ExpiresAt: req.ExpiresAt,
		CreatedAt: time.Now().UnixMilli(),
	}
	if boundHwid != "" {
		rec.BoundHwidHash = hwidHash(boundHwid)
	}
	s.records[req.ProfileID] = rec
	if err := s.saveLocked(); err != nil {
		writeJSON(w, 500, map[string]string{"error": "save failed"})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "profileId": req.ProfileID})
}

func (s *Store) handleRevoke(w http.ResponseWriter, r *http.Request) {
	if !s.isAdmin(r) {
		writeJSON(w, 401, map[string]string{"error": "admin token required"})
		return
	}
	var req struct {
		ProfileID string `json:"profileId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeJSON(w, 400, map[string]string{"error": "bad request"})
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	rec, ok := s.records[req.ProfileID]
	if !ok {
		writeJSON(w, 404, map[string]string{"error": "unknown profile"})
		return
	}
	rec.Revoked = true
	s.saveLocked()
	writeJSON(w, 200, map[string]any{"ok": true})
}

// fetchMessage is the exact byte string the device signs
// (anti-abuse signals are inside the signature, cannot be stripped).
func fetchMessage(profileID, nonce string, timestamp int64, signals string) []byte {
	return []byte(fmt.Sprintf("nitrogen-fetch|%s|%s|%d|%s", profileID, nonce, timestamp, signals))
}

// fetchMessageHwid is the v0.8.14 signed message: the device HWID
// is inside the signature, so it cannot be swapped in transit.
func fetchMessageHwid(profileID, nonce string, timestamp int64, signals, hwid string) []byte {
	return []byte(fmt.Sprintf("nitrogen-fetch|%s|%s|%d|%s|%s", profileID, nonce, timestamp, signals, hwid))
}

func (s *Store) audit(event string, fields map[string]any) {
	fields["event"] = event
	fields["time"] = time.Now().UnixMilli()
	enc, _ := json.Marshal(fields)
	os.MkdirAll(filepath.Dir(s.auditPath), 0o700)
	if f, err := os.OpenFile(s.auditPath, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600); err == nil {
		f.Write(append(enc, '\n'))
		f.Close()
	}
	log.Printf("audit %s %s", event, enc)
}

func (s *Store) handleFetch(w http.ResponseWriter, r *http.Request) {
	ip := r.Header.Get("CF-Connecting-IP")
	if ip == "" {
		ip = r.RemoteAddr
	}
	if !s.rateOK("fetch:"+ip, 30, 60_000) {
		writeJSON(w, 429, map[string]string{"error": "too many requests"})
		return
	}
	var req struct {
		ProfileID string `json:"profileId"`
		DevicePub string `json:"devicePub"` // b64 SPKI EC P-256
		Nonce     string `json:"nonce"`     // b64 32 random bytes
		Timestamp int64  `json:"timestamp"`
		Signature string `json:"signature"` // b64 ECDSA-SHA256 ASN.1
		Signals   string `json:"signals"`
		Integrity string `json:"integrityToken"`
		Hwid      string `json:"hwid,omitempty"`
	}
	if err := readJSON(r, &req); err != nil || !validID(req.ProfileID) {
		writeJSON(w, 400, map[string]string{"error": "bad request"})
		return
	}
	now := time.Now().UnixMilli()
	if diff := now - req.Timestamp; diff > 120_000 || diff < -120_000 {
		writeJSON(w, 400, map[string]string{"error": "timestamp out of window"})
		return
	}
	nonceRaw, err := unb64(req.Nonce)
	if err != nil || len(nonceRaw) < 24 {
		writeJSON(w, 400, map[string]string{"error": "bad nonce"})
		return
	}
	pubRaw, err := unb64(req.DevicePub)
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": "bad device key"})
		return
	}
	pubAny, err := x509.ParsePKIXPublicKey(pubRaw)
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": "bad device key"})
		return
	}
	ecPub, ok := pubAny.(*ecdsa.PublicKey)
	if !ok {
		writeJSON(w, 400, map[string]string{"error": "device key must be EC"})
		return
	}
	sig, err := unb64(req.Signature)
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": "bad signature"})
		return
	}
	hwid, hwidOK := normalizeHwid(req.Hwid)
	if !hwidOK {
		writeJSON(w, 400, map[string]string{"error": "bad hwid"})
		return
	}
	digest := sha256.Sum256(fetchMessageHwid(req.ProfileID, req.Nonce, req.Timestamp, req.Signals, hwid))
	sigOK := ecdsa.VerifyASN1(ecPub, digest[:], sig)
	if !sigOK && hwid == "" {
		// Legacy clients (pre-v0.8.14) sign without HWID. Safe:
		// a HWID-bound record still refuses an empty HWID below.
		legacy := sha256.Sum256(fetchMessage(req.ProfileID, req.Nonce, req.Timestamp, req.Signals))
		sigOK = ecdsa.VerifyASN1(ecPub, legacy[:], sig)
	}
	if !sigOK {
		writeJSON(w, 401, map[string]string{"error": "signature verification failed"})
		return
	}
	deviceHashB := sha256.Sum256(pubRaw)
	deviceHash := hex.EncodeToString(deviceHashB[:])
	// Anti-abuse policy.
	signals := req.Signals
	if signals == "" {
		signals = "missing"
	}
	if s.cfg.SignalPolicy == "refuse" && signals != "clean" {
		s.audit("fetch_refused_signals", map[string]any{"profileId": req.ProfileID, "ip": ip, "signals": signals})
		writeJSON(w, 403, map[string]string{"error": "device integrity check failed"})
		return
	}
	switch s.cfg.IntegrityMode {
	case "require":
		ok, verdict := verifyPlayIntegrity(s.cfg, req.Integrity, req.ProfileID, req.Nonce)
		if !ok {
			s.audit("fetch_refused_integrity", map[string]any{"profileId": req.ProfileID, "ip": ip, "verdict": verdict})
			writeJSON(w, 403, map[string]string{"error": "app integrity verification failed"})
			return
		}
	case "off":
	default: // warn: log presence/absence, never refuse (sideload reality)
		if req.Integrity == "" {
			s.audit("fetch_no_integrity_token", map[string]any{"profileId": req.ProfileID, "ip": ip, "signals": signals})
		}
	}

	s.mu.Lock()
	// Anti-replay: each nonce usable once (kept 10 minutes).
	for n, t := range s.nonces {
		if now-t > 600_000 {
			delete(s.nonces, n)
		}
	}
	nonceKey := req.ProfileID + "|" + req.Nonce
	if _, seen := s.nonces[nonceKey]; seen {
		s.mu.Unlock()
		writeJSON(w, 401, map[string]string{"error": "replay detected"})
		return
	}
	s.nonces[nonceKey] = now
	rec, ok := s.records[req.ProfileID]
	if !ok {
		s.mu.Unlock()
		writeJSON(w, 404, map[string]string{"error": "unknown profile"})
		return
	}
	if rec.Revoked {
		s.mu.Unlock()
		writeJSON(w, 403, map[string]string{"error": "profile revoked"})
		return
	}
	if rec.ExpiresAt > 0 && now > rec.ExpiresAt {
		s.mu.Unlock()
		writeJSON(w, 403, map[string]string{"error": "profile expired"})
		return
	}
	if rec.BoundHwidHash != "" &&
		(hwid == "" || subtle.ConstantTimeCompare(
			[]byte(rec.BoundHwidHash), []byte(hwidHash(hwid))) != 1) {
		s.audit("fetch_refused_hwid", map[string]any{"profileId": req.ProfileID, "ip": ip})
		s.mu.Unlock()
		writeJSON(w, 403, map[string]string{"error": "hwid mismatch"})
		return
	}
	if rec.DeviceHash == "" {
		rec.DeviceHash = deviceHash
		s.saveLocked()
	} else if subtle.ConstantTimeCompare([]byte(rec.DeviceHash), []byte(deviceHash)) != 1 {
		s.mu.Unlock()
		writeJSON(w, 403, map[string]string{"error": "profile is bound to another device"})
		return
	}
	seenIP := false
	for _, x := range rec.IPs {
		if x == ip {
			seenIP = true
		}
	}
	if !seenIP {
		rec.IPs = append(rec.IPs, ip)
		if len(rec.IPs) > 5 && !rec.Flagged {
			rec.Flagged = true
			s.audit("anomaly_many_ips", map[string]any{"profileId": req.ProfileID, "ips": len(rec.IPs)})
		}
		s.saveLocked()
	}
	if signals != "clean" {
		rec.Flagged = true
		s.audit("fetch_flagged_signals", map[string]any{"profileId": req.ProfileID, "ip": ip, "signals": signals})
	}
	keyEnc := rec.KeyEnc
	expiresAt := rec.ExpiresAt
	s.mu.Unlock()

	encRaw, err := unb64(keyEnc)
	if err != nil || len(encRaw) < 13 {
		writeJSON(w, 500, map[string]string{"error": "stored key damaged"})
		return
	}
	profileKey, err := aesGcmOpen(s.master, encRaw[:12], []byte(req.ProfileID), encRaw[12:])
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "stored key damaged"})
		return
	}
	// Ephemeral ECDH wrap: fresh server keypair + IV every fetch,
	// so captured responses are useless for another device/request.
	curve := ecdh.P256()
	serverPriv, err := curve.GenerateKey(rand.Reader)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "key generation failed"})
		return
	}
	deviceECDH, err := curve.NewPublicKey(ecPubRawPoint(ecPub))
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": "device key must be P-256"})
		return
	}
	shared, err := serverPriv.ECDH(deviceECDH)
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": "ecdh failed"})
		return
	}
	wrapKey := hkdf(shared, nonceRaw, []byte("nitrogen-wrap|"+req.ProfileID), 32)
	iv := make([]byte, 12)
	rand.Read(iv)
	wrapped, err := aesGcm(wrapKey, iv, []byte(req.ProfileID), profileKey)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "wrap failed"})
		return
	}
	sx, sy := elliptic.Unmarshal(elliptic.P256(), serverPriv.PublicKey().Bytes())
	if sx == nil {
		writeJSON(w, 500, map[string]string{"error": "server key encode failed"})
		return
	}
	serverPubSPKI, err := x509.MarshalPKIXPublicKey(&ecdsa.PublicKey{Curve: elliptic.P256(), X: sx, Y: sy})
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "server key encode failed"})
		return
	}
	// Short-lived signed token (HMAC with master key) for audit/revalidation.
	tokenExp := now + 24*3600*1000
	mac := hmac.New(sha256.New, s.master)
	fmt.Fprintf(mac, "%s|%s|%d", req.ProfileID, deviceHash, tokenExp)
	token := b64([]byte(fmt.Sprintf("%d.%s", tokenExp, hex.EncodeToString(mac.Sum(nil)))))
	s.audit("fetch_ok", map[string]any{"profileId": req.ProfileID, "ip": ip, "signals": signals})
	writeJSON(w, 200, map[string]any{
		"serverPub":        b64(serverPubSPKI),
		"wrappedKey":       b64(append(iv, wrapped...)),
		"token":            token,
		"tokenExpiresAt":   tokenExp,
		"expiresAtEpochMs": expiresAt,
		"serverTime":       now,
	})
}

func ecPubRawPoint(pub *ecdsa.PublicKey) []byte {
	// Uncompressed point 0x04|X|Y (32-byte coordinates, P-256).
	out := make([]byte, 65)
	out[0] = 0x04
	pub.X.FillBytes(out[1:33])
	pub.Y.FillBytes(out[33:65])
	return out
}

func main() {
	cfgPath := envOr("KEYSERVICE_CONFIG", "/etc/nitrogen-keyservice/config.json")
	dbPath := envOr("KEYSERVICE_DB", "/var/lib/nitrogen-keyservice/keys.json")
	addr := envOr("KEYSERVICE_ADDR", "127.0.0.1:8787")
	cfg, err := loadOrCreateConfig(cfgPath)
	if err != nil {
		log.Fatalf("config: %v", err)
	}
	store, err := NewStore(cfg, dbPath)
	if err != nil {
		log.Fatalf("store: %v", err)
	}
	mux := http.NewServeMux()
	mux.HandleFunc("POST /keyapi/v1/profiles", store.handleRegister)
	mux.HandleFunc("POST /keyapi/v1/revoke", store.handleRevoke)
	mux.HandleFunc("POST /keyapi/v1/fetch", store.handleFetch)
	mux.HandleFunc("GET /keyapi/v1/health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, 200, map[string]any{"ok": true, "time": time.Now().UnixMilli()})
	})
	log.Printf("nitrogen-keyservice listening on %s", addr)
	log.Fatal(http.ListenAndServe(addr, mux))
}

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
