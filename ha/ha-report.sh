#!/system/bin/sh
# momoBOOK → Home Assistant 狀態回報（需 root，Magisk service.d 開機自動執行）
# 每 5 分鐘送一次：電量、充電狀態、溫度、螢幕、目前 App、Wi-Fi 訊號。
# 螢幕關閉、裝置休眠時不會執行（不會為了回報把它叫醒），醒來後下一輪補上。
# 設定放在 $D：url、token（HA 長期存取權杖）、pin（HA 憑證 SHA-256），只有 root 讀得到。
# 選用：$D/card 存在時，同時從 HA 讀幾個實體，送到 momotune 的「HA 狀態卡」桌面小工具（格式見 ha/README.md）。
D=/data/adb/momobook-ha
INTERVAL=${INTERVAL:-300}

while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
sleep 30

post() { CLASSPATH=$D/hapost.dex app_process /system/bin HaPost $D "$1" "$2" >/dev/null 2>&1; }

# 讀 $D/card，從 HA 取值，組成文字卡送給 momotune 的桌面小工具
card() {
  [ -f $D/card ] || return
  title=HA; body=""; row=""; n=0; ok=0
  while IFS='|' read -r lab ent fmt; do
    case "$lab" in
      '#'*|'') continue ;;
      title=*) title=${lab#title=}; continue ;;
    esac
    j=$(CLASSPATH=$D/hapost.dex app_process /system/bin HaPost $D "$ent" </dev/null 2>/dev/null)
    st=$(echo "$j" | grep -o '"state":"[^"]*"' | head -1 | cut -d'"' -f4)
    unit=$(echo "$j" | grep -o '"unit_of_measurement":"[^"]*"' | head -1 | cut -d'"' -f4)
    case "$unit" in ""|%|°*) ;; *) unit=" $unit" ;; esac
    if [ -z "$st" ] || [ "$st" = unavailable ] || [ "$st" = unknown ]; then
      val="—"
    else
      ok=1
      case "$fmt" in
        *=*) val=$st; for kv in $(echo "$fmt" | tr ';' ' '); do [ "${kv%%=*}" = "$st" ] && val=${kv#*=}; done ;;
        [0-9]) val="$(printf "%.${fmt}f" "$st" 2>/dev/null || echo "$st")$unit" ;;
        *) val="$st$unit" ;;
      esac
    fi
    item="$lab $val"
    if [ $n -eq 0 ]; then row=$item; n=1; else row="$row　　$item"; n=0; body="$body${body:+|}$row"; row=""; fi
  done < $D/card
  [ -n "$row" ] && body="$body${body:+|}$row"
  [ $ok = 1 ] && am broadcast -n tw.momotune/.HaCardWidget -a tw.momotune.HA_CARD \
    --es title "$title" --es body "$body" --es time "$(date +%H:%M)" >/dev/null 2>&1
}

label() {
  case "$1" in
    com.hyread.reader.v3) echo HyRead ;;
    tw.ebookservice.voler) echo 台灣雲端書庫 ;;
    tw.edu.nlpi.reader) echo iLib ;;
    com.readmoo.mooreader.v2) echo 讀墨 ;;
    com.moan.momoeinkreader) echo momoBOOK ;;
    org.cromite.cromite) echo 瀏覽器 ;;
    org.koreader.launcher*) echo KOReader ;;
    local.momobook.dashboard|*launcher*) echo 桌面 ;;
    tw.momotune) echo momotune ;;
    "") echo 無 ;;
    *) echo "$1" ;;
  esac
}

while true; do
  B=/sys/class/power_supply/battery
  cap=$(cat $B/capacity)
  case "$(cat $B/status)" in
    Charging) st=充電中 ;; Full) st=已充滿 ;; Discharging|"Not charging") st=未充電 ;; *) st=$(cat $B/status) ;;
  esac
  temp=$(( $(cat $B/temp) / 10 ))
  mv=$(( $(cat $B/voltage_now) / 1000 ))
  if dumpsys power 2>/dev/null | grep -q "mWakefulness=Awake"; then scr=on; else scr=off; fi
  pkg=$(dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity | sed 's/.* u0 \([^/]*\)\/.*/\1/')
  app=$(label "$pkg")
  rssi=$(awk '/wlan0/ {gsub("\\.","",$4); print $4}' /proc/net/wireless)

  post sensor.momobook_battery "{\"state\":\"$cap\",\"attributes\":{\"friendly_name\":\"momoBOOK 電量\",\"unit_of_measurement\":\"%\",\"device_class\":\"battery\",\"state_class\":\"measurement\",\"charging\":\"$st\",\"temperature_c\":$temp,\"voltage_mv\":$mv}}"
  post binary_sensor.momobook_screen "{\"state\":\"$scr\",\"attributes\":{\"friendly_name\":\"momoBOOK 螢幕\",\"icon\":\"mdi:book-open-page-variant\"}}"
  post sensor.momobook_app "{\"state\":\"$app\",\"attributes\":{\"friendly_name\":\"momoBOOK 目前 App\",\"package\":\"$pkg\",\"icon\":\"mdi:book-open-variant\"}}"
  [ -n "$rssi" ] && post sensor.momobook_wifi "{\"state\":\"$rssi\",\"attributes\":{\"friendly_name\":\"momoBOOK Wi-Fi 訊號\",\"unit_of_measurement\":\"dBm\",\"device_class\":\"signal_strength\",\"state_class\":\"measurement\"}}"
  card
  sleep $INTERVAL
done
