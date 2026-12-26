#!/system/bin/sh
# MOMOTUNE-GESTURE 2（這一行是 momotune 用來認出自己的版本，請保留）
# momoBOOK 關螢幕手勢：螢幕關閉時在觸控面板上畫字母，叫醒並打開指定 App。
# 觸控晶片 fts_ts（FocalTech）本身就支援，只是原廠沒打開 fts_gesture_mode。
# 放在 /data/adb/service.d/（Magisk 開機自動執行）。對應表：/data/adb/momotune-gesture.conf
#   KEY_O=com.hyread.reader.v3     # 畫 O
#   KEY_M=com.moan.momoeinkreader  # 畫 M
#   KEY_UP=home                    # 往上滑：只叫醒回桌面
# 每次手勢都記在 /data/adb/momotune-gesture.log（最後 50 筆）。
R=${MOMOTUNE_ROOT:-}   # 只有測試會設定
G=$R/sys/devices/platform/fe5a0000.i2c/i2c-1/1-0038
CONF=$R/data/adb/momotune-gesture.conf
LOG=$R/data/adb/momotune-gesture.log
RUN=$R/dev/.momotune-gesture   # 在記憶體裡，重開機自動消失

# 只跑一份：重複按「開」時，後來的那一份直接結束
alive() { [ -n "$1" ] && grep -q momotune-gesture "/proc/$1/cmdline" 2>/dev/null; }
lock() {
  mkdir "$RUN" 2>/dev/null && { echo $$ > "$RUN/pid"; return 0; }
  alive "$(cat "$RUN/pid" 2>/dev/null)" && return 1
  sleep 1   # 對方可能剛建好資料夾、還沒寫進 pid
  alive "$(cat "$RUN/pid" 2>/dev/null)" && return 1
  rm -rf "$RUN"
  mkdir "$RUN" 2>/dev/null && echo $$ > "$RUN/pid"
}
stop_getevent() {
  p=$(cat "$RUN/getevent" 2>/dev/null)
  [ -n "$p" ] && grep -q getevent "/proc/$p/cmdline" 2>/dev/null && kill "$p" 2>/dev/null
  rm -f "$RUN/getevent"
}
cleanup() {
  [ "${BASHPID:-$$}" = $$ ] || return
  [ "$(cat "$RUN/pid" 2>/dev/null)" = $$ ] || return
  stop_getevent
  rm -rf "$RUN"
}

gesture_loop() {
  while read -r a b c d; do
    # 單一裝置時格式是「EV_KEY KEY_C DOWN」，保險起見也接受前面帶裝置路徑的格式
    case "$a" in /dev/*) a=$b; b=$c; c=$d ;; esac
    [ "$a" = EV_KEY ] && [ "$c" = DOWN ] || continue
    case "$b" in BTN_TOUCH|BTN_TOOL_FINGER) continue ;; esac
    echo "$(date '+%m-%d %H:%M:%S') $b" >> "$LOG"
    tail -n 50 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
    target=$(tr -d '\r' < "$CONF" | grep "^$b=" | head -n 1 | cut -d= -f2 | cut -d' ' -f1)
    [ -n "$target" ] || continue
    input keyevent KEYCODE_WAKEUP </dev/null
    if [ "$target" = home ]; then
      input keyevent KEYCODE_HOME </dev/null
    else
      monkey -p "$target" -c android.intent.category.LAUNCHER 1 </dev/null >/dev/null 2>&1
    fi
  done
}

lock || exit 0
trap cleanup EXIT
trap 'exit 143' TERM INT
if [ "$1" != now ]; then
  while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
  sleep 10
fi
[ -f "$CONF" ] || exit 0
echo 1 > "$G/fts_gesture_mode" || exit 1

dev=""
for e in "$R"/sys/class/input/event*; do
  [ "$(cat "$e/device/name" 2>/dev/null)" = fts_ts ] && dev=$R/dev/input/${e##*/}
done
[ -n "$dev" ] || exit 1

{
  getevent -ql "$dev" </dev/null 2>/dev/null &
  echo $! > "$RUN/getevent"
  wait $!
} | gesture_loop &
wait $!
exit 0
