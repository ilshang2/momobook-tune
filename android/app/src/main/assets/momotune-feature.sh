#!/system/bin/sh
# momotune 用 root 開關「音量鍵翻頁」「關螢幕手勢」「待機儀表板」的安裝腳本（由 Root.java 呼叫）。
#   momotune-feature.sh keys|gesture on|off
#   momotune-feature.sh dash <分鐘，-1＝關>
# 每一步都檢查；失敗時印出原因、回復原狀、結束碼不是 0。素材（.sh、.conf、.kl）要跟本檔放在同一個資料夾。
R=${MOMOTUNE_ROOT:-}   # 只有測試會設定
SRC=${0%/*}
SD=$R/data/adb/service.d
KLD=$R/data/system/devices/keylayout
KL=$KLD/gpio-keys.kl
DRV=$R/sys/bus/platform/drivers/gpio-keys
GM=$R/sys/devices/platform/fe5a0000.i2c/i2c-1/1-0038/fts_gesture_mode
HA=$R/data/adb/momobook-ha
BAK=$R/dev/.momotune-bak

fail() { echo "$*"; exit 1; }

# 這個檔是不是 momotune 裝的：內容相同、有版本標記、或是 0.5 以前發布過的版本
mine() {
  cmp -s "$1" "$SRC/${1##*/}" && return 0
  grep -q '^# MOMOTUNE-[KG]E' "$1" 2>/dev/null && return 0
  case "$(md5sum < "$1" 2>/dev/null | cut -c1-32)" in
    d560d390982ed432fc1f5b5cd0532879|fc4d8dd7de859dbb6298e4549a0bcc6c|6a8208b76a7fd1704c306b79e1a59eef) return 0 ;;
  esac
  return 1
}

# 開機腳本資料夾裡有沒有別人的同類腳本：$1＝自己的檔名，$2＝特徵字串
conflict() {
  for f in "$SD"/*; do
    [ -f "$f" ] || continue
    if [ "${f##*/}" = "$1" ]; then
      mine "$f" || fail "已經有不是 momotune 的 $1（可能是其他改機工具修改過的版本），沒有變更。請先在原本的工具關閉，或自行移走 $f"
    elif grep -q "$2" "$f" 2>/dev/null; then
      case "${f##*/}" in
        momo-*) who="molauncher／moobook-888-launcher" ;;
        *) who="其他工具" ;;
      esac
      fail "$who 已經開啟同樣的功能（${f##*/}），沒有變更。兩邊同時跑會重複動作，請先在那邊關閉"
    fi
  done
}

# 停掉執行中的腳本和它的 getevent：$1＝腳本檔名，$2＝輸入裝置名稱
stop() {
  pkill -f "service.d/$1" 2>/dev/null
  run=$R/dev/.${1%.sh}
  p=$(cat "$run/getevent" 2>/dev/null)
  [ -n "$p" ] && grep -q getevent "/proc/$p/cmdline" 2>/dev/null && kill "$p" 2>/dev/null
  # 舊版沒有記錄 getevent 的編號
  for e in "$R"/sys/class/input/event*; do
    [ "$(cat "$e/device/name" 2>/dev/null)" = "$2" ] && pkill -f "getevent -ql.* /dev/input/${e##*/}\$" 2>/dev/null
  done
  rm -rf "$run"
  return 0
}

start() {
  nohup sh "$SD/$1" now </dev/null >/dev/null 2>&1 &
  sleep 2
  p=$(cat "$R/dev/.${1%.sh}/pid" 2>/dev/null)
  [ -n "$p" ] && kill -0 "$p" 2>/dev/null
}

put() { cp "$1" "$2.tmp" && chmod "$3" "$2.tmp" && mv "$2.tmp" "$2" && cmp -s "$1" "$2"; }

# 重新綁定 gpio-keys 驅動，讓系統重讀按鍵對應檔
rebind() {
  [ -e "$DRV/bind" ] || return 1
  [ -e "$DRV/gpio-keys" ] && { echo gpio-keys > "$DRV/unbind" || return 1; }
  sleep 1
  for i in 1 2 3; do
    echo gpio-keys > "$DRV/bind" 2>/dev/null
    [ -e "$DRV/gpio-keys" ] && return 0
    sleep 1
  done
  return 1
}
kl_loaded() {
  for i in 1 2 3 4 5; do
    dumpsys input 2>/dev/null | grep -q 'KeyLayoutFile: /data/system/devices/keylayout/gpio-keys.kl' && return 0
    sleep 1
  done
  return 1
}

# 開啟前先留一份原狀（只可能是自己的舊版或沒有），失敗時放回去
backup() {
  rm -rf "$BAK"; mkdir "$BAK" || fail "無法建立暫存資料夾，沒有變更"
  for f in "$@"; do [ ! -f "$f" ] || cp -p "$f" "$BAK/" || fail "無法備份 $f，沒有變更"; done
}
restore() {
  for f in "$@"; do
    if [ -f "$BAK/${f##*/}" ]; then cp -p "$BAK/${f##*/}" "$f"; else rm -f "$f"; fi
  done
}

keys_undo() {
  stop momotune-keys.sh gpio-keys
  restore "$KL" "$SD/momotune-keys.sh"
  rebind || echo "（驅動沒有重新綁定成功，請重新開機）"
  [ -f "$SD/momotune-keys.sh" ] && [ -f "$KL" ] && start momotune-keys.sh
  rm -rf "$BAK"
  fail "$1，已回復原狀"
}

case "$1:$2" in
  keys:on)
    conflict momotune-keys.sh gpio-keys
    [ ! -f "$KL" ] || cmp -s "$KL" "$SRC/gpio-keys.kl" ||
      fail "系統已經有不同內容的音量鍵對應檔（$KL），可能是其他改機工具裝的，沒有變更"
    [ -e "$DRV/bind" ] || fail "找不到 gpio-keys 驅動，這台機器可能不支援，沒有變更"
    backup "$KL" "$SD/momotune-keys.sh"
    stop momotune-keys.sh gpio-keys
    mkdir -p "$KLD" "$SD" || keys_undo "建立資料夾失敗"
    put "$SRC/gpio-keys.kl" "$KL" 644 || keys_undo "寫入音量鍵對應檔失敗"
    chown -R system:system "$R/data/system/devices" || keys_undo "設定對應檔擁有者失敗"
    restorecon -R "$R/data/system/devices" || keys_undo "設定對應檔安全標籤失敗"
    put "$SRC/momotune-keys.sh" "$SD/momotune-keys.sh" 755 || keys_undo "寫入開機腳本失敗"
    [ -f "$R/data/adb/momotune-keys.conf" ] || put "$SRC/momotune-keys.conf" "$R/data/adb/momotune-keys.conf" 644 || keys_undo "寫入設定檔失敗"
    rebind || keys_undo "重新綁定按鍵驅動失敗"
    kl_loaded || keys_undo "系統沒有讀到音量鍵對應檔"
    start momotune-keys.sh || keys_undo "翻頁腳本沒有跑起來"
    rm -rf "$BAK" ;;
  keys:off)
    if [ -f "$SD/momotune-keys.sh" ]; then
      mine "$SD/momotune-keys.sh" || fail "momotune-keys.sh 不是 momotune 的版本，沒有移除"
    fi
    stop momotune-keys.sh gpio-keys
    rm -f "$SD/momotune-keys.sh" || fail "刪除開機腳本失敗"
    if [ -f "$KL" ] && cmp -s "$KL" "$SRC/gpio-keys.kl"; then
      rm -f "$KL" || fail "刪除音量鍵對應檔失敗"
      rebind || fail "已移除，但按鍵驅動沒有重新綁定成功，請重新開機"
    fi ;;
  gesture:on)
    conflict momotune-gesture.sh fts_gesture_mode
    [ -e "$GM" ] || fail "找不到觸控晶片的手勢開關，這台機器可能不支援，沒有變更"
    backup "$SD/momotune-gesture.sh"
    stop momotune-gesture.sh fts_ts
    if mkdir -p "$SD" && put "$SRC/momotune-gesture.sh" "$SD/momotune-gesture.sh" 755 &&
       { [ -f "$R/data/adb/momotune-gesture.conf" ] || put "$SRC/momotune-gesture.conf" "$R/data/adb/momotune-gesture.conf" 644; } &&
       start momotune-gesture.sh
    then rm -rf "$BAK"
    else
      stop momotune-gesture.sh fts_ts
      restore "$SD/momotune-gesture.sh"
      if [ -f "$SD/momotune-gesture.sh" ]; then start momotune-gesture.sh; else echo 0 > "$GM"; fi
      rm -rf "$BAK"
      fail "手勢腳本安裝或啟動失敗，已回復原狀"
    fi ;;
  gesture:off)
    if [ -f "$SD/momotune-gesture.sh" ]; then
      mine "$SD/momotune-gesture.sh" || fail "momotune-gesture.sh 不是 momotune 的版本，沒有移除"
    fi
    stop momotune-gesture.sh fts_ts
    rm -f "$SD/momotune-gesture.sh" || fail "刪除開機腳本失敗"
    [ ! -e "$GM" ] || echo 0 > "$GM" || fail "已移除，但觸控晶片的手勢模式沒有關掉，請重新開機" ;;
  dash:*)
    case "$2" in -1) ;; ''|*[!0-9]*) fail "分鐘數不正確" ;; esac
    f=$HA/ha-report.sh
    if [ ! -f "$f" ]; then
      [ "$2" = -1 ] || fail "還沒裝 HA 回報腳本（ha/ha-report.sh），待機儀表板沒有開啟"
    elif grep -q 'am broadcast.*nolauncher' "$f"; then fail "HA 回報腳本是 molauncher／moobook-888-launcher 的版本，待機圖由它管理，沒有變更"
    elif grep -q 'am broadcast.*tw\.kichha' "$f"; then fail "HA 回報腳本是 kichhalauncher 的版本，待機圖由它管理，沒有變更"
    elif ! grep -q 'tw\.momotune/\.HaCardWidget' "$f"; then fail "HA 回報腳本不是 momotune 的版本，待機圖由其他工具管理，沒有變更"
    fi
    if [ "$2" = -1 ]; then
      rm -f "$HA/dash" || fail "關閉失敗"
      # 屬性本來就不存在時 resetprop 會回傳失敗，所以看結果
      [ -z "$(getprop persist.sys.mogu.wallpaper)" ] || resetprop -p --delete persist.sys.mogu.wallpaper
      [ -z "$(getprop persist.sys.mogu.wallpaper)" ] || fail "待機圖設定沒有清掉"
    else
      echo "$2" > "$HA/dash" || fail "寫入失敗"
    fi ;;
  *) fail "用法：momotune-feature.sh keys|gesture on|off，或 dash <分鐘|-1>" ;;
esac
exit 0
