#!/system/bin/sh
# momoBOOK 音量鍵翻頁：在閱讀 App 裡音量下＝下一頁、音量上＝上一頁；其他地方照常調音量。
# 做法：/data/system/devices/keylayout/gpio-keys.kl 把兩個鍵改成系統不處理的 F11／F12，
# 這個腳本直接讀原始按鍵事件，再依前景 App 決定要翻頁還是調音量。
# 放在 /data/adb/service.d/。關閉：刪掉本檔與 kl 檔後重開機（或重新綁定 gpio-keys 驅動）。
KL=/data/system/devices/keylayout/gpio-keys.kl
LOG=/data/adb/momotune-keys.log

while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
sleep 8
[ -f $KL ] || exit 0

dev=""
for e in /sys/class/input/event*; do [ "$(cat $e/device/name)" = gpio-keys ] && dev=/dev/input/${e##*/}; done
[ -n "$dev" ] || exit 1

getevent -ql $dev | while read -r a b c d; do
  case "$a" in /dev/*) a=$b; b=$c; c=$d ;; esac
  [ "$a" = EV_KEY ] && [ "$c" = DOWN ] || continue
  fg=$(dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | sed 's/.* u0 \([^/]*\)\/.*/\1/')
  case "$fg" in
    com.hyread.reader.v3|tw.ebookservice.voler|tw.edu.nlpi.reader|com.readmoo.mooreader.v2|com.moan.momoeinkreader)
      # 點右緣＝下一頁、左緣＝上一頁（避開中間會叫出選單的區域）
      if [ "$b" = KEY_VOLUMEDOWN ]; then input tap 1180 840; else input tap 84 840; fi ;;
    org.koreader.launcher*)
      if [ "$b" = KEY_VOLUMEDOWN ]; then input keyevent KEYCODE_PAGE_DOWN; else input keyevent KEYCODE_PAGE_UP; fi ;;
    *)
      if [ "$b" = KEY_VOLUMEDOWN ]; then input keyevent KEYCODE_VOLUME_DOWN; else input keyevent KEYCODE_VOLUME_UP; fi ;;
  esac
  echo "$(date '+%m-%d %H:%M:%S') $b $fg" >> $LOG
  tail -30 $LOG > $LOG.tmp && mv $LOG.tmp $LOG
done
