#!/usr/bin/env bash
set -euo pipefail

# Idempotent setup script for Ubuntu/Debian ECS Relay v3
# (WireGuard + agy-coord account coordinator + Caddy over wg0)
# Usage:
#   sudo bash setup-ecs.sh --public-ip <ECS_PUBLIC_IP> [--wg-port 51820] [--coord-port 51821] [--ssh-port 22] [--init-user <user>] [--init-password <pw>] [--coord-bin <path>]

PUBLIC_IP=""
WG_PORT="51820"
COORD_PORT="51821"
SSH_PORT=""
INIT_USER=""
INIT_PASSWORD=""
COORD_BIN=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --public-ip)
      PUBLIC_IP="${2:-}"
      shift 2
      ;;
    --wg-port)
      WG_PORT="${2:-}"
      shift 2
      ;;
    --coord-port)
      COORD_PORT="${2:-}"
      shift 2
      ;;
    --ssh-port)
      SSH_PORT="${2:-}"
      shift 2
      ;;
    --init-user)
      INIT_USER="${2:-}"
      shift 2
      ;;
    --init-password)
      INIT_PASSWORD="${2:-}"
      shift 2
      ;;
    --coord-bin)
      COORD_BIN="${2:-}"
      shift 2
      ;;
    -h|--help)
      echo "Usage: sudo bash $0 --public-ip <ECS_PUBLIC_IP> [--wg-port 51820] [--coord-port 51821] [--ssh-port 22] [--init-user <user>] [--init-password <pw>] [--coord-bin <path>]"
      exit 0
      ;;
    *)
      echo "Unknown argument: $1" >&2
      exit 1
      ;;
  esac
done

if [[ $EUID -ne 0 ]]; then
  echo "Please run as root (sudo bash $0 ...)." >&2
  exit 1
fi

if [[ -z "$PUBLIC_IP" ]]; then
  echo "Missing required --public-ip <ECS_PUBLIC_IP>." >&2
  exit 1
fi

if [[ -z "$SSH_PORT" ]]; then
  if [[ -n "${SSH_CONNECTION:-}" ]]; then
    SSH_PORT="$(awk '{print $4}' <<< "$SSH_CONNECTION")"
  else
    SSH_PORT="22"
  fi
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

echo "[1/7] Installing WireGuard, UFW, curl, and official Caddy..."
export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y wireguard wireguard-tools ufw curl debian-keyring debian-archive-keyring apt-transport-https ca-certificates gnupg

if ! command -v caddy >/dev/null 2>&1; then
  mkdir -p /usr/share/keyrings
  curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/gpg.key' | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
  curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt' | tee /etc/apt/sources.list.d/caddy-stable.list >/dev/null
  apt-get update -y
  apt-get install -y caddy
fi

echo "[2/7] Building or installing agy-coord..."
if [[ -n "$COORD_BIN" && -f "$COORD_BIN" ]]; then
  install -m 0755 "$COORD_BIN" /usr/local/bin/agy-coord
elif [[ -f "${SCRIPT_DIR}/agy-coord-linux-amd64" && "$(dpkg --print-architecture)" == "amd64" ]]; then
  install -m 0755 "${SCRIPT_DIR}/agy-coord-linux-amd64" /usr/local/bin/agy-coord
else
  GO_BIN=""
  if command -v go >/dev/null 2>&1; then
    GO_VER_MINOR="$(go version | sed -n 's/.*go1\.\([0-9]*\).*/\1/p')"
    if [[ -n "$GO_VER_MINOR" && "$GO_VER_MINOR" -ge 24 ]]; then
      GO_BIN="$(command -v go)"
    fi
  fi
  if [[ -z "$GO_BIN" && -x /usr/local/go/bin/go ]]; then
    GO_BIN="/usr/local/go/bin/go"
  fi
  if [[ -z "$GO_BIN" ]]; then
    ARCH="$(dpkg --print-architecture)"
    case "$ARCH" in
      amd64|arm64) ;;
      *) echo "Unsupported CPU architecture for auto Go install: $ARCH" >&2; exit 1 ;;
    esac
    GO_TGZ="/tmp/go1.24.4.linux-${ARCH}.tar.gz"
    if ! curl -fsSL -o "$GO_TGZ" "https://golang.google.cn/dl/go1.24.4.linux-${ARCH}.tar.gz"; then
      curl -fsSL -o "$GO_TGZ" "https://go.dev/dl/go1.24.4.linux-${ARCH}.tar.gz"
    fi
    rm -rf /usr/local/go
    tar -C /usr/local -xzf "$GO_TGZ"
    rm -f "$GO_TGZ"
    GO_BIN="/usr/local/go/bin/go"
  fi

  if [[ ! -d "${SCRIPT_DIR}/agy-coord" ]]; then
    echo "ERROR: Missing ${SCRIPT_DIR}/agy-coord source directory." >&2
    exit 1
  fi
  (
    cd "${SCRIPT_DIR}/agy-coord"
    export GOPROXY="https://goproxy.cn,https://proxy.golang.org,direct"
    CGO_ENABLED=0 "$GO_BIN" build -ldflags="-s -w" -o /usr/local/bin/agy-coord .
  )
  chmod 0755 /usr/local/bin/agy-coord
fi

echo "[3/7] Enforcing net.ipv4.ip_forward=0 (isolate peers from desktop LAN/ports)..."
cat >/etc/sysctl.d/99-agy-relay.conf <<'EOF'
net.ipv4.ip_forward = 0
EOF
sysctl --system >/dev/null

echo "[4/7] Configuring WireGuard server keys and wg0 interface..."
mkdir -p /etc/wireguard/keys
chmod 700 /etc/wireguard /etc/wireguard/keys

gen_keypair() {
  local prefix="$1"
  local priv="/etc/wireguard/keys/${prefix}.key"
  local pub="/etc/wireguard/keys/${prefix}.pub"
  if [[ ! -f "$priv" || ! -f "$pub" ]]; then
    umask 077
    wg genkey | tee "$priv" | wg pubkey > "$pub"
  fi
}

gen_keypair "server"
gen_keypair "desktop"
gen_keypair "ios"
gen_keypair "android"

SERVER_PRIV="$(tr -d '\r\n' < /etc/wireguard/keys/server.key)"
SERVER_PUB="$(tr -d '\r\n' < /etc/wireguard/keys/server.pub)"
DESKTOP_PRIV="$(tr -d '\r\n' < /etc/wireguard/keys/desktop.key)"
DESKTOP_PUB="$(tr -d '\r\n' < /etc/wireguard/keys/desktop.pub)"
IOS_PRIV="$(tr -d '\r\n' < /etc/wireguard/keys/ios.key)"
IOS_PUB="$(tr -d '\r\n' < /etc/wireguard/keys/ios.pub)"
ANDROID_PRIV="$(tr -d '\r\n' < /etc/wireguard/keys/android.key)"
ANDROID_PUB="$(tr -d '\r\n' < /etc/wireguard/keys/android.pub)"

cat >/etc/wireguard/wg0.conf <<EOF
[Interface]
Address = 10.8.0.1/24
ListenPort = ${WG_PORT}
PrivateKey = ${SERVER_PRIV}

# Legacy v2 static peers (.2-.4) kept for seamless transition; v3 uses .10-.250 dynamically
[Peer]
PublicKey = ${DESKTOP_PUB}
AllowedIPs = 10.8.0.2/32

[Peer]
PublicKey = ${IOS_PUB}
AllowedIPs = 10.8.0.3/32

[Peer]
PublicKey = ${ANDROID_PUB}
AllowedIPs = 10.8.0.4/32
EOF
chmod 600 /etc/wireguard/wg0.conf

systemctl enable wg-quick@wg0
systemctl restart wg-quick@wg0

echo "[5/7] Generating unified PKI for coord (${PUBLIC_IP}:${COORD_PORT}) and Caddy (10.8.0.1:443)..."
mkdir -p /etc/agy-coord/pki /var/lib/agy-coord
chmod 755 /etc/agy-coord /etc/agy-coord/pki
chmod 700 /var/lib/agy-coord

/usr/local/bin/agy-coord cert-init --ips "${PUBLIC_IP},10.8.0.1,127.0.0.1" --out-dir /etc/agy-coord/pki
chmod 644 /etc/agy-coord/pki/root.crt /etc/agy-coord/pki/server.crt
chmod 600 /etc/agy-coord/pki/root.key
if getent group caddy >/dev/null 2>&1; then
  chgrp caddy /etc/agy-coord/pki/server.key
  chmod 640 /etc/agy-coord/pki/server.key
else
  chmod 600 /etc/agy-coord/pki/server.key
fi

if [[ -n "$INIT_USER" ]]; then
  if /usr/local/bin/agy-coord user list --state /var/lib/agy-coord/state.json | awk '{print $1}' | grep -qx "$INIT_USER"; then
    echo "User ${INIT_USER} already exists, skipping creation."
  else
    if [[ -n "$INIT_PASSWORD" ]]; then
      printf '%s\n' "$INIT_PASSWORD" | /usr/local/bin/agy-coord user add "$INIT_USER" --stdin --state /var/lib/agy-coord/state.json
    else
      /usr/local/bin/agy-coord user add "$INIT_USER" --state /var/lib/agy-coord/state.json
    fi
  fi
fi

echo "[6/7] Configuring UFW firewall (public: SSH + UDP ${WG_PORT} + TCP ${COORD_PORT}; TCP 80/443 closed)..."
ufw default deny incoming
ufw default allow outgoing
ufw delete allow 80/tcp >/dev/null 2>&1 || true
ufw delete allow 443/tcp >/dev/null 2>&1 || true
ufw delete deny 80/tcp >/dev/null 2>&1 || true
ufw delete deny 443/tcp >/dev/null 2>&1 || true
ufw allow "${SSH_PORT}/tcp" comment "SSH"
ufw allow "${WG_PORT}/udp" comment "WireGuard"
ufw allow "${COORD_PORT}/tcp" comment "Antigravity Coord TLS"
ufw insert 1 allow in on wg0 to 10.8.0.1 port 443 proto tcp comment "Caddy over WireGuard only"
ufw --force enable

echo "[7/7] Installing agy-coord and Caddy systemd services..."
cat >/etc/systemd/system/agy-coord.service <<EOF
[Unit]
Description=Antigravity Remote Account & WireGuard Coordinator
After=network-online.target wg-quick@wg0.service
Requires=wg-quick@wg0.service

[Service]
Type=simple
ExecStart=/usr/local/bin/agy-coord serve \\
  --state /var/lib/agy-coord/state.json \\
  --wg-iface wg0 \\
  --wg-endpoint ${PUBLIC_IP}:${WG_PORT} \\
  --wg-server-pub-file /etc/wireguard/keys/server.pub \\
  --tls-cert /etc/agy-coord/pki/server.crt \\
  --tls-key /etc/agy-coord/pki/server.key \\
  --ca-cert /etc/agy-coord/pki/root.crt \\
  --listen-public :${COORD_PORT} \\
  --listen-internal 127.0.0.1:9080
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
EOF

if [[ -f "${SCRIPT_DIR}/Caddyfile" ]]; then
  cp "${SCRIPT_DIR}/Caddyfile" /etc/caddy/Caddyfile
else
  cat >/etc/caddy/Caddyfile <<'EOF'
{
    admin off
    auto_https disable_redirects
}

https://10.8.0.1 {
    bind 10.8.0.1
    tls /etc/agy-coord/pki/server.crt /etc/agy-coord/pki/server.key

    encode zstd gzip

    reverse_proxy http://127.0.0.1:9080 {
        flush_interval -1
        header_up Host {host}
        header_up X-Real-Peer-IP {remote_host}
        header_up X-Forwarded-Host {host}
        header_up X-Forwarded-Proto {scheme}
    }
}
EOF
fi
chmod 644 /etc/caddy/Caddyfile

mkdir -p /etc/systemd/system/caddy.service.d
cat >/etc/systemd/system/caddy.service.d/wait-wg0.conf <<'EOF'
[Unit]
After=wg-quick@wg0.service agy-coord.service
Requires=wg-quick@wg0.service

[Service]
Restart=on-failure
RestartSec=3
EOF

systemctl daemon-reload
systemctl enable agy-coord caddy
systemctl restart agy-coord
systemctl restart caddy

BUNDLE_DIR="/root/agy-client-bundle"
mkdir -p "$BUNDLE_DIR"
chmod 700 "$BUNDLE_DIR"
cp /etc/agy-coord/pki/root.crt "${BUNDLE_DIR}/root.crt"
chmod 600 "${BUNDLE_DIR}/root.crt"

cat >"${BUNDLE_DIR}/desktop-wg0.conf" <<EOF
[Interface]
PrivateKey = ${DESKTOP_PRIV}
Address = 10.8.0.2/32

[Peer]
PublicKey = ${SERVER_PUB}
Endpoint = ${PUBLIC_IP}:${WG_PORT}
AllowedIPs = 10.8.0.1/32
PersistentKeepalive = 25
EOF
chmod 600 "${BUNDLE_DIR}/desktop-wg0.conf"

cat >"${BUNDLE_DIR}/ios-tunnel-config.json" <<EOF
{
  "endpoint": "${PUBLIC_IP}:${WG_PORT}",
  "clientPrivateKey": "${IOS_PRIV}",
  "serverPublicKey": "${SERVER_PUB}",
  "clientAddress": "10.8.0.3",
  "targetURL": "https://10.8.0.1",
  "preferredPort": 10808,
  "mtu": 1280
}
EOF
chmod 600 "${BUNDLE_DIR}/ios-tunnel-config.json"

cat >"${BUNDLE_DIR}/android-tunnel-config.json" <<EOF
{
  "endpoint": "${PUBLIC_IP}:${WG_PORT}",
  "clientPrivateKey": "${ANDROID_PRIV}",
  "serverPublicKey": "${SERVER_PUB}",
  "clientAddress": "10.8.0.4",
  "targetURL": "https://10.8.0.1",
  "preferredPort": 10808,
  "mtu": 1280
}
EOF
chmod 600 "${BUNDLE_DIR}/android-tunnel-config.json"

echo ""
echo "=== ECS Relay v3 Ready ==="
echo "WireGuard listening on UDP ${WG_PORT} (10.8.0.1/24)"
echo "agy-coord public TLS 1.3 listening on TCP ${COORD_PORT}"
echo "Caddy internal gateway listening ONLY on https://10.8.0.1 (wg0) -> 127.0.0.1:9080"
echo "Root CA exported to ${BUNDLE_DIR}/root.crt"
echo ""
echo "Next:"
echo "1. Ensure cloud security group opens UDP ${WG_PORT}, TCP ${COORD_PORT}, TCP ${SSH_PORT}, and keeps TCP 80/443 closed."
echo "2. Create user accounts on ECS:"
echo "   sudo agy-coord user add <username>"
echo "3. Check status/devices anytime with:"
echo "   sudo agy-coord user list && sudo agy-coord device list"
