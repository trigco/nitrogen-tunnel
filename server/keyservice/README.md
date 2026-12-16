# Nitrogen key service
Go service (stdlib only) + apk-server.py proxy. Deploy on VPS:
- build: `go build -o nitrogen-keyservice .`
- install binary /usr/local/bin/, systemd unit nitrogen-keyservice.service
  (User=root, KEYSERVICE_ADDR=127.0.0.1:8787)
- first start generates /etc/nitrogen-keyservice/config.json (0600)
  and /root/nitrogen-admin-token.txt — owner copies token into app
  export dialog once, then deletes the file.
- apk-download.service ExecStart -> python3 /opt/nitrogen/apk-server.py
  (static behavior unchanged, /keyapi/ proxied).
- Policy in config.json: integrityMode warn|require|off,
  signalPolicy flag|refuse, packageName, serviceAccountPath
  (Play Integrity verification; sideloaded installs may have no
  verdict, so warn is default).
- Audit log: /var/log/nitrogen-keyservice/audit.jsonl
