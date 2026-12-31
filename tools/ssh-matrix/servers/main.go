// Local interop test servers for the Nitrogen SSH matrix.
// One process hosts: real SSH servers (x/crypto/ssh) with
// ed25519/rsa/ecdsa host keys, keyboard-interactive-only and
// legacy-kex variants; payload fronts (101/200/silent/raw);
// HTTP CONNECT proxy (plain/auth/101-payload); SOCKS5/4;
// TLS fronts (stunnel banner-first, 101-inside-TLS,
// CONNECT-inside-TLS, WS-TLS, first-byte-deadline); plain WS
// fronts (framed/raw-101/200/ping-first); badvpn-udpgw;
// TCP/UDP echo. Observations (SNI, ALPN, payload text, chunk
// gaps, auth headers) are exposed on a control HTTP port.
//
// Test credentials are local-only constants, generated keys
// are passed in by run.sh. Never point this at a network.
package main

import (
	"bufio"
	"bytes"
	"crypto"
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha1"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"encoding/pem"
	"flag"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"
	"golang.org/x/sys/unix"
)

const (
	sshUser   = "nitro"
	sshPass   = "test-pass-123"
	proxyUser = "nitroproxy"
	proxyPass = "proxypass"
)

var (
	obsMu sync.Mutex
	obs   = map[string]string{}
	ports = map[string]int{}
)

func setObs(name, val string) {
	obsMu.Lock()
	obs[name] = val
	obsMu.Unlock()
}
func addObs(name, val string) {
	obsMu.Lock()
	obs[name] += val
	obsMu.Unlock()
}

func listen(name string) net.Listener {
	ln, err := net.Listen("tcp", "[::1]:0")
	if err != nil {
		panic(err)
	}
	ports[name] = ln.Addr().(*net.TCPAddr).Port
	return ln
}

func listen6(name string) net.Listener {
	ln, err := net.Listen("tcp", "[::1]:0")
	if err != nil {
		panic(err)
	}
	ports[name] = ln.Addr().(*net.TCPAddr).Port
	return ln
}

func serve(ln net.Listener, h func(net.Conn)) {
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go h(c)
		}
	}()
}

func splice(a, b net.Conn) {
	done := make(chan struct{}, 2)
	go func() { io.Copy(b, a); done <- struct{}{} }()
	go func() { io.Copy(a, b); done <- struct{}{} }()
	<-done
	a.Close()
	b.Close()
	<-done
}

func dialSplice(c net.Conn, addr string) {
	up, err := dialTCP(addr)
	if err != nil {
		c.Close()
		return
	}
	splice(c, up)
}

func addrOf(name string) string {
	return fmt.Sprintf("[::1]:%d", ports[name])
}

// dialTCP dials a client-supplied target, rewriting IPv4
// loopback/localhost to [::1] (VM intercepts 127.0.0.1 and
// every test listener is on ::1). Test-server only.
func dialTCP(addr string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(addr)
	if err == nil && (host == "127.0.0.1" || host == "localhost") {
		addr = net.JoinHostPort("::1", port)
	}
	return net.Dial("tcp", addr)
}

// readHeaders reads until CRLFCRLF (or LFLF), recording chunk
// arrival gaps so [split]/[delay_split] timing is observable.
func readHeaders(c net.Conn, obsName string) (string, []byte, error) {
	c.SetReadDeadline(time.Now().Add(15 * time.Second))
	defer c.SetReadDeadline(time.Time{})
	var buf bytes.Buffer
	tmp := make([]byte, 4096)
	var gaps []string
	last := time.Now()
	for {
		n, err := c.Read(tmp)
		if n > 0 {
			now := time.Now()
			if buf.Len() > 0 {
				gaps = append(gaps, strconv.FormatInt(now.Sub(last).Milliseconds(), 10))
			}
			last = now
			buf.Write(tmp[:n])
			data := buf.Bytes()
			if i := bytes.Index(data, []byte("\r\n\r\n")); i >= 0 {
				setObs(obsName, fmt.Sprintf("gaps=%s req=%q", strings.Join(gaps, ","), string(data[:i+4])))
				return string(data[:i+4]), data[i+4:], nil
			}
			if i := bytes.Index(data, []byte("\n\n")); i >= 0 {
				setObs(obsName, fmt.Sprintf("gaps=%s req=%q", strings.Join(gaps, ","), string(data[:i+2])))
				return string(data[:i+2]), data[i+2:], nil
			}
			if buf.Len() > 65536 {
				return "", nil, fmt.Errorf("headers too large")
			}
		}
		if err != nil {
			return "", nil, err
		}
	}
}

// spliceWithPending splices c (with already-read pending
// bytes for upstream) to addr.
func spliceWithPending(c net.Conn, pending []byte, addr string) {
	up, err := dialTCP(addr)
	if err != nil {
		c.Close()
		return
	}
	if len(pending) > 0 {
		up.Write(pending)
	}
	splice(c, up)
}

// ---- SSH servers -------------------------------------------------

type directTCPIP struct {
	Host string
	Port uint32
	Orig string
	OPort uint32
}

func sshServer(ln net.Listener, cfg *ssh.ServerConfig) {
	serve(ln, func(c net.Conn) {
		sc, chans, reqs, err := ssh.NewServerConn(c, cfg)
		if err != nil {
			return
		}
		_ = sc
		go func() {
			for r := range reqs {
				r.Reply(true, nil)
			}
		}()
		for ch := range chans {
			if ch.ChannelType() != "direct-tcpip" {
				ch.Reject(ssh.UnknownChannelType, "only direct-tcpip")
				continue
			}
			var p directTCPIP
			if err := ssh.Unmarshal(ch.ExtraData(), &p); err != nil {
				ch.Reject(ssh.ConnectionFailed, "bad payload")
				continue
			}
			target := net.JoinHostPort(p.Host, strconv.Itoa(int(p.Port)))
			up, err := dialTCP(target)
			if err != nil {
				ch.Reject(ssh.ConnectionFailed, err.Error())
				continue
			}
			channel, _, err := ch.Accept()
			if err != nil {
				up.Close()
				continue
			}
			go func() {
				done := make(chan struct{}, 2)
				go func() { io.Copy(up, channel); done <- struct{}{} }()
				go func() { io.Copy(channel, up); done <- struct{}{} }()
				<-done
				channel.Close()
				up.Close()
				<-done
			}()
		}
	})
}

func hostSigner(key crypto.Signer) ssh.Signer {
	s, err := ssh.NewSignerFromKey(key)
	if err != nil {
		panic(err)
	}
	return s
}

func main() {
	authKeysFile := flag.String("authkeys", "", "file of authorized public keys")
	flag.Parse()

	var authorized []ssh.PublicKey
	if *authKeysFile != "" {
		data, err := os.ReadFile(*authKeysFile)
		if err != nil {
			panic(err)
		}
		for _, line := range strings.Split(string(data), "\n") {
			line = strings.TrimSpace(line)
			if line == "" {
				continue
			}
			pk, _, _, _, err := ssh.ParseAuthorizedKey([]byte(line))
			if err != nil {
				panic(err)
			}
			authorized = append(authorized, pk)
		}
	}

	_, edKey, _ := ed25519.GenerateKey(rand.Reader)
	rsaKey, _ := rsa.GenerateKey(rand.Reader, 2048)
	ecKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)

	passCb := func(m ssh.ConnMetadata, pw []byte) (*ssh.Permissions, error) {
		if m.User() == sshUser && string(pw) == sshPass {
			return nil, nil
		}
		return nil, fmt.Errorf("bad password")
	}
	kbCb := func(m ssh.ConnMetadata, client ssh.KeyboardInteractiveChallenge) (*ssh.Permissions, error) {
		answers, err := client("", "", []string{"Password: "}, []bool{false})
		if err != nil {
			return nil, err
		}
		if m.User() == sshUser && len(answers) == 1 && answers[0] == sshPass {
			return nil, nil
		}
		return nil, fmt.Errorf("bad kbint")
	}
	pubCb := func(m ssh.ConnMetadata, key ssh.PublicKey) (*ssh.Permissions, error) {
		for _, a := range authorized {
			if bytes.Equal(a.Marshal(), key.Marshal()) && m.User() == sshUser {
				return nil, nil
			}
		}
		return nil, fmt.Errorf("bad key")
	}

	mkCfg := func(signer ssh.Signer, pass, kb, pub bool) *ssh.ServerConfig {
		cfg := &ssh.ServerConfig{ServerVersion: "SSH-2.0-NitrogenMatrix"}
		if pass {
			cfg.PasswordCallback = passCb
		}
		if kb {
			cfg.KeyboardInteractiveCallback = kbCb
		}
		if pub {
			cfg.PublicKeyCallback = pubCb
		}
		cfg.AddHostKey(signer)
		return cfg
	}

	edCfg := mkCfg(hostSigner(edKey), true, true, true)
	sshServer(listen("sshEd"), edCfg)
	sshServer(listen6("sshEd6"), edCfg)
	sshServer(listen("sshRsa"), mkCfg(hostSigner(rsaKey), true, true, true))
	sshServer(listen("sshEcdsa"), mkCfg(hostSigner(ecKey), true, true, true))
	sshServer(listen("sshKb"), mkCfg(hostSigner(edKey), false, true, false))
	legacy := mkCfg(hostSigner(rsaKey), true, false, false)
	legacy.Config.KeyExchanges = []string{"diffie-hellman-group14-sha1"}
	legacy.Config.Ciphers = []string{"aes128-cbc"}
	legacy.Config.MACs = []string{"hmac-sha1"}
	sshServer(listen("sshLegacy"), legacy)

	// TCP echo
	serve(listen("echo"), func(c net.Conn) {
		io.Copy(c, c)
		c.Close()
	})

	sshAddr := addrOf("sshEd")

	// ---- payload fronts (direct+payload / proxy+payload) ----
	payloadFront := func(name, reply string) {
		serve(listen(name), func(c net.Conn) {
			_, pending, err := readHeaders(c, name)
			if err != nil {
				c.Close()
				return
			}
			if reply != "" {
				c.Write([]byte(reply))
			}
			spliceWithPending(c, pending, sshAddr)
		})
	}
	payloadFront("payload101", "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n")
	payloadFront("payload200", "HTTP/1.1 200 Connection Established\r\n\r\n")
	payloadFront("payloadSilent", "")
	// 100 Continue then final 200 (RFC 9110 interim response).
	serve(listen("payload100"), func(c net.Conn) {
		_, pending, err := readHeaders(c, "payload100")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 100 Continue\r\n\r\n"))
		time.Sleep(50 * time.Millisecond)
		c.Write([]byte("HTTP/1.1 200 Connection Established\r\n\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	// 101 headers with NO blank line; SSH banner follows.
	serve(listen("payload101NoBlank"), func(c net.Conn) {
		_, pending, err := readHeaders(c, "payload101NoBlank")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	// LF-only response headers, banner glued after blank LF.
	serve(listen("payloadLf"), func(c net.Conn) {
		_, pending, err := readHeaders(c, "payloadLf")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\nUpgrade: websocket\n\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	// 101 + pre-banner line before the SSH banner.
	serve(listen("payloadPreBanner"), func(c net.Conn) {
		_, pending, err := readHeaders(c, "payloadPreBanner")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\nWelcome to matrix\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	// Strict proxy-auth front: the Proxy-Authorization header
	// must be its own exact line (catches CRLF glue where the
	// next header is appended to the credentials).
	serve(listen("proxy101StrictAuth"), func(c net.Conn) {
		req, pending, err := readHeaders(c, "proxy101StrictAuth")
		if err != nil {
			c.Close()
			return
		}
		want := "Proxy-Authorization: Basic " +
			base64.StdEncoding.EncodeToString([]byte(proxyUser+":"+proxyPass))
		ok := false
		for _, line := range strings.Split(req, "\r\n") {
			if line == want {
				ok = true
			}
		}
		if !ok {
			c.Write([]byte("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n"))
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	// Raw non-HTTP payload: swallow first chunk(s) for 400ms.
	serve(listen("payloadRaw"), func(c net.Conn) {
		c.SetReadDeadline(time.Now().Add(400 * time.Millisecond))
		tmp := make([]byte, 4096)
		var got bytes.Buffer
		for {
			n, err := c.Read(tmp)
			if n > 0 {
				got.Write(tmp[:n])
			}
			if err != nil {
				break
			}
		}
		c.SetReadDeadline(time.Time{})
		setObs("payloadRaw", fmt.Sprintf("req=%q", got.String()))
		dialSplice(c, sshAddr)
	})

	// ---- HTTP CONNECT proxy ----
	connectProxy := func(name string, requireAuth bool, reply101 bool) {
		serve(listen(name), func(c net.Conn) {
			req, pending, err := readHeaders(c, name)
			if err != nil {
				c.Close()
				return
			}
			if requireAuth {
				want := "Proxy-Authorization: Basic " +
					base64.StdEncoding.EncodeToString([]byte(proxyUser+":"+proxyPass))
				if !strings.Contains(req, want) {
					c.Write([]byte("HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic\r\n\r\n"))
					c.Close()
					return
				}
			}
			fields := strings.Fields(strings.SplitN(req, "\r\n", 2)[0])
			if len(fields) < 2 || fields[0] != "CONNECT" {
				c.Write([]byte("HTTP/1.1 405 Method Not Allowed\r\n\r\n"))
				c.Close()
				return
			}
			up, err := dialTCP(fields[1])
			if err != nil {
				c.Write([]byte("HTTP/1.1 502 Bad Gateway\r\n\r\n"))
				c.Close()
				return
			}
			if reply101 {
				c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
			} else {
				c.Write([]byte("HTTP/1.1 200 Connection Established\r\n\r\n"))
			}
			if len(pending) > 0 {
				up.Write(pending)
			}
			splice(c, up)
		})
	}
	connectProxy("connectProxy", false, false)
	// Same CONNECT proxy bound on [::1] (IPv6 proxy host).
	serve(listen6("connectProxy6"), func(c net.Conn) {
		req, pending, err := readHeaders(c, "connectProxy6")
		if err != nil {
			c.Close()
			return
		}
		fields := strings.Fields(strings.SplitN(req, "\r\n", 2)[0])
		if len(fields) < 2 || fields[0] != "CONNECT" {
			c.Close()
			return
		}
		up, err := dialTCP(fields[1])
		if err != nil {
			c.Write([]byte("HTTP/1.1 502 Bad Gateway\r\n\r\n"))
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 200 Connection Established\r\n\r\n"))
		if len(pending) > 0 {
			up.Write(pending)
		}
		splice(c, up)
	})
	connectProxy("connectProxyAuth", true, false)
	connectProxy("connectProxy101", false, true)

	// Proxy+payload 101 front: any HTTP request -> 101 + SSH.
	payloadFront("proxy101", "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n")
	// Proxy+payload auth front.
	serve(listen("proxy101Auth"), func(c net.Conn) {
		req, pending, err := readHeaders(c, "proxy101Auth")
		if err != nil {
			c.Close()
			return
		}
		want := "Proxy-Authorization: Basic " +
			base64.StdEncoding.EncodeToString([]byte(proxyUser+":"+proxyPass))
		if !strings.Contains(req, want) {
			c.Write([]byte("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n"))
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})

	// ---- SOCKS5 ----
	socks5 := func(name string, requireAuth bool) {
		ln := listen(name)
		if strings.HasSuffix(name, "6") {
			ln.Close()
			ln = listen6(name)
		}
		serve(ln, func(c net.Conn) {
			defer c.Close()
			r := bufio.NewReader(c)
			head := make([]byte, 2)
			if _, err := io.ReadFull(r, head); err != nil || head[0] != 5 {
				return
			}
			methods := make([]byte, int(head[1]))
			io.ReadFull(r, methods)
			setObs(name, fmt.Sprintf("methods=%v", methods))
			if requireAuth {
				c.Write([]byte{5, 2})
				ver := make([]byte, 1)
				io.ReadFull(r, ver)
				ul := make([]byte, 1)
				io.ReadFull(r, ul)
				user := make([]byte, int(ul[0]))
				io.ReadFull(r, user)
				pl := make([]byte, 1)
				io.ReadFull(r, pl)
				pass := make([]byte, int(pl[0]))
				io.ReadFull(r, pass)
				if string(user) != proxyUser || string(pass) != proxyPass {
					c.Write([]byte{1, 1})
					return
				}
				c.Write([]byte{1, 0})
			} else {
				c.Write([]byte{5, 0})
			}
			req := make([]byte, 4)
			if _, err := io.ReadFull(r, req); err != nil {
				return
			}
			var host string
			switch req[3] {
			case 1:
				b := make([]byte, 4)
				io.ReadFull(r, b)
				host = net.IP(b).String()
			case 3:
				l := make([]byte, 1)
				io.ReadFull(r, l)
				b := make([]byte, int(l[0]))
				io.ReadFull(r, b)
				host = string(b)
			case 4:
				b := make([]byte, 16)
				io.ReadFull(r, b)
				host = net.IP(b).String()
			default:
				return
			}
			pb := make([]byte, 2)
			io.ReadFull(r, pb)
			port := int(binary.BigEndian.Uint16(pb))
			addObs(name, fmt.Sprintf(" target=%s:%d atyp=%d", host, port, req[3]))
			up, err := dialTCP(net.JoinHostPort(host, strconv.Itoa(port)))
			if err != nil {
				c.Write([]byte{5, 5, 0, 1, 127, 0, 0, 1, 0, 0})
				return
			}
			c.Write([]byte{5, 0, 0, 1, 127, 0, 0, 1, 0, 0})
			// Buffered reader may hold pipelined bytes.
			if r.Buffered() > 0 {
				b, _ := r.Peek(r.Buffered())
				up.Write(b)
			}
			splice(c, up)
		})
	}
	socks5("socks5", false)
	socks5("socks56", false)
	socks5("socks5Auth", true)

	// ---- SOCKS4/4a ----
	serve(listen("socks4"), func(c net.Conn) {
		defer c.Close()
		r := bufio.NewReader(c)
		head := make([]byte, 8)
		if _, err := io.ReadFull(r, head); err != nil || head[0] != 4 {
			return
		}
		port := int(binary.BigEndian.Uint16(head[2:4]))
		ip := net.IP(head[4:8])
		user, _ := r.ReadString(0)
		host := ip.String()
		if ip[0] == 0 && ip[1] == 0 && ip[2] == 0 && ip[3] != 0 {
			dom, _ := r.ReadString(0)
			host = strings.TrimRight(dom, "\x00")
		}
		setObs("socks4", fmt.Sprintf("user=%q target=%s:%d", strings.TrimRight(user, "\x00"), host, port))
		up, err := dialTCP(net.JoinHostPort(host, strconv.Itoa(port)))
		if err != nil {
			c.Write([]byte{0, 0x5B, head[2], head[3], head[4], head[5], head[6], head[7]})
			return
		}
		c.Write([]byte{0, 0x5A, head[2], head[3], head[4], head[5], head[6], head[7]})
		if r.Buffered() > 0 {
			b, _ := r.Peek(r.Buffered())
			up.Write(b)
		}
		splice(c, up)
	})

	// ---- TLS fronts ----
	tlsCfg := selfSignedTLS()
	tlsServe := func(name string, h func(net.Conn)) {
		ln := listen(name)
		serve(ln, func(c net.Conn) {
			tc := tls.Server(c, tlsCfg)
			tc.SetDeadline(time.Now().Add(15 * time.Second))
			if err := tc.Handshake(); err != nil {
				setObs(name, "handshakeErr="+err.Error())
				c.Close()
				return
			}
			st := tc.ConnectionState()
			setObs(name, fmt.Sprintf("sni=%s alpn=%s version=%x", st.ServerName, st.NegotiatedProtocol, st.Version))
			tc.SetDeadline(time.Time{})
			h(tc)
		})
	}
	// stunnel: banner-first splice straight to sshd.
	tlsServe("tlsStunnel", func(c net.Conn) { dialSplice(c, sshAddr) })
	// 101 inside TLS.
	tlsServe("tls101", func(c net.Conn) {
		_, pending, err := readHeaders(c, "tls101req")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	// CONNECT inside TLS.
	tlsServe("tlsConnect", func(c net.Conn) {
		req, pending, err := readHeaders(c, "tlsConnectReq")
		if err != nil {
			c.Close()
			return
		}
		fields := strings.Fields(strings.SplitN(req, "\r\n", 2)[0])
		target := sshAddr
		if len(fields) >= 2 && fields[0] == "CONNECT" {
			target = fields[1]
		}
		c.Write([]byte("HTTP/1.1 200 Connection Established\r\n\r\n"))
		spliceWithPending(c, pending, target)
	})
	// First-byte deadline front: like Md's ssh-ws host, closes
	// if nothing arrives within 350ms of the TLS handshake.
	tlsServe("tlsDeadline", func(c net.Conn) {
		start := time.Now()
		c.SetReadDeadline(start.Add(350 * time.Millisecond))
		tmp := make([]byte, 4096)
		n, err := c.Read(tmp)
		gap := time.Since(start).Milliseconds()
		addObs("tlsDeadline", fmt.Sprintf(" firstByteGapMs=%d n=%d", gap, n))
		if err != nil || n == 0 {
			c.Close()
			return
		}
		c.SetReadDeadline(time.Time{})
		// Treat as 101 payload front: read rest of headers.
		var buf bytes.Buffer
		buf.Write(tmp[:n])
		for !bytes.Contains(buf.Bytes(), []byte("\r\n\r\n")) {
			n, err := c.Read(tmp)
			if err != nil {
				c.Close()
				return
			}
			buf.Write(tmp[:n])
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
		splice(c, mustDial(sshAddr))
	})
	// WS over TLS (framed).
	tlsServe("tlsWs", func(c net.Conn) { wsFramed(c, "tlsWsReq", false) })

	// Proxy+payload then TLS: 101 answer, splice to tls101.
	serve(listen("proxy101Tls"), func(c net.Conn) {
		_, pending, err := readHeaders(c, "proxy101Tls")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
		spliceWithPending(c, pending, addrOf("tls101"))
	})

	// ---- plain WS fronts ----
	serve(listen("wsFramed"), func(c net.Conn) { wsFramed(c, "wsFramedReq", false) })
	serve(listen("ws200Framed"), func(c net.Conn) { wsFramedEx(c, "ws200FramedReq", false, "200 OK", true) })
	serve(listen("wsBadAccept"), func(c net.Conn) { wsFramedEx(c, "wsBadAcceptReq", false, "101 Switching Protocols", false) })
	serve(listen("wsAcceptRaw"), func(c net.Conn) {
		req, pending, err := readHeaders(c, "wsAcceptRawReq")
		if err != nil {
			c.Close()
			return
		}
		key := ""
		for _, line := range strings.Split(req, "\r\n") {
			if strings.HasPrefix(strings.ToLower(line), "sec-websocket-key:") {
				key = strings.TrimSpace(line[len("sec-websocket-key:"):])
			}
		}
		h := sha1.Sum([]byte(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"))
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + base64.StdEncoding.EncodeToString(h[:]) + "\r\n\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	serve(listen("wsRawPreBanner"), func(c net.Conn) {
		_, pending, err := readHeaders(c, "wsRawPreBannerReq")
		if err != nil {
			c.Close()
			return
		}
		c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\nWelcome to matrix\r\n"))
		spliceWithPending(c, pending, sshAddr)
	})
	serve(listen("wsPing"), func(c net.Conn) { wsFramed(c, "wsPingReq", true) })
	wsRaw := func(name, status string) {
		serve(listen(name), func(c net.Conn) {
			_, pending, err := readHeaders(c, name+"Req")
			if err != nil {
				c.Close()
				return
			}
			c.Write([]byte("HTTP/1.1 " + status + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"))
			spliceWithPending(c, pending, sshAddr)
		})
	}
	wsRaw("wsRaw101", "101 Switching Protocols")
	wsRaw("ws200", "200 OK")

	// ---- UDP echo + udpgw ----
	udpEcho, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.ParseIP("127.0.0.1")})
	if err != nil {
		panic(err)
	}
	ports["udpEcho"] = udpEcho.LocalAddr().(*net.UDPAddr).Port
	go func() {
		buf := make([]byte, 65535)
		for {
			n, a, err := udpEcho.ReadFromUDP(buf)
			if err != nil {
				return
			}
			// Reply from this same socket/address:
			// unconnected sendto is EPERM in this VM
			// (Go bypasses the LD_PRELOAD shim), and a
			// reply from a fresh ephemeral socket is
			// filtered by the udpgw flow's connected
			// socket. connect() the echo socket to the
			// sender (single-flow test server), then
			// plain Write works.
			if ip4 := a.IP.To4(); ip4 != nil {
				if raw, err := udpEcho.SyscallConn(); err == nil {
					raw.Control(func(fd uintptr) {
						unix.Connect(int(fd), &unix.SockaddrInet4{
							Port: a.Port,
							Addr: [4]byte(ip4),
						})
					})
				}
			}
			udpEcho.Write(buf[:n])
		}
	}()
	serve(listen("udpgw"), udpgwHandler)

	// ---- control ----
	mux := http.NewServeMux()
	mux.HandleFunc("/obs", func(w http.ResponseWriter, r *http.Request) {
		obsMu.Lock()
		defer obsMu.Unlock()
		fmt.Fprint(w, obs[r.URL.Query().Get("name")])
	})
	mux.HandleFunc("/reset", func(w http.ResponseWriter, r *http.Request) {
		obsMu.Lock()
		delete(obs, r.URL.Query().Get("name"))
		obsMu.Unlock()
	})
	ctrl := listen("control")
	go http.Serve(ctrl, mux)

	out, _ := json.Marshal(ports)
	fmt.Println(string(out))
	select {}
}

func mustDial(addr string) net.Conn {
	c, err := dialTCP(addr)
	if err != nil {
		panic(err)
	}
	return c
}

func selfSignedTLS() *tls.Config {
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	tmpl := x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "matrix.local"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		DNSNames:     []string{"matrix.local", "example.com"},
	}
	der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &key.PublicKey, key)
	if err != nil {
		panic(err)
	}
	certPEM := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	keyDER, _ := x509.MarshalECPrivateKey(key)
	keyPEM := pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER})
	cert, err := tls.X509KeyPair(certPEM, keyPEM)
	if err != nil {
		panic(err)
	}
	return &tls.Config{
		Certificates: []tls.Certificate{cert},
		NextProtos:   []string{"http/1.1"},
		MinVersion:   tls.VersionTLS12,
	}
}

// ---- WebSocket framed front -------------------------------------

func wsFramed(c net.Conn, obsName string, pingFirst bool) {
	wsFramedEx(c, obsName, pingFirst, "101 Switching Protocols", true)
}

func wsFramedEx(c net.Conn, obsName string, pingFirst bool, status string, goodAccept bool) {
	req, pending, err := readHeaders(c, obsName)
	if err != nil {
		c.Close()
		return
	}
	key := ""
	for _, line := range strings.Split(req, "\r\n") {
		if strings.HasPrefix(strings.ToLower(line), "sec-websocket-key:") {
			key = strings.TrimSpace(line[len("sec-websocket-key:"):])
		}
	}
	h := sha1.Sum([]byte(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"))
	accept := base64.StdEncoding.EncodeToString(h[:])
	if !goodAccept {
		accept = "AAAAAAAAAAAAAAAAAAAAAAAAAAA="
	}
	c.Write([]byte("HTTP/1.1 " + status + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n"))

	up := mustDial(addrOf("sshEd"))
	// Client -> server: unframe. pending may hold frame bytes.
	br := bufio.NewReader(io.MultiReader(bytes.NewReader(pending), c))
	go func() {
		for {
			op, payload, err := wsReadFrame(br)
			if err != nil {
				up.Close()
				return
			}
			switch op {
			case 0x0, 0x1, 0x2:
				up.Write(payload)
			case 0x8:
				up.Close()
				return
			case 0x9:
				wsWriteFrame(c, 0xA, payload)
			case 0xA:
				addObs(obsName, " pong="+string(payload))
			}
		}
	}()
	if pingFirst {
		wsWriteFrame(c, 0x9, []byte("matrix-ping"))
	}
	buf := make([]byte, 32768)
	for {
		n, err := up.Read(buf)
		if n > 0 {
			if err := wsWriteFrame(c, 0x2, buf[:n]); err != nil {
				break
			}
		}
		if err != nil {
			break
		}
	}
	c.Close()
	up.Close()
}

var wsWriteMu sync.Mutex

func wsWriteFrame(c net.Conn, opcode byte, payload []byte) error {
	wsWriteMu.Lock()
	defer wsWriteMu.Unlock()
	var hdr []byte
	hdr = append(hdr, 0x80|opcode)
	switch {
	case len(payload) < 126:
		hdr = append(hdr, byte(len(payload)))
	case len(payload) <= 0xFFFF:
		hdr = append(hdr, 126, byte(len(payload)>>8), byte(len(payload)))
	default:
		hdr = append(hdr, 127)
		var b [8]byte
		binary.BigEndian.PutUint64(b[:], uint64(len(payload)))
		hdr = append(hdr, b[:]...)
	}
	if _, err := c.Write(hdr); err != nil {
		return err
	}
	_, err := c.Write(payload)
	return err
}

func wsReadFrame(r *bufio.Reader) (byte, []byte, error) {
	h := make([]byte, 2)
	if _, err := io.ReadFull(r, h); err != nil {
		return 0, nil, err
	}
	op := h[0] & 0x0F
	masked := h[1]&0x80 != 0
	length := uint64(h[1] & 0x7F)
	switch length {
	case 126:
		b := make([]byte, 2)
		io.ReadFull(r, b)
		length = uint64(binary.BigEndian.Uint16(b))
	case 127:
		b := make([]byte, 8)
		io.ReadFull(r, b)
		length = binary.BigEndian.Uint64(b)
	}
	var mask []byte
	if masked {
		mask = make([]byte, 4)
		io.ReadFull(r, mask)
	}
	payload := make([]byte, length)
	if _, err := io.ReadFull(r, payload); err != nil {
		return 0, nil, err
	}
	if masked {
		for i := range payload {
			payload[i] ^= mask[i%4]
		}
	}
	return op, payload, nil
}

// ---- badvpn-udpgw -----------------------------------------------

func udpgwHandler(c net.Conn) {
	defer c.Close()
	type flow struct{ udp *net.UDPConn }
	flows := map[uint16]*flow{}
	var mu sync.Mutex
	r := bufio.NewReader(c)
	for {
		sizeB := make([]byte, 2)
		if _, err := io.ReadFull(r, sizeB); err != nil {
			return
		}
		size := int(binary.LittleEndian.Uint16(sizeB))
		body := make([]byte, size)
		if _, err := io.ReadFull(r, body); err != nil {
			return
		}
		if size < 3 {
			continue
		}
		flags := body[0]
		connID := binary.LittleEndian.Uint16(body[1:3])
		if flags&0x01 != 0 { // keepalive
			addObs("udpgw", " keepalive")
			continue
		}
		ipSize := 4
		if flags&0x08 != 0 {
			ipSize = 16
		}
		if size < 3+ipSize+2 {
			continue
		}
		ip := net.IP(body[3 : 3+ipSize])
		port := int(binary.BigEndian.Uint16(body[3+ipSize : 5+ipSize]))
		payload := body[5+ipSize:]
		setObs("udpgw", fmt.Sprintf("conn=%d dest=%s:%d flags=%d payload=%q", connID, ip, port, flags, string(payload)))
		mu.Lock()
		f := flows[connID]
		if f == nil || flags&0x02 != 0 {
			if f != nil {
				f.udp.Close()
			}
			udp, err := net.DialUDP("udp", nil, &net.UDPAddr{IP: ip, Port: port})
			if err != nil {
				mu.Unlock()
				continue
			}
			f = &flow{udp: udp}
			flows[connID] = f
			go func(connID uint16, udp *net.UDPConn) {
				buf := make([]byte, 65535)
				for {
					n, src, err := udp.ReadFromUDP(buf)
					if err != nil {
						return
					}
					// Frame reply: flags, connId, src ip/port, payload.
					srcIP := src.IP.To4()
					fl := byte(0)
					if srcIP == nil {
						srcIP = src.IP.To16()
						fl |= 0x08
					}
					body := []byte{fl, byte(connID), byte(connID >> 8)}
					body = append(body, srcIP...)
					body = append(body, byte(src.Port>>8), byte(src.Port))
					body = append(body, buf[:n]...)
					frame := []byte{byte(len(body)), byte(len(body) >> 8)}
					frame = append(frame, body...)
					mu.Lock()
					c.Write(frame)
					mu.Unlock()
				}
			}(connID, udp)
		}
		mu.Unlock()
		f.udp.Write(payload)
	}
}
