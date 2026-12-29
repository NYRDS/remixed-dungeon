#!/usr/bin/env bash
# Deploy rpd_entitlements_service.py to one host. Run from the repo root:
#   tools/server/deploy_entitlements.sh dot35     # primary (holds the Boosty tokens)
#   tools/server/deploy_entitlements.sh ru        # peer
# Idempotent. Secrets and nginx are NOT touched: the unit reads the existing
# /etc/default/rpd-playerid and /etc/default/rpd-vkplay, and nginx keeps
# proxying /rpd/playerid/ -> 8022 and /rpd/vkplay/ -> 8021 (the process
# listens on both); /rpd/entitlements/ needs one location -> 8022.
# Rollback: systemctl disable --now rpd-entitlements && systemctl enable --now rpd-playerid rpd-vkplay
set -euo pipefail

case "${1:-}" in
  dot35) SSH=(ssh -6 -o BatchMode=yes -J "root@[200:2186:bbd9:3283:7065:981:b13c:892e]" -i "$HOME/.ssh/id_rsa_laptop" nyrds@192.168.55.35)
         SCP=(scp -o BatchMode=yes -o ProxyJump=root@[200:2186:bbd9:3283:7065:981:b13c:892e] -i "$HOME/.ssh/id_rsa_laptop") ;;
  ru)    SSH=(ssh -o BatchMode=yes -i "$HOME/.ssh/id_rsa_laptop" mike@45.132.176.250)
         SCP=(scp -o BatchMode=yes -i "$HOME/.ssh/id_rsa_laptop") ;;
  *) echo "usage: $0 dot35|ru" >&2; exit 2 ;;
esac
DEST="${SSH[-1]}"

"${SCP[@]}" tools/server/rpd_entitlements_service.py tools/server/rpd-entitlements.service "$DEST:/tmp/"
"${SSH[@]}" 'sudo -n bash -s' <<'REMOTE'
set -euo pipefail
D=/opt/rpd-playerid
python3 -c "import ast; ast.parse(open('/tmp/rpd_entitlements_service.py').read())"
install -o nyrds -g nyrds -m 644 "$D/rpd_entitlements_service.py" "$D/rpd_entitlements_service.py.bak-$(date +%Y%m%d)" 2>/dev/null || true
install -o nyrds -g nyrds -m 644 /tmp/rpd_entitlements_service.py $D/rpd_entitlements_service.py
install -m 644 /tmp/rpd-entitlements.service /etc/systemd/system/rpd-entitlements.service
rm -f /tmp/rpd_entitlements_service.py /tmp/rpd-entitlements.service
systemctl daemon-reload
systemctl restart rpd-entitlements
sleep 3
systemctl is-active rpd-entitlements
journalctl -u rpd-entitlements -n 3 --no-pager | tail -3
curl -fsS -m 5 http://127.0.0.1:8022/rpd/entitlements/ping; echo
curl -fsS -m 5 http://127.0.0.1:8021/rpd/vkplay/ping; echo
REMOTE
echo "deployed to $1"
