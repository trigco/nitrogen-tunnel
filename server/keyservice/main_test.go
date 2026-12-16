package main

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func testStore(t *testing.T) (*Store, string) {
	t.Helper()
	master := make([]byte, 32)
	rand.Read(master)
	token := "test-admin-token"
	sum := sha256.Sum256([]byte(token))
	cfg := &Config{AdminTokenHash: hex.EncodeToString(sum[:]), MasterKey: b64(master)}
	dir := t.TempDir()
	os.Setenv("KEYSERVICE_AUDIT", filepath.Join(dir, "audit.jsonl"))
	s, err := NewStore(cfg, filepath.Join(dir, "keys.json"))
	if err != nil {
		t.Fatal(err)
	}
	return s, token
}

func post(t *testing.T, h http.HandlerFunc, path string, body any, bearer string) (int, map[string]any) {
	t.Helper()
	enc, _ := json.Marshal(body)
	req := httptest.NewRequest("POST", path, bytes.NewReader(enc))
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	rec := httptest.NewRecorder()
	h(rec, req)
	var out map[string]any
	json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out
}

func TestRegisterFetchReplayBindingExpiry(t *testing.T) {
	s, token := testStore(t)
	profileKey := make([]byte, 32)
	rand.Read(profileKey)
	id := "np_testprofile123456"

	// No admin token -> refused.
	if code, _ := post(t, s.handleRegister, "/keyapi/v1/profiles",
		map[string]any{"profileId": id, "key": b64(profileKey)}, ""); code != 401 {
		t.Fatalf("register without token: %d", code)
	}
	if code, _ := post(t, s.handleRegister, "/keyapi/v1/profiles",
		map[string]any{"profileId": id, "key": b64(profileKey),
			"expiresAtEpochMs": time.Now().Add(time.Hour).UnixMilli()}, token); code != 200 {
		t.Fatalf("register: %d", code)
	}

	device, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	spki, _ := x509.MarshalPKIXPublicKey(&device.PublicKey)
	fetch := func(dev *ecdsa.PrivateKey, nonce []byte) (int, map[string]any) {
		sp, _ := x509.MarshalPKIXPublicKey(&dev.PublicKey)
		ts := time.Now().UnixMilli()
		nonceB64 := b64(nonce)
		digest := sha256.Sum256(fetchMessage(id, nonceB64, ts, "clean"))
		sig, _ := ecdsa.SignASN1(rand.Reader, dev, digest[:])
		return post(t, s.handleFetch, "/keyapi/v1/fetch", map[string]any{
			"profileId": id, "devicePub": b64(sp), "nonce": nonceB64,
			"timestamp": ts, "signature": b64(sig), "signals": "clean",
		}, "")
	}
	_ = spki
	nonce := make([]byte, 32)
	rand.Read(nonce)
	code, resp := fetch(device, nonce)
	if code != 200 {
		t.Fatalf("fetch: %d %v", code, resp)
	}
	// Unwrap and compare with original key.
	serverPubRaw, _ := base64.StdEncoding.DecodeString(resp["serverPub"].(string))
	pubAny, _ := x509.ParsePKIXPublicKey(serverPubRaw)
	serverEC := pubAny.(*ecdsa.PublicKey)
	curve := ecdh.P256()
	devECDH, _ := curve.NewPrivateKey(device.D.FillBytes(make([]byte, 32)))
	serverECDH, _ := curve.NewPublicKey(ecPubRawPoint(serverEC))
	shared, _ := devECDH.ECDH(serverECDH)
	wrapKey := hkdf(shared, nonce, []byte("nitrogen-wrap|"+id), 32)
	wrapped, _ := base64.StdEncoding.DecodeString(resp["wrappedKey"].(string))
	block, _ := aes.NewCipher(wrapKey)
	g, _ := cipher.NewGCM(block)
	got, err := g.Open(nil, wrapped[:12], wrapped[12:], []byte(id))
	if err != nil || !bytes.Equal(got, profileKey) {
		t.Fatalf("unwrap mismatch: %v", err)
	}
	// Replay same nonce -> refused.
	if code, _ := fetch(device, nonce); code != 401 {
		t.Fatalf("replay: %d", code)
	}
	// Other device -> refused (binding).
	other, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	nonce2 := make([]byte, 32)
	rand.Read(nonce2)
	if code, _ := fetch(other, nonce2); code != 403 {
		t.Fatalf("other device: %d", code)
	}
	// Revoke -> refused.
	post(t, s.handleRevoke, "/keyapi/v1/revoke", map[string]any{"profileId": id}, token)
	nonce3 := make([]byte, 32)
	rand.Read(nonce3)
	if code, _ := fetch(device, nonce3); code != 403 {
		t.Fatalf("revoked: %d", code)
	}
}

func TestExpiredRefused(t *testing.T) {
	s, token := testStore(t)
	key := make([]byte, 32)
	rand.Read(key)
	id := "np_expiredprofile123"
	post(t, s.handleRegister, "/keyapi/v1/profiles", map[string]any{
		"profileId": id, "key": b64(key),
		"expiresAtEpochMs": time.Now().Add(-time.Hour).UnixMilli()}, token)
	device, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	spki, _ := x509.MarshalPKIXPublicKey(&device.PublicKey)
	nonce := make([]byte, 32)
	rand.Read(nonce)
	ts := time.Now().UnixMilli()
	digest := sha256.Sum256(fetchMessage(id, b64(nonce), ts, "clean"))
	sig, _ := ecdsa.SignASN1(rand.Reader, device, digest[:])
	code, _ := post(t, s.handleFetch, "/keyapi/v1/fetch", map[string]any{
		"profileId": id, "devicePub": b64(spki), "nonce": b64(nonce),
		"timestamp": ts, "signature": b64(sig), "signals": "clean"}, "")
	if code != 403 {
		t.Fatalf("expired: %d", code)
	}
}

func TestHwidBindingEnforced(t *testing.T) {
	s, token := testStore(t)
	key := make([]byte, 32)
	rand.Read(key)
	id := "np_hwidprofile123456"
	hwid := "0123456789ABCDEF0123456789ABCDEF"
	if code, resp := post(t, s.handleRegister, "/keyapi/v1/profiles",
		map[string]any{"profileId": id, "key": b64(key),
			"boundHwid": "0123-4567-89ab-cdef-0123-4567-89ab-cdef"}, token); code != 200 {
		t.Fatalf("register bound: %d %v", code, resp)
	}
	device, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	spki, _ := x509.MarshalPKIXPublicKey(&device.PublicKey)
	fetch := func(hw string) int {
		nonce := make([]byte, 32)
		rand.Read(nonce)
		ts := time.Now().UnixMilli()
		compact, _ := normalizeHwid(hw)
		digest := sha256.Sum256(fetchMessageHwid(id, b64(nonce), ts, "clean", compact))
		sig, _ := ecdsa.SignASN1(rand.Reader, device, digest[:])
		code, _ := post(t, s.handleFetch, "/keyapi/v1/fetch", map[string]any{
			"profileId": id, "devicePub": b64(spki), "nonce": b64(nonce),
			"timestamp": ts, "signature": b64(sig), "signals": "clean",
			"hwid": hw}, "")
		return code
	}
	if code := fetch("FEDCBA9876543210FEDCBA9876543210"); code != 403 {
		t.Fatalf("wrong hwid: %d", code)
	}
	if code := fetch(""); code != 403 {
		t.Fatalf("empty hwid on bound profile: %d", code)
	}
	if code := fetch(hwid); code != 200 {
		t.Fatalf("right hwid: %d", code)
	}
	// Invalid HWID at register is refused.
	if code, _ := post(t, s.handleRegister, "/keyapi/v1/profiles",
		map[string]any{"profileId": "np_hwidbadprofile12", "key": b64(key),
			"boundHwid": "xyz"}, token); code != 400 {
		t.Fatalf("bad boundHwid register: %d", code)
	}
}
