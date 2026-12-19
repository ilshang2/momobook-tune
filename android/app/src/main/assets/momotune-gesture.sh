#!/system/bin/sh
# momoBOOK 關螢幕手勢：螢幕關閉時在觸控面板上畫字母，叫醒並打開指定 App。
# 觸控晶片 fts_ts（FocalTech）本身就支援，只是原廠沒打開 fts_gesture_mode。
# 放在 /data/adb/service.d/（Magisk 開機自動執行）。對應表：/data/adb/momotune-gesture.conf
#   KEY_O=com.hyread.reader.v3     # 畫 O
#   KEY_M=com.moan.momoeinkreader  # 畫 M
#   KEY_UP=home                    # 往上滑：只叫醒回桌面
# 每次手勢都記在 /data/adb/momotune-gesture.log（最後 50 筆）。
G=/sys/devices/platform/fe5a0000.i2c/i2c-1/1-0038
CONF=/data/adb/momotune-gesture.conf
LOG=/data/adb/momotune-gesture.log

while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
sleep 10
[ -f $CONF ] || exit 0
echo 1 > $G/fts_gesture_mode

dev=""
for e in /sys/class/input/event*; do [ "$(cat $e/device/name)" = fts_ts ] && dev=/dev/input/${e##*/}; done
[ -n "$dev" ] || exit 1

getevent -ql $dev | while read -r a b c d; do
  # 單一裝置時格式是「EV_KEY KEY_C DOWN」，保險起見也接受前面帶裝置路徑的格式
  case "$a" in /dev/*) a=$b; b=$c; c=$d ;; esac
  [ "$a" = EV_KEY ] && [ "$c" = DOWN ] || continue
  case "$b" in BTN_TOUCH|BTN_TOOL_FINGER) continue ;; esac
  echo "$(date '+%m-%d %H:%M:%S') $b" >> $LOG
  tail -50 $LOG > $LOG.tmp && mv $LOG.tmp $LOG
  target=$(tr -d '\r' < $CONF | grep "^$b=" | head -1 | cut -d= -f2 | cut -d' ' -f1)
  [ -n "$target" ] || continue
  input keyevent KEYCODE_WAKEUP
  if [ "$target" = home ]; then
    input keyevent KEYCODE_HOME
  else
    monkey -p "$target" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  fi
done
