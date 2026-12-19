#!/system/bin/sh
# momoBOOK → Home Assistant 狀態回報（需 root，Magisk service.d 開機自動執行）
# 每 5 分鐘送一次：電量、充電狀態、溫度、螢幕、目前 App、Wi-Fi 訊號。
# 螢幕關閉、裝置休眠時不會執行（不會為了回報把它叫醒），醒來後下一輪補上。
# 設定放在 $D：url、token（HA 長期存取權杖）、pin（HA 憑證 SHA-256），只有 root 讀得到。
# 選用：$D/card 存在時，同時從 HA 讀幾個實體，送到 momotune 的「HA 狀態卡」桌面小工具（格式見 ha/README.md）。
# 選用：$D/dash 存在時，另外產生待機儀表板（螢幕關閉時顯示日期、天氣、狀態卡）。
D=/data/adb/momobook-ha
INTERVAL=${INTERVAL:-300}

while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
sleep ${STARTDELAY:-30}

post() { CLASSPATH=$D/hapost.dex app_process /system/bin HaPost $D "$1" "$2" >/dev/null 2>&1; }

# 讀 $D/card，從 HA 取值，組成文字卡送給 momotune 的桌面小工具
card() {
  CARD=$D/card; [ -f $CARD ] || CARD=/dev/null
  title=HA; body=""; row=""; n=0; ok=0
  while IFS='|' read -r lab ent fmt warn; do
    case "$lab" in
      '#'*|'') continue ;;
      title=*) title=${lab#title=}; continue ;;
    esac
    j=$(CLASSPATH=$D/hapost.dex app_process /system/bin HaPost $D "$ent" </dev/null 2>/dev/null)
    hs=$(echo "$j" | grep -o '"state":"[^"]*"' | head -1 | cut -d'"' -f4)
    unit=$(echo "$j" | grep -o '"unit_of_measurement":"[^"]*"' | head -1 | cut -d'"' -f4)
    case "$unit" in ""|%|°*) ;; *) unit=" $unit" ;; esac
    if [ -z "$hs" ] || [ "$hs" = unavailable ] || [ "$hs" = unknown ]; then
      val="—"
    else
      ok=1
      case "$fmt" in
        *=*) val=$hs; for kv in $(echo "$fmt" | tr ';' ' '); do [ "${kv%%=*}" = "$hs" ] && val=${kv#*=}; done ;;
        [0-9]) val="$(printf "%.${fmt}f" "$hs" 2>/dev/null || echo "$hs")$unit" ;;
        *) val="$hs$unit" ;;
      esac
    fi
    item="$lab $val"
    # 第 4 欄警示條件：>數字、<數字、=狀態；成立時前面加 !，小工具與待機圖會用紅色
    if [ -n "$warn" ] && [ -n "$hs" ]; then
      th=${warn#?}
      case "$warn" in
        \>*) awk -v a="$hs" -v b="$th" 'BEGIN{exit !(a+0>b+0)}' && item="!$item" ;;
        \<*) awk -v a="$hs" -v b="$th" 'BEGIN{exit !(a+0<b+0)}' && item="!$item" ;;
        =*) [ "$hs" = "$th" ] && item="!$item" ;;
      esac
    fi
    if [ $n -eq 0 ]; then row=$item; n=1; else row="$row　　$item"; n=0; body="$body${body:+|}$row"; row=""; fi
  done < $CARD
  [ -n "$row" ] && body="$body${body:+|}$row"
  [ $ok = 1 ] || title=""
  reading
  # HA 留言：如果 HA 有 input_text.momobook_message（或 card 檔裡 message= 指定的實體），非空就顯示在最上面
  msgent=$(tr -d '\r' < $CARD | grep '^message=' | head -1 | cut -d= -f2); [ -n "$msgent" ] || msgent=input_text.momobook_message
  mj=$(CLASSPATH=$D/hapost.dex app_process /system/bin HaPost $D "$msgent" </dev/null 2>/dev/null)
  msg=$(echo "$mj" | grep -o '"state":"[^"]*"' | head -1 | cut -d'"' -f4)
  case "$msg" in unknown|unavailable|"$msgent 404"*) msg="" ;; esac
  echo "$mj" | grep -q '"state"' || msg=""
  set -- --es r30 "$r30" --es message "$msg" --es weather "$(weather)" --es battery "電量 $cap% $st$est" --es holiday "$(holiday)" --es r7 "$r7" --ei streak $streak
  [ -n "$title" ] && set -- "$@" --es title "$title" --es body "$body" --es time "$(date +%H:%M)"
  [ -f $D/dash ] && cover && :
  # 「沒接電源也重畫」旗標同步給 App（App 讀不到 /data/adb）
  F=/data/data/tw.momotune/files/dash_always
  if [ -f $D/dash_always ]; then [ -f $F ] || { touch $F; chown $(stat -c %u:%g /data/data/tw.momotune/files) $F; }; else rm -f $F; fi
  [ -f $D/dash ] && set -- "$@" --ez standby true --ei cap $cap
  dm=$(cat $D/dash 2>/dev/null); case "$dm" in ""|*[!0-9]*) dm=0 ;; esac
  if [ "$dm" -gt 0 ] && [ "$st" != 未充電 ]; then set -- "$@" --es next "$(date -d @$((now + dm * 60)) +%H:%M)"; else set -- "$@" --es next ""; fi
  am broadcast -n tw.momotune/.HaCardWidget -a tw.momotune.HA_CARD "$@" >/dev/null 2>&1
  [ -f $D/dash ] && standby
}

# 天氣：借用 molauncher 桌面已經抓好的 Open-Meteo 資料（不另外連網）
weather() {
  X=/data/data/local.momobook.dashboard/shared_prefs/weather.xml
  [ -f $X ] || return
  cj=$(grep 'name="city"' $X | sed 's/&quot;/"/g')
  name=$(echo "$cj" | grep -o '"name":"[^"]*"' | cut -d'"' -f4)
  lat=$(echo "$cj" | grep -o '"latitude":[0-9.]*' | cut -d: -f2)
  fc=$(grep "forecast:$lat," $X | sed 's/&quot;/"/g')
  num() { echo "$fc" | grep -o "\"$1\":[-0-9.]*" | head -1 | cut -d: -f2; }
  tmp=$(num temp); lo=$(num low); hi=$(num high); code=$(num code)
  [ -n "$tmp" ] || return
  case "$code" in
    0) w=晴 ;; 1) w=大致晴朗 ;; 2) w=多雲 ;; 3) w=陰 ;; 45|48) w=霧 ;;
    51|53|55|56|57) w=毛毛雨 ;; 61|63|65|66|67) w=雨 ;; 80|81|82) w=陣雨 ;;
    71|73|75|77|85|86) w=雪 ;; 95|96|99) w=雷雨 ;; *) w="" ;;
  esac
  printf '%s %.0f°C %s · %.0f–%.0f°' "$name" "$tmp" "$w" "$lo" "$hi"
}

# 待機儀表板：momotune 畫好的 PNG 複製到 hwcomposer 讀的待機圖位置
# 書封模式用：HyRead 記下的「最後閱讀封面」複製給 momotune（App 讀不到別的 App 的資料夾）
cover() {
  F=/data/data/tw.momotune/files; own=$(stat -c %u:%g $F)
  # HyRead：最後閱讀封面；mtime 設成 HyRead 寫下它的時間，App 用來和 momo 比誰比較新
  pf=/data/data/com.hyread.reader.v3/shared_prefs/HIBERNATE_PIC.xml
  f=$(sed -n 's:.*<string name="LastReadCover">\(.*\)</string>.*:\1:p' $pf 2>/dev/null)
  if [ -n "$f" ] && [ -s "$f" ] && ! cmp -s "$f" $F/cover.jpg; then
    cp "$f" $F/cover.tmp && mv $F/cover.tmp $F/cover.jpg; chown $own $F/cover.jpg; chmod 600 $F/cover.jpg
  fi
  [ -f $F/cover.jpg ] && touch -r $pf $F/cover.jpg
  # momoBOOK Reader：書櫃資料庫複本給 App 查（裝置上沒有 sqlite3）
  db=/data/data/com.moan.momoeinkreader/databases/mybook-room.db
  if [ -f $db ]; then
    for x in "" -wal; do [ -f $db$x ] && ! cmp -s $db$x $F/momo.db$x && cp $db$x $F/momo.db$x && chown $own $F/momo.db$x && chmod 600 $F/momo.db$x; done
  fi
  # App 查到的 momo 封面路徑（本機檔或網址）→ 複製／下載成 cover_momo.jpg
  p=$(cat $F/momo_cover_path 2>/dev/null)
  case "$p" in
    /*) [ -s "$p" ] && ! cmp -s "$p" $F/cover_momo.jpg && cp "$p" $F/cover_momo.jpg ;;
    http*) [ "$(cat $F/cover_momo.src 2>/dev/null)" = "$p" ] && [ -s $F/cover_momo.jpg ] || {
             /data/adb/magisk/busybox wget -q -T 20 -O $F/cover_momo.tmp "$p" && mv $F/cover_momo.tmp $F/cover_momo.jpg && echo "$p" > $F/cover_momo.src; } ;;
  esac
  [ -f $F/cover_momo.jpg ] && { chown $own $F/cover_momo.jpg; chmod 600 $F/cover_momo.jpg; }
  return 0
}

standby() {
  src=/data/data/tw.momotune/files/standby.png
  [ -s $src ] || return
  cp $src /data/mogu/dash.tmp && mv /data/mogu/dash.tmp /data/mogu/dash.png
  chown system:system /data/mogu/dash.png; chmod 644 /data/mogu/dash.png
  [ "$(getprop persist.sys.mogu.wallpaper)" = /data/mogu/dash.png ] || setprop persist.sys.mogu.wallpaper /data/mogu/dash.png
}

# 拔掉電源後記下起點（時間 電量），經過 6 小時且掉 2% 以上就估每天耗電與剩餘天數；一充電就重來
drain() {
  est=""; days=null
  if [ "$st" != 未充電 ]; then rm -f $D/drain; return; fi
  [ -f $D/drain ] || echo "$now $cap" > $D/drain
  read t0 c0 < $D/drain
  dt=$((now - t0)); dc=$((c0 - cap))
  if [ $dt -ge 21600 ] && [ $dc -ge 2 ]; then
    days=$((cap * dt / (dc * 86400)))
    est="，約可用 $days 天"
  fi
}

# 閱讀時間：螢幕亮著、前景是閱讀 App 時，把兩輪之間的秒數記到 $D/read/日期
READAPPS=" com.hyread.reader.v3 tw.ebookservice.voler tw.edu.nlpi.reader com.readmoo.mooreader.v2 com.moan.momoeinkreader org.koreader.launcher org.koreader.launcher.fdroid "
track() {
  mkdir -p $D/read
  case "$READAPPS" in *" $1 "*) ;; *) return ;; esac
  [ "$2" = on ] || return
  e=$3; [ "$e" -gt 600 ] && e=600
  # 放著沒動不算：只算到最後一次觸控／翻頁後 5 分鐘（螢幕要 30 分鐘才自動關）
  idle=$(dumpsys power 2>/dev/null | grep -m1 "mLastUserActivityTime=" | sed 's/.*(\([0-9]*\) ms ago).*/\1/')
  case "$idle" in ""|*[!0-9]*) idle=0 ;; esac
  idle=$((idle / 1000))
  if [ $idle -gt 300 ]; then e=$((e - (idle - 300))); [ $e -lt 0 ] && e=0; fi
  f=$D/read/$(date +%Y-%m-%d); s=$(cat $f 2>/dev/null || echo 0); echo $((s + e)) > $f
}

# 近 7 天每日閱讀分鐘（逗號分隔，最後一個是今天）與連續閱讀天數
reading() {
  r30=""; i=29; sum7=0; sum30=0; prev7=0
  while [ $i -ge 0 ]; do
    d=$(date -d @$((now - i * 86400)) +%Y-%m-%d); s=$(cat $D/read/$d 2>/dev/null || echo 0)
    r30="$r30${r30:+,}$((s / 60))"; sum30=$((sum30 + s / 60)); [ $i -lt 7 ] && sum7=$((sum7 + s / 60)); [ $i -ge 7 ] && [ $i -lt 14 ] && prev7=$((prev7 + s / 60)); i=$((i - 1))
  done
  r7=""; i=6
  while [ $i -ge 0 ]; do
    d=$(date -d @$((now - i * 86400)) +%Y-%m-%d); s=$(cat $D/read/$d 2>/dev/null || echo 0)
    r7="$r7${r7:+,}$((s / 60))"; i=$((i - 1))
  done
  streak=0; i=0
  while [ $i -lt 366 ]; do
    d=$(date -d @$((now - i * 86400)) +%Y-%m-%d); s=$(cat $D/read/$d 2>/dev/null || echo 0)
    if [ "$s" -ge 300 ]; then streak=$((streak + 1)); elif [ $i -gt 0 ]; then break; fi
    i=$((i + 1))
  done
}

# 下一個有名字的國定假日（借用 molauncher 的行事曆資料）
holiday() {
  X=/data/data/local.momobook.dashboard/shared_prefs/roc_calendar.xml
  [ -f $X ] || return
  today=$(date +%Y-%m-%d)
  sed 's/&quot;/"/g' $X | grep -o '{"d":"[0-9-]*","h":true,"s":"[^"][^"]*"' | sed 's/{"d":"\([0-9-]*\)","h":true,"s":"\([^"]*\)"/\1 \2/' |
    awk -v t=$today '$1 >= t {print; exit}' | while read -r d n; do
      days=$(( ($(date -d "$d" +%s) - $(date -d "$today" +%s)) / 86400 ))
      if [ $days -eq 0 ]; then echo "今天是$n"; else echo "距$n還有 $days 天"; fi
    done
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

# 立架模式：$D/dash 的內容是幾分鐘叫醒一次（0 = 只在使用中更新），交給 momotune 的 AlarmManager
[ -f $D/dash ] && am broadcast -n tw.momotune/.DashAlarm -a tw.momotune.DASH_ALARM --ei minutes "$(cat $D/dash)" >/dev/null 2>&1
TICK=/data/data/tw.momotune/files/alarm_tick
last=0; lasttick=$(cat $TICK 2>/dev/null)
while true; do
  # 每 10 秒醒來看一次「牆上時間」：休眠時 sleep 會暫停，被立架模式鬧鐘叫醒時才會馬上補做
  now=$(date +%s); tick=$(cat $TICK 2>/dev/null)
  if [ $((now - last)) -lt $INTERVAL ] && [ "$tick" = "$lasttick" ]; then sleep 10; continue; fi
  el=$((now - last)); [ $last -eq 0 ] && el=0
  last=$now
  B=/sys/class/power_supply/battery
  cap=$(cat $B/capacity)
  case "$(cat $B/status)" in
    Charging) st=充電中 ;; Full) st=已充滿 ;; Discharging|"Not charging") st=未充電 ;; *) st=$(cat $B/status) ;;
  esac
  drain
  temp=$(( $(cat $B/temp) / 10 ))
  mv=$(( $(cat $B/voltage_now) / 1000 ))
  if dumpsys power 2>/dev/null | grep -q "mWakefulness=Awake"; then scr=on; else scr=off; fi
  pkg=$(dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity | sed 's/.* u0 \([^/]*\)\/.*/\1/')
  app=$(label "$pkg")
  track "$pkg" $scr $el
  today_min=$(( $(cat $D/read/$(date +%Y-%m-%d) 2>/dev/null || echo 0) / 60 ))
  rssi=$(awk '/wlan0/ {gsub("\\.","",$4); print $4}' /proc/net/wireless)

  post sensor.momobook_battery "{\"state\":\"$cap\",\"attributes\":{\"friendly_name\":\"momoBOOK 電量\",\"unit_of_measurement\":\"%\",\"device_class\":\"battery\",\"state_class\":\"measurement\",\"charging\":\"$st\",\"temperature_c\":$temp,\"voltage_mv\":$mv,\"days_left\":$days}}"
  post binary_sensor.momobook_screen "{\"state\":\"$scr\",\"attributes\":{\"friendly_name\":\"momoBOOK 螢幕\",\"icon\":\"mdi:book-open-page-variant\"}}"
  post sensor.momobook_app "{\"state\":\"$app\",\"attributes\":{\"friendly_name\":\"momoBOOK 目前 App\",\"package\":\"$pkg\",\"icon\":\"mdi:book-open-variant\"}}"
  reading
  post sensor.momobook_reading_today "{\"state\":\"$today_min\",\"attributes\":{\"friendly_name\":\"momoBOOK 今日閱讀\",\"unit_of_measurement\":\"min\",\"state_class\":\"total_increasing\",\"icon\":\"mdi:book-clock\",\"week_min\":$sum7,\"month_min\":$sum30,\"streak_days\":$streak,\"prev_week_min\":$prev7}}"
  [ -n "$rssi" ] && post sensor.momobook_wifi "{\"state\":\"$rssi\",\"attributes\":{\"friendly_name\":\"momoBOOK Wi-Fi 訊號\",\"unit_of_measurement\":\"dBm\",\"device_class\":\"signal_strength\",\"state_class\":\"measurement\"}}"
  card
  # 狀態卡警示一出現（或解除）就重畫待機圖，不管有沒有接電源
  case "$body" in *'!'*) al=1 ;; *) al=0 ;; esac
  if [ "$al" != "${lastal:-0}" ] && [ $scr = off ] && [ -f $D/dash ]; then
    input keyevent KEYCODE_WAKEUP; sleep 2; input keyevent KEYCODE_SLEEP
  fi
  lastal=$al
  # 立架模式鬧鐘叫醒、螢幕關著：開一下再關，讓 hwcomposer 畫出新的待機圖
  if [ "$tick" != "$lasttick" ]; then
    lasttick=$tick
    # 只在接著電源時重畫（避免沒插電時一直閃）；要不插電也重畫，建立 $D/dash_always
    if [ $scr = off ] && [ -f $D/dash ] && { [ "$st" != 未充電 ] || [ -f $D/dash_always ]; }; then
      input keyevent KEYCODE_WAKEUP; sleep 2; input keyevent KEYCODE_SLEEP
    fi
  fi
done
