#!/usr/bin/env bash
set -euo pipefail

# Idempotent setup script for Ubuntu/Debian ECS Relay (WireGuard + standard Caddy)
# Usage: sudo bash setup-ecs.sh --public-ip <ECS_PUBLIC_IP> [--wg-port 51820] [--ssh-port 22]

PUBLIC_IP=""
WG_PORT="51820"
SSH_PORT=""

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
    --ssh-port)
      SSH_PORT="${2:-}"
      shift 2
      ;;
    -h|--help)
      echo "Usage: sudo bash $0 --public-ip <ECS_PUBLIC_IP> [--wg-port 51820] [--ssh-port 22]"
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

echo "[1/6] Installing WireGuard, UFW, curl, and official Caddy..."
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

echo "[2/6] Enforcing net.ipv4.ip_forward=0 (isolate iOS peer from desktop LAN/ports)..."
cat >/etc/sysctl.d/99-agy-relay.conf <<'EOF'
net.ipv4.ip_forward = 0
EOF
sysctl --system >/dev/null

echo "[3/6] Generating or reusing WireGuard keypairs in /etc/wireguard/keys..."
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

echo "[4/6] Configuring UFW firewall (public: SSH + UDP ${WG_PORT} only; TCP 80/443 blocked)..."
ufw default deny incoming
ufw default allow outgoing
ufw delete allow 80/tcp >/dev/null 2>&1 || true
ufw delete allow 443/tcp >/dev/null 2>&1 || true
ufw delete deny 80/tcp >/dev/null 2>&1 || true
ufw delete deny 443/tcp >/dev/null 2>&1 || true
ufw allow "${SSH_PORT}/tcp" comment "SSH"
ufw allow "${WG_PORT}/udp" comment "WireGuard"
ufw insert 1 allow in on wg0 to 10.8.0.1 port 443 proto tcp comment "Caddy over WireGuard only"
ufw --force enable

echo "[5/6] Installing Caddyfile and systemd ordering drop-in..."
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
    tls internal

    encode zstd gzip

    reverse_proxy http://10.8.0.2:8765 {
        flush_interval -1
        header_up Host {host}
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
After=wg-quick@wg0.service
Requires=wg-quick@wg0.service

[Service]
Restart=on-failure
RestartSec=3
EOF

systemctl daemon-reload
systemctl enable caddy
systemctl restart caddy

echo "[6/6] Triggering internal CA cert generation and exporting client bundle..."
ROOT_CRT_CANDIDATES=(
  "/var/lib/caddy/.local/share/caddy/pki/authorities/local/root.crt"
  "/root/.local/share/caddy/pki/authorities/local/root.crt"
)

ROOT_CRT=""
for _ in $(seq 1 10); do
  curl -sk --max-time 3 https://10.8.0.1/ >/dev/null 2>&1 || true
  for cand in "${ROOT_CRT_CANDIDATES[@]}"; do
    if [[ -f "$cand" ]]; then
      ROOT_CRT="$cand"
      break 2
    fi
  done
  sleep 1
done

if [[ -z "$ROOT_CRT" ]]; then
  echo "ERROR: Could not locate Caddy internal root.crt after starting Caddy." >&2
  journalctl -u caddy -n 40 --no-pager >&2 || true
  exit 1
fi

BUNDLE_DIR="/root/agy-client-bundle"
mkdir -p "$BUNDLE_DIR"
chmod 700 "$BUNDLE_DIR"

cp "$ROOT_CRT" "${BUNDLE_DIR}/root.crt"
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
echo "=== ECS Relay Ready ==="
echo "WireGuard listening on UDP ${WG_PORT} (10.8.0.1/24)"
echo "Caddy listening ONLY on https://10.8.0.1 (wg0)"
echo "Client bundle written to ${BUNDLE_DIR}:"
ls -la "$BUNDLE_DIR"
echo ""
echo "Next:"
echo "1. Verify ECS cloud security group allows UDP ${WG_PORT} and TCP ${SSH_PORT}, and closes TCP 80/443."
echo "2. Securely copy desktop-wg0.conf, ios-tunnel-config.json, and root.crt from ${BUNDLE_DIR} to your PC/iPhone (then delete temp copies on untrusted channels)."
