#!/usr/bin/env bash
# One-time setup of a fresh Oracle Cloud Ubuntu (22.04/24.04, ARM or x86) server. Run as the default
# `ubuntu` user: `bash setup-server.sh`. Safe to run again. Log out and back in afterwards (docker group).
set -euo pipefail

echo "==> System updates"
sudo apt-get update -y
sudo DEBIAN_FRONTEND=noninteractive apt-get upgrade -y
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y git curl ca-certificates unattended-upgrades iptables-persistent
sudo dpkg-reconfigure -f noninteractive unattended-upgrades

echo "==> Docker"
if ! command -v docker > /dev/null; then
  curl -fsSL https://get.docker.com | sudo sh
fi
sudo usermod -aG docker "$USER"
sudo systemctl enable --now docker

echo "==> Firewall"
# Oracle's Ubuntu images ship iptables rules that reject everything except SSH, on top of the cloud
# security list. Open HTTP/HTTPS (and HTTP/3) here; the security list needs the same ports (see the guide).
for rule in "tcp --dport 80" "tcp --dport 443" "udp --dport 443"; do
  # shellcheck disable=SC2086
  sudo iptables -C INPUT -p $rule -m conntrack --ctstate NEW -j ACCEPT 2> /dev/null \
    || sudo iptables -I INPUT -p $rule -m conntrack --ctstate NEW -j ACCEPT
done
sudo netfilter-persistent save

echo "==> Code"
mkdir -p "$HOME/sahvasa"
cd "$HOME/sahvasa"
[ -d backend ] || git clone https://github.com/VikramRathodk/Society-Management-System.git backend
[ -d web ] || git clone https://github.com/VikramRathodk/Society-Management-web.git web
mkdir -p backend/secrets "$HOME/backups"

cat << 'EOF'

Done. Next:
  1. Log out and SSH in again (so `docker` works without sudo).
  2. cd ~/sahvasa/backend/deploy && cp .env.example .env && chmod 600 .env && nano .env
  3. Copy secrets from your PC (see docs/DEPLOY_ORACLE.md, step 6).
  4. ./deploy.sh
EOF
