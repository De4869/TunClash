#!/system/bin/sh
# Online GeoIP / GeoSite database updater for standalone (WebUI / terminal) usage.
DIR=/data/adb/mihomo_tproxy
CFG=$DIR/data/config.yaml
LOG=$DIR/logs/update_geo.log
TMP=/data/local/tmp

mkdir -p "$DIR/logs" "$DIR/data"
: > "$LOG"
exec >> "$LOG" 2>&1

cleanup() {
  rm -f "$TMP/geoip.metadb.new" "$TMP/geosite.dat.new"
}
trap cleanup EXIT

MIXED_PORT=$(sed -n 's/^mixed-port:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$CFG" 2>/dev/null | head -n 1)
[ -n "$MIXED_PORT" ] || MIXED_PORT=7890
CTRL_PORT=$(sed -n 's/^external-controller:[[:space:]]*.*:\([0-9][0-9]*\).*/\1/p' "$CFG" 2>/dev/null | head -n 1)
[ -n "$CTRL_PORT" ] || CTRL_PORT=9090
SECRET=$(sed -n 's/^secret:[[:space:]]*//p' "$CFG" 2>/dev/null | head -n 1 | tr -d "\"'\r")
[ -n "$SECRET" ] || SECRET=$(cat "$DIR/secret" 2>/dev/null | tr -d "\r\n")

download_geo() {
  name="$1"
  out="$2"
  raw="https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/$name"
  cdn="https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/$name"
  ghp="https://gh-proxy.com/$raw"

  for mode in proxy direct; do
    if [ "$mode" = "proxy" ]; then
      sh "$DIR/ctl.sh" status 2>/dev/null | grep -q running || continue
      for u in "$raw" "$cdn" "$ghp"; do
        rm -f "$out"
        if curl -fL --max-time 180 -x "http://127.0.0.1:$MIXED_PORT" -o "$out" "$u" 2>/dev/null; then
          sz=$(wc -c < "$out" 2>/dev/null | tr -d ' ')
          if [ "${sz:-0}" -ge 1000000 ] && ! head -c 64 "$out" 2>/dev/null | tr -d ' \t\r\n' | grep -q '^<'; then
            echo "downloaded $name ($sz bytes via proxy)"
            return 0
          fi
        fi
      done
    else
      for u in "$cdn" "$ghp" "$raw"; do
        rm -f "$out"
        if curl -fL --max-time 180 -o "$out" "$u" 2>/dev/null; then
          sz=$(wc -c < "$out" 2>/dev/null | tr -d ' ')
          if [ "${sz:-0}" -ge 1000000 ] && ! head -c 64 "$out" 2>/dev/null | tr -d ' \t\r\n' | grep -q '^<'; then
            echo "downloaded $name ($sz bytes direct)"
            return 0
          fi
        fi
      done
    fi
  done
  return 1
}

echo "updating geoip.metadb..."
download_geo "geoip.metadb" "$TMP/geoip.metadb.new" || { echo "failed: geoip.metadb"; exit 1; }

echo "updating geosite.dat..."
download_geo "geosite.dat" "$TMP/geosite.dat.new" || { echo "failed: geosite.dat"; exit 1; }

cp -f "$TMP/geoip.metadb.new" "$DIR/data/geoip.metadb.new" &&
  cp -f "$TMP/geosite.dat.new" "$DIR/data/geosite.dat.new" &&
  chmod 644 "$DIR/data/geoip.metadb.new" "$DIR/data/geosite.dat.new" &&
  mv -f "$DIR/data/geoip.metadb.new" "$DIR/data/geoip.metadb" &&
  mv -f "$DIR/data/geosite.dat.new" "$DIR/data/geosite.dat" || { echo "failed: install"; exit 1; }

if sh "$DIR/ctl.sh" status 2>/dev/null | grep -q running; then
  curl -sS -m 10 -X PUT -H "Authorization: Bearer $SECRET" -H "Content-Type: application/json" \
    -d "{\"path\":\"$CFG\"}" "http://127.0.0.1:$CTRL_PORT/configs?force=true" >/dev/null 2>&1
  sh "$DIR/ctl.sh" sync_self_bypass >/dev/null 2>&1
  sh "$DIR/ctl.sh" sync_ipv6 >/dev/null 2>&1
  sh "$DIR/ctl.sh" sync_tether >/dev/null 2>&1
fi
echo "geo updated"
