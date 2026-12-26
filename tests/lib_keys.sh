# test_keys*.sh 共用：假的 getevent／input／dumpsys／sendevent 與假的系統資料夾（MOMOTUNE_ROOT）
S=$PWD/keys/momotune-keys.sh
T=$(mktemp -d); export T MOMOTUNE_ROOT=$T/r
trap '[ -n "$pid" ] && kill $pid 2>/dev/null; rm -rf "${T:?}"' EXIT
R=$MOMOTUNE_ROOT
fail() { echo "失敗：$*"; echo "--- 動作"; cat "$T/calls" 2>/dev/null; exit 1; }

mkdir -p "$T/bin" "$R/dev/input" "$R/data/adb" "$R/data/system/devices/keylayout" "$R/sys/class/input/event3/device" "$R/sys/class/input/event2/device"
echo gpio-keys > "$R/sys/class/input/event3/device/name"; echo fts_ts > "$R/sys/class/input/event2/device/name"
touch "$R/dev/input/event3" "$R/dev/input/event2"
KL=$R/data/system/devices/keylayout/gpio-keys.kl CONF=$R/data/adb/momotune-keys.conf LOG=$R/data/adb/momotune-keys.log
cp keys/gpio-keys.kl "$KL"

fake() { cat > "$T/bin/$1"; chmod +x "$T/bin/$1"; }
fake getprop <<'X'
#!/bin/sh
echo 1
X
fake sleep <<'X'
#!/bin/sh
echo "$1" >> $T/slept
[ "$1" = 30 ] && exec /usr/bin/sleep 0.5
exec /usr/bin/sleep 0.02
X
# 從管道讀劇本，像真的裝置一樣一直等；$T/eof 存在時立刻結束
fake getevent <<'X'
#!/bin/sh
[ "$1" = -lp ] && { cat $T/axes; exit; }
echo start >> $T/ge
[ -f $T/eof ] && exit
while IFS= read -r l; do echo "$l"; done < $T/feed
X
fake dumpsys <<'X'
#!/bin/sh
case $1 in
  window) echo "  mCurrentFocus=Window{1a2b u0 $(cat $T/fg)/x.Act}" ;;
  input) echo "      SurfaceOrientation: $(cat $T/rot)" ;;
esac
X
for c in input service; do printf '#!/bin/sh\necho "%s $*" >> $T/calls\n' $c | fake $c; done
printf '#!/bin/sh\nshift\necho "send $*" >> $T/calls\n[ ! -f $T/sendfail ]\n' | fake sendevent
export PATH=$T/bin:$PATH
echo 0 > "$T/rot"; : > "$T/axes"

mkfifo "$T/feed" "$T/idle"; exec 7<>"$T/feed" 8<>"$T/idle"
pause() { read -r -t 0.05 -u 8 || true; }   # 等一下，不開子程序（Windows 上開程序很慢）
wait_for() { local i; for ((i = 0; i < 1500; i++)); do eval "$1" && return 0; pause; done; return 1; }
boot() {
  cp keys/gpio-keys.kl "$KL"; rm -f "$T/ge"
  $SH "$S" now & pid=$!
  wait_for '[ -f "$T/ge" ]' || fail "腳本沒有開始讀按鍵"
}
halt() {
  kill $pid; wait $pid 2>/dev/null
  [ ! -e "$R/dev/.momotune-keys" ] || fail "結束後鎖沒有清掉"
}
# play <鍵> <按住毫秒> <前景 App>：送一次按鍵，等腳本寫完記錄
play() {
  echo "$3" > "$T/fg"; : > "$T/calls"; rm -f "$LOG"
  printf '[   12345.100000] EV_KEY       KEY_%s DOWN\n[   12345.100000] EV_SYN SYN_REPORT 00000000\n[   %d.%03d000] EV_KEY KEY_%s UP\n' "$1" $((12345 + (100 + $2) / 1000)) $(((100 + $2) % 1000)) "$1" >&7
  wait_for '[ -s "$LOG" ] && [ ! -e "$LOG.tmp" ]' || fail "按鍵沒有反應：$*"
}
expect() { [ "$(cat "$T/calls")" = "$1" ] || fail "$2；預期：$1"; }

