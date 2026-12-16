package main

// Play Integrity verification via Google's decodeIntegrityToken API.
// Needs a Google Cloud service account with Play Integrity API access
// (owner creates it in Play Console / Google Cloud and points
// serviceAccountPath at the JSON key, root-only). Without it, and
// for sideloaded installs that may receive no verdict, the server
// runs in "warn" mode: tokens are logged, fetches are not refused.

import (
	"bytes"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"
)

type serviceAccount struct {
	ClientEmail string `json:"client_email"`
	PrivateKey  string `json:"private_key"`
	TokenURI    string `json:"token_uri"`
}

func b64url(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }

func googleAccessToken(saPath string) (string, error) {
	data, err := os.ReadFile(saPath)
	if err != nil {
		return "", err
	}
	var sa serviceAccount
	if err := json.Unmarshal(data, &sa); err != nil {
		return "", err
	}
	block, _ := pem.Decode([]byte(sa.PrivateKey))
	if block == nil {
		return "", fmt.Errorf("bad service account key")
	}
	keyAny, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return "", err
	}
	rsaKey, ok := keyAny.(*rsa.PrivateKey)
	if !ok {
		return "", fmt.Errorf("service account key must be RSA")
	}
	now := time.Now().Unix()
	header := b64url([]byte(`{"alg":"RS256","typ":"JWT"}`))
	claims, _ := json.Marshal(map[string]any{
		"iss":   sa.ClientEmail,
		"scope": "https://www.googleapis.com/auth/playintegrity",
		"aud":   sa.TokenURI,
		"iat":   now,
		"exp":   now + 3600,
	})
	signing := header + "." + b64url(claims)
	digest := sha256.Sum256([]byte(signing))
	sig, err := rsa.SignPKCS1v15(rand.Reader, rsaKey, crypto.SHA256, digest[:])
	if err != nil {
		return "", err
	}
	form := url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"},
		"assertion":  {signing + "." + b64url(sig)},
	}
	resp, err := http.PostForm(sa.TokenURI, form)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	var tok struct {
		AccessToken string `json:"access_token"`
	}
	if err := json.Unmarshal(body, &tok); err != nil || tok.AccessToken == "" {
		return "", fmt.Errorf("oauth token exchange failed: %s", body)
	}
	return tok.AccessToken, nil
}

// verifyPlayIntegrity returns (ok, verdictSummary).
func verifyPlayIntegrity(cfg *Config, token, profileID, nonceB64 string) (bool, string) {
	if token == "" {
		return false, "no token (sideloaded or Play unavailable)"
	}
	if cfg.ServiceAccountPath == "" || cfg.PackageName == "" {
		return false, "server not configured for integrity verification"
	}
	access, err := googleAccessToken(cfg.ServiceAccountPath)
	if err != nil {
		return false, "oauth: " + err.Error()
	}
	payload, _ := json.Marshal(map[string]string{"integrity_token": token})
	apiURL := "https://playintegrity.googleapis.com/v1/" + cfg.PackageName + ":decodeIntegrityToken"
	req, _ := http.NewRequest("POST", apiURL, bytes.NewReader(payload))
	req.Header.Set("Authorization", "Bearer "+access)
	req.Header.Set("Content-Type", "application/json")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return false, err.Error()
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	var decoded struct {
		TokenPayloadExternal struct {
			RequestDetails struct {
				RequestPackageName string `json:"requestPackageName"`
				Nonce              string `json:"nonce"`
			} `json:"requestDetails"`
			AppIntegrity struct {
				AppRecognitionVerdict string `json:"appRecognitionVerdict"`
			} `json:"appIntegrity"`
			DeviceIntegrity struct {
				DeviceRecognitionVerdict []string `json:"deviceRecognitionVerdict"`
			} `json:"deviceIntegrity"`
		} `json:"tokenPayloadExternal"`
	}
	if err := json.Unmarshal(body, &decoded); err != nil {
		return false, "decode response unparsable"
	}
	p := decoded.TokenPayloadExternal
	// Nonce must be sha256(profileId|nonce) as set by the app.
	nonceRaw, _ := base64.StdEncoding.DecodeString(nonceB64)
	expect := sha256.Sum256(append([]byte(profileID+"|"), nonceRaw...))
	if p.RequestDetails.Nonce != b64url(expect[:]) {
		return false, "nonce mismatch"
	}
	if p.RequestDetails.RequestPackageName != cfg.PackageName {
		return false, "package mismatch"
	}
	verdict := p.AppIntegrity.AppRecognitionVerdict + "/" +
		strings.Join(p.DeviceIntegrity.DeviceRecognitionVerdict, ",")
	if p.AppIntegrity.AppRecognitionVerdict != "PLAY_RECOGNIZED" {
		return false, verdict
	}
	for _, v := range p.DeviceIntegrity.DeviceRecognitionVerdict {
		if v == "MEETS_DEVICE_INTEGRITY" || v == "MEETS_STRONG_INTEGRITY" {
			return true, verdict
		}
	}
	return false, verdict
}
