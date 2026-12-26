#!/system/bin/sh
SKIPUNZIP=0
MOD_VER=$(sed -n 's/^version=//p' "$MODPATH/module.prop" 2>/dev/null | head -n 1 | tr -d '\r')
[ -z "$MOD_VER" ] && MOD_VER="v1.8.0"
MOD_VC=$(sed -n 's/^versionCode=//p' "$MODPATH/module.prop" 2>/dev/null | head -n 1 | tr -d '\r')
[ -z "$MOD_VC" ] && MOD_VC="33"

ui_print "****************************************"
ui_print "  TunClash $MOD_VER"
ui_print "  mihomo 透明代理 · TUN 全局接管"
ui_print "****************************************"

# Migrate legacy module ID (mihomo_tproxy -> TunClash) without wiping /data/adb/mihomo_tproxy
OLD_MOD=/data/adb/modules/mihomo_tproxy
if [ -d "$OLD_MOD" ] && [ "$MODPATH" != "$OLD_MOD" ]; then
  ui_print "- 检测到旧版模块 ID (mihomo_tproxy)，平滑迁移至 TunClash"
  rm -f "$OLD_MOD/uninstall.sh"
  touch "$OLD_MOD/remove"
  rm -rf /data/adb/modules_update/mihomo_tproxy 2>/dev/null
fi

DIR=/data/adb/mihomo_tproxy
# written by scripts/fetch-deps.sh, so the module never carries a stale number
CORE_VER=$(cat "$MODPATH/core.version" 2>/dev/null | tr -d '\r')
[ -z "$CORE_VER" ] && CORE_VER="1.19.36"

ver_lt() {
  # Returns 0 if semver $1 < $2 (handles optional leading 'v')
  a=$(printf '%s' "$1" | sed 's/^v//; s/[^0-9.].*//')
  b=$(printf '%s' "$2" | sed 's/^v//; s/[^0-9.].*//')
  [ -z "$a" ] && return 0
  [ -z "$b" ] && return 1
  a1=$(printf '%s' "$a" | cut -d. -f1); a2=$(printf '%s' "$a" | cut -d. -f2); a3=$(printf '%s' "$a" | cut -d. -f3)
  b1=$(printf '%s' "$b" | cut -d. -f1); b2=$(printf '%s' "$b" | cut -d. -f2); b3=$(printf '%s' "$b" | cut -d. -f3)
  a1=${a1:-0}; a2=${a2:-0}; a3=${a3:-0}; b1=${b1:-0}; b2=${b2:-0}; b3=${b3:-0}
  [ "$a1" -lt "$b1" ] && return 0; [ "$a1" -gt "$b1" ] && return 1
  [ "$a2" -lt "$b2" ] && return 0; [ "$a2" -gt "$b2" ] && return 1
  [ "$a3" -lt "$b3" ] && return 0
  return 1
}

choose_install_app() {
  # Returns: 0 = Volume+ (install), 2 = timeout / no getevent (default install), 1 = Volume- (skip)
  if ! command -v getevent >/dev/null 2>&1; then
    return 2
  fi
  if [ -n "$TMPDIR" ] && [ -d "$TMPDIR" ]; then
    _kf="$TMPDIR/tunclash_key.$$"
  else
    _kf="/data/local/tmp/tunclash_key.$$"
  fi
  _pidf="${_kf}.pid"
  rm -f "$_kf" "$_pidf"

  (
    getevent -lq </dev/null 2>/dev/null &
    _gp=$!
    echo "$_gp" > "$_pidf"
    wait "$_gp"
  ) </dev/null 2>/dev/null | (
    while IFS= read -r _line; do
      case "$_line" in
        /dev/input/*EV_KEY*KEY_VOLUMEUP*\ DOWN|/dev/input/*EV_KEY*KEY_VOLUMEUP*\ DOWN\ *|/dev/input/*EV_KEY*KEY_VOLUMEUP*\ 00000001*)
          echo "UP" > "$_kf"
          break
          ;;
        /dev/input/*EV_KEY*KEY_VOLUMEDOWN*\ DOWN|/dev/input/*EV_KEY*KEY_VOLUMEDOWN*\ DOWN\ *|/dev/input/*EV_KEY*KEY_VOLUMEDOWN*\ 00000001*)
          echo "DOWN" > "$_kf"
          break
          ;;
      esac
    done
  ) </dev/null >/dev/null 2>&1 &
  _wp=$!

  _i=0
  while [ "$_i" -lt 40 ]; do
    [ -s "$_kf" ] && break
    if ! sleep 0.2 2>/dev/null; then
      sleep 1
      _i=$((_i + 4))
    fi
    _i=$((_i + 1))
  done

  _gp=$(cat "$_pidf" 2>/dev/null)
  [ -n "$_gp" ] && kill "$_gp" 2>/dev/null
  kill "$_wp" 2>/dev/null
  wait "$_wp" 2>/dev/null
  _ans=$(cat "$_kf" 2>/dev/null)
  rm -f "$_kf" "$_pidf"
  case "$_ans" in
    UP) return 0 ;;
    DOWN) return 1 ;;
    *) return 2 ;;
  esac
}

install_companion_app() {
  APK_SRC="$MODPATH/app/TunClash.apk"
  [ -f "$APK_SRC" ] || return 0
  if [ "$BOOTMODE" != "true" ]; then
    ui_print "- 恢复模式下跳过 App 自动安装，开机后可从 Release 安装"
    rm -rf "$MODPATH/app"
    return 0
  fi

  INST_VC=$(dumpsys package com.mihomo.tproxy 2>/dev/null | sed -n 's/.*versionCode=\([0-9][0-9]*\).*/\1/p' | head -n 1)
  if [ -n "$INST_VC" ] && [ "$INST_VC" -ge "$MOD_VC" ] 2>/dev/null; then
    ui_print "- 已安装同版本或更新版 TunClash App (versionCode $INST_VC)，跳过安装"
    rm -rf "$MODPATH/app"
    return 0
  fi

  ui_print "----------------------------------------"
  if [ -n "$INST_VC" ]; then
    ui_print "- 检测到新版配套 TunClash App ($MOD_VER)，是否同步更新？（推荐）"
  else
    ui_print "- 模块内置配套 TunClash App ($MOD_VER)，是否一并安装？（推荐）"
  fi
  ui_print "  [音量+] 立即安装（推荐，8 秒无操作默认安装）"
  ui_print "  [音量-] 跳过，仅保留模块与 WebUI"
  ui_print "----------------------------------------"

  choose_install_app
  _rc=$?
  if [ "$_rc" -eq 1 ]; then
    ui_print "- 已跳过配套 App（可在管理器中使用模块 WebUI）"
    rm -rf "$MODPATH/app"
    return 0
  fi
  if [ "$_rc" -eq 2 ]; then
    ui_print "- 8 秒无操作，按默认推荐安装配套 App"
  else
    ui_print "- 已选择安装配套 App"
  fi

  ui_print "- 正在安装配套 TunClash App..."
  APK_TMP="/data/local/tmp/TunClash_install.apk"
  cp -f "$APK_SRC" "$APK_TMP"
  chmod 644 "$APK_TMP"
  chcon u:object_r:shell_data_file:s0 "$APK_TMP" 2>/dev/null
  INSTALL_OUT=$(pm install -r "$APK_TMP" 2>&1)
  if ! printf '%s' "$INSTALL_OUT" | grep -qi 'success'; then
    APK_SIZE=$(wc -c < "$APK_TMP" 2>/dev/null | tr -d ' ')
    if [ -n "$APK_SIZE" ] && [ "$APK_SIZE" -gt 0 ] 2>/dev/null; then
      INSTALL_OUT=$(pm install -r -S "$APK_SIZE" < "$APK_TMP" 2>&1)
    fi
  fi
  rm -f "$APK_TMP"
  if printf '%s' "$INSTALL_OUT" | grep -qi 'success'; then
    ui_print "- TunClash App 安装成功"
  else
    ui_print "! 配套 App 安装未完成：$INSTALL_OUT"
    ui_print "! 模块与独立 WebUI 仍可正常使用，也可手动安装 Release 中的 APK"
  fi
  rm -rf "$MODPATH/app"
}

mkdir -p $DIR/bin $DIR/geo $DIR/config $DIR/logs $DIR/run $DIR/data
INSTALLED_VER=$(cat $DIR/.version 2>/dev/null | tr -d '\r\n ')
if [ -x $DIR/bin/mihomo ] && [ -n "$INSTALLED_VER" ] && ! ver_lt "$INSTALLED_VER" "$CORE_VER"; then
  ui_print "- 保留已安装内核 $INSTALLED_VER"
else
  if [ -n "$INSTALLED_VER" ]; then
    ui_print "- 升级内置内核 $INSTALLED_VER -> $CORE_VER"
  else
    ui_print "- 安装内核 $CORE_VER"
  fi
  cp -f $MODPATH/bin/mihomo $DIR/bin/mihomo.new
  chmod 755 $DIR/bin/mihomo.new
  mv -f $DIR/bin/mihomo.new $DIR/bin/mihomo
  echo "$CORE_VER" > $DIR/.version
fi
ui_print "- 安装 geo 数据库"
cp -f $MODPATH/geo/geoip.metadb $DIR/data/geoip.metadb 2>/dev/null
cp -f $MODPATH/geo/geosite.dat $DIR/data/geosite.dat 2>/dev/null
ui_print "- 安装 WebUI 运行时"
cp -f $MODPATH/gen.sh $DIR/gen.sh
chmod 755 $DIR/gen.sh
[ -f $DIR/subs.list ] || : > $DIR/subs.list
cp -f $MODPATH/update_core.sh $DIR/update_core.sh
chmod 755 $DIR/update_core.sh
cp -f $MODPATH/update_geo.sh $DIR/update_geo.sh
chmod 755 $DIR/update_geo.sh
ui_print "- 安装控制脚本与切网守护"
cp -f $MODPATH/ctl.sh $DIR/ctl.sh
chmod 755 $DIR/ctl.sh
if [ ! -f $DIR/.version ]; then echo "$CORE_VER" > $DIR/.version; fi

install_companion_app

ui_print "- 完成，重启后生效（支持 TunClash App 或模块 WebUI 控制）"
