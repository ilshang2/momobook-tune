#!/system/bin/sh
# momoBOOK 背景回報（需 root，Magisk service.d 開機自動執行）
# SPDX-License-Identifier: Apache-2.0
#   1. 本機閱讀時間統計、待機儀表板、最後閱讀的書封（不需要 Home Assistant）
#   2. 有設定 HA 才做：送電量、螢幕、App、Wi-Fi、閱讀時間、借書到期；讀幾個實體給狀態卡
# 不會為了回報把裝置叫醒：休眠時整支腳本停住，醒來才繼續，所以「不能」當即時警報用。
# 設定放在 $D（只有 root 讀得到）：url、token、pin（HA）；選用 card、dash、dash_always、interval、readonly、webhook。
# 格式見 ha/README.md。測試：SOURCE_ONLY=1 載入後只定義函式，不執行主迴圈（tests/test_ha_report.sh）。
#
# 讀墨、Kobo、KOReader 的資料位置與取封面的作法參考 YCH81/kichhalauncher 的 standby/ha-report.sh
# （Apache-2.0，https://github.com/YCH81/kichhalauncher），這裡重寫。
#
# mksh 的整數是 32 位元：毫秒時間戳不能拿來算，只能當字串比較。
# 刪檔一律寫成 "${變數:?}/…"：變數萬一是空的就中止，不會刪到根目錄。

D=${MOMO_D:-/data/adb/momobook-ha}
APP=${MOMO_APP:-/data/data/tw.momotune/files}
DATA=${MOMO_DATA:-/data/data}
SD=${MOMO_SD:-/data/media/0}
B=${MOMO_BATT:-/sys/class/power_supply/battery}
WALL=${MOMO_WALL:-/data/mogu/dash.png}
UPTIME=${MOMO_UPTIME:-/proc/uptime}
BB=/data/adb/magisk/busybox
T=$D/tmp

BEAT=10        # 主迴圈每幾秒醒來看一次
SAMPLE=60      # 每累積幾秒清醒時間，記一次閱讀時間
LOCAL=300      # 螢幕亮著時，每幾秒更新本機的待機圖內容
FORCE=3600     # 內容都沒變時，最多隔多久還是更新一次（讓畫面上的時間不要太舊）
IDLE=300       # 沒有觸控、翻頁超過幾秒就不算閱讀
TAB=$(printf '\t'); CR=$(printf '\r')

isnum() { case "$1" in ''|*[!0-9]*) return 1 ;; esac; }
rd() { REPLY=""; [ -f "$1" ] && read -r REPLY < "$1"; REPLY=${REPLY%$CR}; }   # 讀檔案第一行到 REPLY，不開子程序
clock() { set -- $(date "+%s %H"); now=$1; hour=${2#0}; }
up() { read -r REPLY _ < $UPTIME; upnow=${REPLY%%.*}; }                         # 開機到現在的秒數（含休眠）
hapost() { CLASSPATH=$D/hapost.dex app_process /system/bin HaPost "$@"; }
lastread() { CLASSPATH=$D/lastread.dex app_process /system/bin LastRead "$@" </dev/null 2>/dev/null; }

# ── 休眠偵測與閱讀時間 ────────────────────────────────────

# sleep 在休眠時會跟著停住，所以「睡 10 秒」實際過了遠超過 10 秒＝中間休眠過。
# beat <允許秒數>：把這段清醒的時間加到 pend；超過允許值就當作休眠，那段不算，設 slept=1。
beat() {
  up; gap=$((upnow - upbeat)); upbeat=$upnow
  if [ $gap -lt 0 ] || [ $gap -gt $1 ]; then slept=1; resumed=$upnow; return 0; fi
  pend=$((pend + gap))
}

# dumpsys power 一次取齊：scr（on／off）、idle_ms（最後操作到現在）、wake_ms（最後醒來到現在）；取不到是空值
power() {
  scr=off; idle_ms=""; wake_ms=""
  set -- $(dumpsys power 2>/dev/null | sed -n \
    -e 's/^ *mWakefulness=\([A-Za-z]*\).*/W \1/p' \
    -e 's/^ *mLastUserActivityTime=.*(\([0-9]*\) ms ago).*/I \1/p' \
    -e 's/^ *mLastWakeTime=.*(\([0-9]*\) ms ago).*/K \1/p')
  while [ $# -ge 2 ]; do
    case "$1" in
      W) [ "$2" = Awake ] && scr=on ;;
      I) idle_ms=${idle_ms:-$2} ;;
      K) wake_ms=${wake_ms:-$2} ;;
    esac
    shift 2
  done
}
# 毫秒字串 → 秒（放 REPLY）；空值當 0，太大（超過 32 位元）當很久
secs() { case "$1" in "") REPLY=0 ;; ??????????*) REPLY=999999 ;; *) REPLY=$(($1 / 1000)) ;; esac; }

foreground() { pkg=$(dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity | sed 's/.* u0 \([^/]*\)\/.*/\1/'); }

READAPPS=" com.hyread.reader.v3 tw.ebookservice.voler tw.edu.nlpi.reader com.readmoo.mooreader.v2 com.moan.momoeinkreader org.koreader.launcher org.koreader.launcher.fdroid com.kobobooks.android "
reads() { case "$READAPPS" in *" $1 "*) [ -n "$1" ] ;; *) return 1 ;; esac; }

# credit <結束時間 epoch> <這段清醒幾秒> <最後操作到結束時間幾秒>
# 放著沒動不算：只算到最後一次操作後 IDLE 秒。跨午夜時拆成兩天。
credit() {
  c_e=$2
  [ $3 -gt $IDLE ] && c_e=$((c_e - ($3 - IDLE)))
  [ $c_e -gt 0 ] || return 0
  c_from=$(($1 - $2)); c_to=$((c_from + c_e))
  set -- $(date -d @$c_to "+%Y-%m-%d %H %M %S")
  c_mid=$((c_to - (${2#0} * 3600 + ${3#0} * 60 + ${4#0})))       # c_to 那天的 00:00
  if [ $c_from -lt $c_mid ]; then
    addread $(date -d @$((c_mid - 1)) +%Y-%m-%d) $((c_mid - c_from))
    c_e=$((c_to - c_mid))
  fi
  addread $1 $c_e
}
addread() {
  [ $2 -gt 0 ] || return 0
  rd $D/read/$1; isnum "$REPLY" || REPLY=0
  echo $((REPLY + $2)) > $D/read/$1
}

# 取樣一次：把 pend 記到閱讀時間。休眠過的話，pend 是睡著前那一小段，用睡著前的 App 判斷。
sample() {
  if [ $slept = 1 ]; then
    if [ "$lastscr" = on ] && reads "$lastpkg"; then credit $lastwall $pend $((lastidle + pend)); fi
    slept=0; pend=0; power; pkg=""; [ $scr = on ] && foreground
  else
    power; pkg=""; [ $scr = on ] && foreground
    secs "$idle_ms"
    if [ $scr = on ] && reads "$pkg"; then credit $now $pend $REPLY; fi
    pend=0
  fi
  # 剛離開閱讀 App：馬上更新待機圖內容，關螢幕時封面和分鐘數才是新的
  if reads "$lastpkg" && [ $scr = on ] && [ -n "$pkg" ] && [ "$pkg" != "$lastpkg" ]; then lastlocal=0; fi
  secs "$idle_ms"; lastidle=$REPLY; lastscr=$scr; [ -n "$pkg" ] && lastpkg=$pkg
  return 0
}

# 日期差用的儒略日（toybox／one-true-awk 沒有 mktime）
JD='function jd(s,  p, a, y, m) { split(s, p, "-"); a = int((14 - p[2]) / 12); y = p[1] + 4800 - a; m = p[2] + 12 * a - 3
  return p[3] + int((153 * m + 2) / 5) + 365 * y + int(y / 4) - int(y / 100) + int(y / 400) }'

# 閱讀統計一次算完：r7、r30（逗號分隔，最後一個是今天）、sum7、sum30、prev7、streak（每天滿 5 分鐘）、today_min
reading() {
  r7=0,0,0,0,0,0,0; r30=$r7,$r7,$r7,$r7,0,0; sum7=0; sum30=0; prev7=0; streak=0; today_min=0
  set -- $D/read/2???-??-??
  [ -f "$1" ] || return 0
  set -- $(awk -v t="$(date +%Y-%m-%d)" "$JD"'
    FNR == 1 { n = split(FILENAME, f, "/"); d[jd(f[n])] = $1 + 0 }
    END {
      j = jd(t)
      for (i = 29; i >= 0; i--) {
        v = int(d[j - i] / 60); r30 = r30 (i < 29 ? "," : "") v; s30 += v
        if (i < 7) { r7 = r7 (i < 6 ? "," : "") v; s7 += v } else if (i < 14) p7 += v
      }
      for (i = 0; i < 366; i++) { if (d[j - i] >= 300) k++; else if (i > 0) break }
      print r7, r30, s7, s30, p7 + 0, k + 0, int(d[j] / 60)
    }' "$@")
  [ $# -eq 7 ] || return 0
  r7=$1; r30=$2; sum7=$3; sum30=$4; prev7=$5; streak=$6; today_min=$7
}

# ── 電量 ──────────────────────────────────────────────

battery() {
  rd $B/capacity; cap=$REPLY; isnum "$cap" || cap=0
  rd $B/status
  case "$REPLY" in
    Charging) st=充電中 ;; Full) st=已充滿 ;; Discharging|"Not charging") st=未充電 ;; *) st=$REPLY ;;
  esac
}

# 拔掉電源後記下起點（時間 電量），經過 6 小時且掉 2% 以上就估每天耗電與剩餘天數；一充電就重來
drain() {
  est=""; days=null
  if [ "$st" != 未充電 ]; then rm -f "${D:?}/drain"; return; fi
  [ -f $D/drain ] || echo "$now $cap" > $D/drain
  read -r t0 c0 < $D/drain
  dt=$((now - t0)); dc=$((c0 - cap))
  if [ $dt -ge 21600 ] && [ $dc -ge 2 ]; then
    days=$((dt / 3600 * cap / (dc * 24)))
    est="，約可用 $days 天"
  fi
}

# ── 多久跟 HA 連線一次 ──────────────────────────────────

# 結果放 every（秒）。INTERVAL 環境變數（秒）最優先；再來是 $D/interval：「插電 電池 電池夜間」的分鐘數，
# 只寫一個數字就全部套用。夜間是 23:00–06:00。看不懂的值用預設 5 15 30。
interval() {
  if isnum "$INTERVAL" && [ "$INTERVAL" -ge 30 ]; then every=$INTERVAL; return; fi
  rd $D/interval; set -- $REPLY
  [ $# -eq 1 ] && set -- $1 $1 $1
  i_p=5; i_b=15; i_n=30
  minutes "$1" && i_p=$1; minutes "$2" && i_b=$2; minutes "$3" && i_n=$3
  if [ "$st" != 未充電 ]; then every=$((i_p * 60))
  elif [ $hour -ge 23 ] || [ $hour -lt 6 ]; then every=$((i_n * 60))
  else every=$((i_b * 60)); fi
}
minutes() { isnum "$1" && [ ${#1} -le 4 ] && [ "$1" -ge 1 ] && [ "$1" -le 1440 ]; }

# 連不上 HA：第 1 次 1 分鐘後再試（常常只是剛醒來、Wi-Fi 還沒接上），之後間隔加倍，最多 30 分鐘。結果放 hold（秒）
backoff() {
  if [ $fails -le 1 ]; then hold=60; return; fi
  hold=$every; i=2
  while [ $i -le $fails ] && [ $hold -lt 1800 ]; do hold=$((hold * 2)); i=$((i + 1)); done
  [ $hold -le 1800 ] || hold=1800
  [ $hold -ge $every ] || hold=$every
}

# ── Home Assistant ────────────────────────────────────

configured() { [ -s $D/url ] && [ -s $D/token ] && [ -s $D/pin ] && [ -f $D/hapost.dex ]; }

# 寫入一筆到批次檔；readonly 模式不寫入，webhook 模式併成一包
put() {
  [ -f $D/readonly ] && return
  if [ -s $D/webhook ]; then hook="$hook${hook:+,}\"$1\":$2"; else printf 'P\t%s\t%s\n' "$1" "$2" >> $T/req; fi
}
ask() { case " $asked " in *" $1 "*) ;; *) asked="$asked $1"; printf 'G\t%s\n' "$1" >> $T/req ;; esac; }

# 借書到期：momotune 寫的 due.json → days_due（還沒過期的最近一本剩幾天，沒有就 unknown）、overdue（過期幾本）、due_items（原樣的 JSON 陣列）
due() {
  days_due=unknown; due_items='[]'; overdue=0
  [ -s $APP/due.json ] || return 0
  j=$(tr -d '\r\n' < $APP/due.json)
  case "$j" in '['*']') due_items=$j ;; *) return 0 ;; esac
  set -- $(echo "$j" | grep -o '"due" *: *"[0-9]*-[0-9]*-[0-9]*"' | awk -F'"' -v t="$(date +%Y-%m-%d)" "$JD"'
    { n = jd($4) - jd(t); if (n < 0) o++; else if (b == "" || n < b) b = n }
    END { print (b == "" ? "unknown" : b), o + 0 }')
  days_due=${1:-unknown}; overdue=${2:-0}
}

requests() {
  : > $T/req; chmod 600 $T/req; asked=""; hook=""
  rd $B/temp; temp=${REPLY:-0}; temp=$((temp / 10))
  rd $B/voltage_now; mv=${REPLY:-0}; mv=$((mv / 1000))
  put sensor.momobook_battery "{\"state\":\"$cap\",\"attributes\":{\"friendly_name\":\"momoBOOK 電量\",\"unit_of_measurement\":\"%\",\"device_class\":\"battery\",\"state_class\":\"measurement\",\"charging\":\"$st\",\"temperature_c\":$temp,\"voltage_mv\":$mv,\"days_left\":$days}}"
  put binary_sensor.momobook_screen "{\"state\":\"$scr\",\"attributes\":{\"friendly_name\":\"momoBOOK 螢幕\",\"icon\":\"mdi:book-open-page-variant\"}}"
  put sensor.momobook_app "{\"state\":\"$(label "$pkg")\",\"attributes\":{\"friendly_name\":\"momoBOOK 目前 App\",\"package\":\"$pkg\",\"icon\":\"mdi:book-open-variant\"}}"
  put sensor.momobook_reading_today "{\"state\":\"$today_min\",\"attributes\":{\"friendly_name\":\"momoBOOK 今日閱讀\",\"unit_of_measurement\":\"min\",\"state_class\":\"total_increasing\",\"icon\":\"mdi:book-clock\",\"week_min\":$sum7,\"month_min\":$sum30,\"streak_days\":$streak,\"prev_week_min\":$prev7}}"
  rssi=$(awk '/wlan0/ {gsub("\\.","",$4); print $4}' /proc/net/wireless 2>/dev/null)
  [ -n "$rssi" ] && put sensor.momobook_wifi "{\"state\":\"$rssi\",\"attributes\":{\"friendly_name\":\"momoBOOK Wi-Fi 訊號\",\"unit_of_measurement\":\"dBm\",\"device_class\":\"signal_strength\",\"state_class\":\"measurement\"}}"
  due
  [ -f $APP/due.json ] && put sensor.momobook_due "{\"state\":\"$days_due\",\"attributes\":{\"friendly_name\":\"momoBOOK 借書到期\",\"unit_of_measurement\":\"d\",\"icon\":\"mdi:book-clock-outline\",\"overdue\":$overdue,\"items\":$due_items}}"
  [ -n "$hook" ] && printf 'W\t{%s}\n' "$hook" >> $T/req
  # 狀態卡要讀的實體，和 HA 留言
  msgent=input_text.momobook_message
  if [ -f $D/card ]; then
    while IFS='|' read -r lab ent _ || [ -n "$lab" ]; do
      lab=${lab%$CR}; ent=${ent%$CR}
      case "$lab" in '#'*|''|title=*) ;; message=*) msgent=${lab#message=} ;; *) [ -n "$ent" ] && ask "$ent" ;; esac
    done < $D/card
  fi
  ask "$msgent"
}

# 跑一次批次。成功（HA 有回應）回 0，結果在 $T/res；失敗原因在 $T/ha.err（不含權杖與位址）。
exchange() {
  requests
  hapost --batch $D --max 25 $T/req > $T/res 2> $T/ha.err </dev/null
  rc=$?
  rm -f "${T:?}/req"
  [ $rc -eq 0 ] || [ $rc -eq 1 ]
}

# 從 $T/res 找一個實體：code、hs（狀態）、unit
answer() {
  code=0; hs=""; unit=""
  while IFS=$TAB read -r a_e a_c a_s a_u; do
    if [ "$a_e" = "$1" ]; then code=$a_c; hs=${a_s#=}; unit=${a_u#=}; return 0; fi
  done < $T/res
}

numeric() { case "$1" in ''|*[!0-9.eE+-]*|[eE]*) return 1 ;; *[0-9]*) return 0 ;; *) return 1 ;; esac; }

# 警示條件成立？ >數字、<數字、=狀態。狀態不是數字時，大小比較不判斷。
alarming() {
  th=${2#?}
  case "$2" in
    '>'*) numeric "$1" && awk -v a="$1" -v b="$th" 'BEGIN{exit !(a+0>b+0)}' ;;
    '<'*) numeric "$1" && awk -v a="$1" -v b="$th" 'BEGIN{exit !(a+0<b+0)}' ;;
    '='*) [ "$1" = "$th" ] ;;
    *) return 1 ;;
  esac
}

# 用 $T/res 組狀態卡：title、body、message；alarm＝警示中的項目（|標籤|標籤|）。
# 項目開頭 ! 是警示、? 是離線；警示中的感測器離線時寫成 !?，不當成解除。
compose() {
  title=HA; body=""; row=""; n=0; items=0; was=$alarm; alarm="|"
  if [ -f $D/card ]; then
    while IFS='|' read -r lab ent fmt warn || [ -n "$lab" ]; do
      lab=${lab%$CR}; ent=${ent%$CR}; fmt=${fmt%$CR}; warn=${warn%$CR}
      case "$lab" in '#'*|''|message=*) continue ;; title=*) title=${lab#title=}; continue ;; esac
      [ -n "$ent" ] || continue
      items=$((items + 1)); answer "$ent"
      case "$hs" in unavailable|unknown) hs="" ;; esac
      if [ "$code" != 200 ] || [ -z "$hs" ]; then
        item="?$lab —"
        case "$was" in *"|$lab|"*) item="!$item"; alarm="$alarm$lab|" ;; esac
      else
        value
        item="$lab $val"
        if alarming "$hs" "$warn"; then item="!$item"; alarm="$alarm$lab|"; fi
      fi
      if [ $n -eq 0 ]; then row=$item; n=1; else row="$row　　$item"; n=0; body="$body${body:+|}$row"; row=""; fi
    done < $D/card
  fi
  [ -n "$row" ] && body="$body${body:+|}$row"
  [ $items -gt 0 ] || title=""
  [ "$alarm" = "|" ] && alarm=""
  answer "$msgent"
  case "$code:$hs" in 200:unavailable) ;; 200:unknown) message="" ;; 200:*) message=$hs ;; *) message="" ;; esac
}
# hs、unit、fmt → val。格式：數字＝小數位數，on=…;off=…＝換字，其他＝原樣
value() {
  case "$unit" in ""|%|°*) ;; *) unit=" $unit" ;; esac
  case "$fmt" in
    *=*) val=$hs; rest=$fmt
         while [ -n "$rest" ]; do
           kv=${rest%%;*}; case "$rest" in *';'*) rest=${rest#*;} ;; *) rest="" ;; esac
           [ "${kv%%=*}" = "$hs" ] && val=${kv#*=}
         done ;;
    [0-9]) if numeric "$hs"; then val="$(printf "%.${fmt}f" "$hs" 2>/dev/null)$unit"; else val="$hs$unit"; fi ;;
    *) val="$hs$unit" ;;
  esac
  val=${val//\|/／}
}

# ── 天氣、假日（借用 molauncher 桌面已經抓好的資料，不另外連網；來源檔沒變就用上次的結果）──

weather() {
  X=$DATA/local.momobook.dashboard/shared_prefs/weather.xml
  wx=""
  [ -f $X ] || return 0
  if [ ! -f $T/weather ] || [ $X -nt $T/weather ]; then ( weather_text ) > $T/weather; fi
  rd $T/weather; wx=$REPLY
}
weather_text() {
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
  printf '%s %.0f°C %s · %.0f–%.0f°\n' "$name" "$tmp" "$w" "$lo" "$hi"
}

# 下一個有名字的國定假日
# 樣式裡的 | 要寫成 \|：Android 11 的 mksh R57 會把沒跳脫的 | 當成「或」
holiday() {
  X=$DATA/local.momobook.dashboard/shared_prefs/roc_calendar.xml
  hol=""
  [ -f $X ] || return 0
  today=$(date +%Y-%m-%d); rd $T/holiday
  if [ "${REPLY%%\|*}" != "$today" ] || [ $X -nt $T/holiday ]; then echo "$today|$(holiday_text)" > $T/holiday; rd $T/holiday; fi
  hol=${REPLY#*\|}
}
holiday_text() {
  sed 's/&quot;/"/g' $X | grep -o '{"d":"[0-9-]*","h":true,"s":"[^"][^"]*"' | sed 's/{"d":"\([0-9-]*\)","h":true,"s":"\([^"]*\)"/\1 \2/' |
    awk -v t=$today '$1 >= t {print; exit}' | while read -r d n; do
      days_h=$(( ($(date -d "$d" +%s) - $(date -d "$today" +%s)) / 86400 ))
      if [ $days_h -eq 0 ]; then echo "今天是$n"; else echo "距$n還有 $days_h 天"; fi
    done
}

# ── 書封：各來源最後閱讀的書 → $APP/cover_<來源>.jpg（檔案時間＝最後閱讀時間）、.txt（書名）──

mtime() { REPLY=$(stat -c %Y "$1" 2>/dev/null); isnum "$REPLY" || REPLY=0; }

# changed <標記名> <來源檔…>：任何一個來源比上次處理時新才回 0（只用內建的 -nt，不開子程序）
changed() {
  c_m=$T/$1.stamp; shift
  [ -f $c_m ] || return 0
  for c_f; do [ -f "$c_f" ] && [ "$c_f" -nt $c_m ] && return 0; done
  return 1
}

# cover_set <來源> <封面檔> <閱讀時間 epoch> <書名>；封面檔是空的就把舊封面拿掉（最後那本沒有封面）
cover_set() {
  c_o=$APP/cover_$1.jpg
  if [ ! -s "$2" ]; then rm -f "${APP:?}/cover_$1.jpg" "${APP:?}/cover_$1.txt"; return 0; fi
  if ! cmp -s "$2" $c_o; then
    cp "$2" $APP/cover_$1.tmp && mv $APP/cover_$1.tmp $c_o; chown $own $c_o; chmod 600 $c_o
  fi
  mtime $c_o
  if isnum "$3" && [ "$3" -gt 0 ] && [ "$REPLY" != "$3" ]; then touch -t $(date -d @$3 +%Y%m%d%H%M.%S) $c_o; fi
  rd $APP/cover_$1.txt
  if [ "$REPLY" != "$4" ]; then printf '%s\n' "$4" > $APP/cover_$1.txt; chown $own $APP/cover_$1.txt; chmod 600 $APP/cover_$1.txt; fi
  return 0
}

# dbcopy <來源資料庫> <資料夾> <檔名>：連 -wal 一起複製；舊的 -wal／-shm 先清掉，免得跟新的主檔對不上
dbcopy() {
  rm -f "${2:?}/$3-wal" "${2:?}/$3-shm" "${2:?}/$3-journal"
  cp "$1" $2/$3.tmp && mv $2/$3.tmp $2/$3 || return 1
  [ -f "$1-wal" ] && cp "$1-wal" $2/$3-wal
  return 0
}
dbdrop() { rm -f "${T:?}/$1.db" "${T:?}/$1.db-wal" "${T:?}/$1.db-shm" "${T:?}/$1.db-journal"; }

# 封面網址或路徑 → 檔案 $T/<來源>.img（同一個網址只下載一次）
grab() {
  rd $T/$1.src
  [ "$REPLY" = "$2" ] && [ -s $T/$1.img ] && return 0
  rm -f "${T:?}/$1.img" "${T:?}/$1.part"
  case "$2" in
    /*) cp "$2" $T/$1.part 2>/dev/null ;;
    https://*) lastread fetch "$2" $T/$1.part || $BB wget -q -T 20 -O $T/$1.part "$2" 2>/dev/null ;;
  esac
  [ -s $T/$1.part ] || { rm -f "${T:?}/$1.part"; return 1; }
  mv $T/$1.part $T/$1.img; echo "$2" > $T/$1.src
}

# <來源> <LastRead 模式與參數…>：查出最後一本並放好封面。下載失敗就拿掉標記，下一輪再試。
dbcover() {
  c_s=$1; shift
  lastread "$@" > $T/$c_s.out
  IFS=$TAB read -r c_t c_n c_c < $T/$c_s.out || return 0
  isnum "$c_t" || return 0
  # 書名可能是空的；tab 是空白類分隔字元，連續的會被併掉，所以只剩一欄時看它像不像封面
  if [ -z "$c_c" ]; then case "$c_n" in https://*|/*) c_c=$c_n; c_n="" ;; esac; fi
  if [ -z "$c_c" ]; then cover_set $c_s "" 0 ""; return 0; fi
  if grab $c_s "$c_c"; then cover_set $c_s $T/$c_s.img $c_t "$c_n"; else rm -f "${T:?}/$c_s.stamp"; fi
}

unxml() { sed 's/&lt;/</g; s/&gt;/>/g; s/&quot;/"/g; s/&#39;/'"'"'/g; s/&apos;/'"'"'/g; s/&amp;/\&/g'; }

cover_hyread() {
  pf=$DATA/com.hyread.reader.v3/shared_prefs/HIBERNATE_PIC.xml
  [ -f $pf ] && changed hyread $pf || return 0
  touch $T/hyread.stamp
  f=$(sed -n 's:.*<string name="LastReadCover">\(.*\)</string>.*:\1:p' $pf 2>/dev/null | unxml)
  [ -s "$f" ] || return 0
  # 書名在同一本書的 content.opf（路徑：…/<書號>_EPUB/HYWEB/Cover/sleepCover.jpg）
  ti=$(sed -n 's|.*<dc:title[^>]*>\([^<]*\)</dc:title>.*|\1|p' "${f%/HYWEB/*}/OEBPS/content.opf" 2>/dev/null | head -1 | unxml)
  mtime $pf
  cover_set hyread "$f" $REPLY "$ti"
  ln -f $APP/cover_hyread.jpg $APP/cover.jpg 2>/dev/null   # 0.5.x 的 App 只認這個檔名
}

# momoBOOK Reader：兩個資料庫的複本給 App 查（m_database 的 m_books：deliverId、title、cover、openTime、readPercent；
# mybook-room.db 的 Book：title、coverPath、cover、lastReadTime、readPercent）。有 lastread.dex 就順便把封面放好。
cover_momo() {
  m=$DATA/com.moan.momoeinkreader/databases
  [ -f $m/m_database ] || [ -f $m/mybook-room.db ] || return 0
  if changed momo $m/m_database $m/m_database-wal $m/mybook-room.db $m/mybook-room.db-wal; then
    touch $T/momo.stamp
    for p in m_database:momo2.db mybook-room.db:momo.db; do
      s=$m/${p%:*}; o=${p#*:}
      [ -f $s ] || continue
      dbcopy $s $T $o; dbcopy $s $APP $o
      chown $own $APP/$o; chmod 600 $APP/$o
      if [ -f $APP/$o-wal ]; then chown $own $APP/$o-wal; chmod 600 $APP/$o-wal; fi
    done
    [ -f $D/lastread.dex ] && dbcover momo momo $T/momo2.db $T/momo.db
    dbdrop momo; dbdrop momo2
  fi
  # 沒有 lastread.dex 時，照舊由 App 查出封面位置再交給這裡複製。這個檔是 App 寫的，
  # 本機路徑只接受 momoBOOK Reader 自己的資料夾與共用空間，免得被拿來讀別的檔。
  if [ ! -f $D/lastread.dex ] && [ -s $APP/momo_cover_path ]; then
    rd $APP/momo_cover_path; p=$REPLY
    case "$p" in
      *..*) ;;
      https://*|$DATA/com.moan.momoeinkreader/*|/data/user/0/com.moan.momoeinkreader/*|/storage/emulated/0/*)
        grab momo "$p" && cover_set momo $T/momo.img 0 "" ;;
    esac
  fi
  return 0
}

cover_readmoo() {   # 未在本機驗證
  s=$DATA/com.readmoo.mooreader.v2/databases/mooReaderDBv1.db
  [ -f $s ] && [ -f $D/lastread.dex ] && changed readmoo $s $s-wal || return 0
  touch $T/readmoo.stamp
  dbcopy $s $T readmoo.db && dbcover readmoo readmoo $T/readmoo.db
  dbdrop readmoo
}

cover_kobo() {      # 未在本機驗證
  k=$DATA/com.kobobooks.android/databases
  [ -d $k ] && [ -f $D/lastread.dex ] || return 0
  # Kobo 11 以後的閱讀狀態在檔名結尾 _database 的 Room 資料庫；有好幾個時取最大的
  k2=$(ls -S $k 2>/dev/null | grep '_database$' | head -1)
  changed kobo $k/Kobo $k/Kobo-wal $k/${k2:-none} $k/${k2:-none}-wal || return 0
  touch $T/kobo.stamp
  [ -f $k/Kobo ] && dbcopy $k/Kobo $T kobo.db
  [ -n "$k2" ] && dbcopy "$k/$k2" $T kobo2.db
  dbcover kobo kobo $T/kobo.db $T/kobo2.db
  dbdrop kobo; dbdrop kobo2
}

# KOReader：history.lua 第一筆＝最後開的書；時間取開啟時間與該書 .sdr 進度檔較新者
cover_koreader() {
  k=$SD/koreader/history.lua
  [ -f $k ] || return 0
  f=$(sed -n 's/^ *\["file"\] = "\(.*\)",* *$/\1/p' $k | head -1 | sed 's/\\\(["\\]\)/\1/g')
  case "$f" in /storage/emulated/0/*) f=$SD/${f#/storage/emulated/0/} ;; /sdcard/*) f=$SD/${f#/sdcard/} ;; esac
  [ -s "$f" ] || return 0
  sdr="${f%.*}.sdr/metadata.${f##*.}.lua"
  changed koreader $k "$sdr" || return 0
  touch $T/koreader.stamp
  mtime $k; kt=$REPLY; mtime "$sdr"; [ $REPLY -gt $kt ] && kt=$REPLY
  rd $T/koreader.src
  if [ "$REPLY" != "$f" ]; then
    rm -f "${T:?}/koreader.img" "${T:?}/koreader.part"
    case "$f" in
      *.[Ee][Pp][Uu][Bb]) epub_cover "$f" $T/koreader.part ;;
      *.[Pp][Dd][Ff]) lastread pdf "$f" $T/koreader.part ;;
    esac
    [ -s $T/koreader.part ] && mv $T/koreader.part $T/koreader.img
    echo "$f" > $T/koreader.src
  fi
  ti=$(sed -n 's/^ *\["title"\] = "\(.*\)",* *$/\1/p' "$sdr" 2>/dev/null | head -1 | sed 's/\\\(["\\]\)/\1/g')
  if [ -z "$ti" ]; then ti=${f##*/}; ti=${ti%.*}; fi
  cover_set koreader $T/koreader.img $kt "$ti"
}

unzip1() { $BB unzip -p "$1" "$2" 2>/dev/null; }
tags() { tr '\r\n>' '  \n'; }    # 一個標籤一行
attr() { sed -n "s/.*[[:space:]]$1=[\"']\([^\"']*\)[\"'].*/\1/p"; }

# EPUB 封面：container.xml → OPF；<meta name="cover"> 指到的 item → properties="cover-image" → 檔名有 cover 的圖
epub_cover() {
  opf=$(unzip1 "$1" META-INF/container.xml | tags | grep '<[a-z:]*rootfile ' | attr full-path | head -1)
  [ -n "$opf" ] || return 0
  x=$(unzip1 "$1" "$opf" | tags); it=$(echo "$x" | grep '<[a-z:]*item '); g=""
  id=$(echo "$x" | grep '<[a-z:]*meta ' | grep "name=[\"']cover[\"']" | attr content | head -1)
  [ -n "$id" ] && g=$(echo "$it" | grep -F -e " id=\"$id\"" -e " id='$id'" | attr href | head -1)
  [ -n "$g" ] || g=$(echo "$it" | grep "properties=[\"'][^\"']*cover-image" | attr href | head -1)
  [ -n "$g" ] || g=$(echo "$it" | attr href | grep -iE 'cover[^/]*\.(jpe?g|png)$' | head -1)
  [ -n "$g" ] || return 0
  g=$(echo "$g" | sed 's/%20/ /g' | unxml)
  case "$opf" in */*) g=${opf%/*}/$g ;; esac
  case "$g" in */../*) g=$(echo "$g" | sed 's:[^/]*/\.\./::') ;; esac
  case "$g" in *.[Jj][Pp][Gg]|*.[Jj][Pp][Ee][Gg]|*.[Pp][Nn][Gg]|*.[Ww][Ee][Bb][Pp]) unzip1 "$1" "$g" > "$2" ;; esac
}

covers() {
  [ -d $APP ] || return 0
  own=$(stat -c %u:%g $APP)
  cover_hyread; cover_momo; cover_koreader; cover_readmoo; cover_kobo
  return 0
}

# ── 待機圖 ────────────────────────────────────────────

# App 每次都寫新檔再改名，所以 inode 一定會變（同一秒內重畫也看得出來）
sig() { REPLY=$(stat -c '%i %Y %s' $APP/standby.png 2>/dev/null); }

# standby <送出前的 sig>：等 App 畫完（最多約 8 秒），內容真的不同才換掉待機圖；換了回 0
standby() {
  i=0
  while [ $i -lt 16 ]; do sig; [ "$REPLY" != "$1" ] && break; sleep 0.5; i=$((i + 1)); done
  [ -s $APP/standby.png ] || return 1
  [ "$(getprop persist.sys.mogu.wallpaper)" = $WALL ] || setprop persist.sys.mogu.wallpaper $WALL
  cmp -s $APP/standby.png $WALL && return 1
  cp $APP/standby.png $WALL.tmp && chown system:system $WALL.tmp && chmod 644 $WALL.tmp && mv $WALL.tmp $WALL
}

# 開一下再關，讓 hwcomposer 畫出新的待機圖。只有螢幕現在是關的才做；
# 開著的 2 秒內如果使用者碰了螢幕或按了鍵，就不關，免得把使用者剛打開的畫面關掉。
redraw() {
  power; [ $scr = off ] || return 0
  input keyevent KEYCODE_WAKEUP; sleep 2
  power; [ $scr = on ] || return 0
  touched && return 0
  input keyevent KEYCODE_SLEEP
}
# 我們自己叫醒時，「最後醒來」和「最後操作」幾乎同時；最後操作比醒來晚 1 秒以上＝使用者動過。
# （系統在醒來後 1 秒內自己補的活動不算；使用者剛好在那 1 秒內操作會漏判。）
touched() {
  case "$wake_ms" in ''|??????????*) return 1 ;; esac
  case "$idle_ms" in ''|??????????*) return 1 ;; esac
  [ $((wake_ms - idle_ms)) -gt 1000 ]
}

# 把資料送給 momotune（桌面小工具＋待機圖）。內容跟上次一樣就不送，也就不會重畫；最多隔 FORCE 秒送一次。
publish() {
  dash=0; [ -f $D/dash ] && dash=1; fresh=0
  key="$ha|$stale|$title|$body|$message|$wx|$cap $st$est|$hol|$r30|$streak|$(date +%F)|$dash|$(cat $APP/cover_*.txt 2>/dev/null)|$(stat -c %Y $APP/cover_*.jpg $APP/due.json 2>/dev/null)"
  if [ "$key" = "$lastkey" ] && [ $((now - lastpub)) -lt $FORCE ]; then return 0; fi
  set -- --es weather "$wx" --es battery "電量 $cap% $st$est" --es holiday "$hol" --es r7 "$r7" --es r30 "$r30" --ei streak $streak --ei cap $cap
  if [ $ha = 0 ]; then
    set -- "$@" --ez stale false --es title "" --es body "" --es message ""
  elif [ $stale = 1 ]; then
    set -- "$@" --ez stale true               # 不帶 title／body，App 保留上一次的資料與警示
  elif [ -n "$hatime" ]; then
    set -- "$@" --ez stale false --es title "$title" --es body "$body" --es message "$message" --es time "$hatime"
  fi
  if [ $dash = 1 ]; then
    rd $D/dash; dm=$REPLY; isnum "$dm" || dm=0; next=""
    if [ $dm -gt 0 ] && { [ "$st" != 未充電 ] || [ -f $D/dash_always ]; }; then next=$(date -d @$((now + dm * 60)) +%H:%M); fi
    set -- "$@" --ez standby true --es next "$next"
  fi
  sig; old=$REPLY
  am broadcast -n tw.momotune/.HaCardWidget -a tw.momotune.HA_CARD "$@" >/dev/null 2>&1 || return 0
  lastkey=$key; lastpub=$now
  [ $dash = 1 ] && standby "$old" && fresh=1
  return 0
}

# 「沒接電源也重畫」旗標同步給 App（App 讀不到 /data/adb）
flag() {
  [ -d $APP ] || return 0
  if [ -f $D/dash_always ]; then
    [ -f $APP/dash_always ] || { : > $APP/dash_always; chown $(stat -c %u:%g $APP) $APP/dash_always; }
  elif [ -f $APP/dash_always ]; then rm -f "${APP:?}/dash_always"; fi
}

label() {
  case "$1" in
    com.hyread.reader.v3) echo HyRead ;;
    tw.ebookservice.voler) echo 台灣雲端書庫 ;;
    tw.edu.nlpi.reader) echo iLib ;;
    com.readmoo.mooreader.v2) echo 讀墨 ;;
    com.kobobooks.android) echo Kobo ;;
    com.moan.momoeinkreader) echo momoBOOK ;;
    org.cromite.cromite) echo 瀏覽器 ;;
    org.koreader.launcher*) echo KOReader ;;
    local.momobook.dashboard|*launcher*) echo 桌面 ;;
    tw.momotune) echo momotune ;;
    "") echo 無 ;;
    *) echo "$1" ;;
  esac
}

# ── 主迴圈 ────────────────────────────────────────────

# 一輪更新。$1=1：連 HA；0：只更新本機（閱讀時間、封面、待機圖）
round() {
  drain; reading; flag
  ha=0; configured && ha=1
  if [ $ha = 0 ]; then
    stale=0; fails=0; title=""; body=""; message=""; alarm=""; nextha=$((now + every))
  elif [ $1 = 1 ]; then
    [ -n "$pkg" ] || foreground
    if exchange; then
      fails=0; stale=0; hatime=$(date +%H:%M); compose; nextha=$((now + every))
    else
      fails=$((fails + 1)); stale=1; backoff; nextha=$((now + hold))   # alarm 不動：斷線不是解除
    fi
  fi
  [ -f $D/dash ] && covers
  weather; holiday; publish
  lastlocal=$now
}

# 醒來一次要不要做事
step() {
  clock; rd $TICK; tick=$REPLY
  battery; interval
  # 換成比較短的間隔（例如剛插上電源）時馬上生效，但不縮短斷線後的等待
  [ $fails -eq 0 ] && [ $nextha -gt $((now + every)) ] && nextha=$((now + every))
  stand=0; [ "$tick" != "$lasttick" ] && stand=1
  if [ $slept = 1 ] || [ $pend -ge $SAMPLE ] || [ $stand = 1 ]; then sample; fi
  lastwall=$now
  # 剛醒來先等 20 秒讓 Wi-Fi 接上；立架模式只醒 45 秒，不等
  settle=0; [ $((upnow - resumed)) -lt 20 ] && settle=1
  if [ $stand = 1 ] || { [ $now -ge $nextha ] && [ $settle = 0 ]; }; then
    [ $pend -gt 0 ] && sample
    round 1
  elif [ "$lastscr" = on ] && [ $((now - lastlocal)) -ge $LOCAL ]; then
    round 0
  else
    return 0
  fi
  # 警示項目有變化就重畫（不管有沒有接電源）；立架模式只在接著電源、或設了 dash_always 時重畫
  want=0
  [ "$alarm" != "$lastalarm" ] && want=1
  if [ $stand = 1 ]; then
    lasttick=$tick
    if [ $fresh = 1 ] && { [ "$st" != 未充電 ] || [ -f $D/dash_always ]; }; then want=1; fi
  fi
  lastalarm=$alarm
  if [ $want = 1 ] && [ -f $D/dash ]; then redraw; fi
  return 0
}

init() {
  mkdir -p $D/read $T; chmod 700 $T
  clock; up; upbeat=$upnow; resumed=$((upnow - 60)); slept=0; pend=0
  lastpkg=""; lastscr=off; lastidle=0; lastwall=$now; pkg=""; scr=off
  alarm=""; lastalarm=""; title=""; body=""; message=""; hatime=""
  fails=0; stale=0; ha=0; fresh=0; nextha=0; lastlocal=0; lastkey=""; lastpub=0
  TICK=$APP/alarm_tick; rd $TICK; lasttick=$REPLY
}

# 只跑一份。鎖是資料夾（mkdir 不會兩邊都成功）；裡面的 pid 已經不是本腳本（重開機、被殺掉）就接手。
lock() {
  for i in 1 2; do
    if mkdir $D/lock 2>/dev/null; then echo $$ > $D/lock/pid; return 0; fi
    [ -f $D/lock/pid ] || sleep 1
    rd $D/lock/pid
    if isnum "$REPLY" && [ "$REPLY" != $$ ] && running $REPLY; then return 1; fi
    rm -f "${D:?}/lock/pid"; rmdir "${D:?}/lock"
  done
  return 1
}
running() { tr '\0' ' ' < /proc/$1/cmdline 2>/dev/null | grep -q ha-report; }

[ -n "$SOURCE_ONLY" ] && return 0

while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
sleep ${STARTDELAY:-30}
[ -d $D ] || exit 1
lock || exit 0
init
# 立架模式：$D/dash 的內容是幾分鐘叫醒一次（0 = 只在使用中更新），交給 momotune 的 AlarmManager
if [ -f $D/dash ]; then rd $D/dash; am broadcast -n tw.momotune/.DashAlarm -a tw.momotune.DASH_ALARM --ei minutes "${REPLY:-0}" >/dev/null 2>&1; fi
while true; do
  step
  beat 120        # 做事花的時間（連線最多 25 秒、下載封面、等 App 畫圖）；超過就是中間休眠了
  sleep $BEAT
  beat $((BEAT + 15))
done
