#!/system/bin/sh
# MOMOTUNE-KEYS 2（這一行是 momotune 用來認出自己的版本，請保留）
# momoBOOK 音量鍵翻頁：在閱讀 App 裡音量下＝下一頁、音量上＝上一頁；其他地方照常調音量。
# 做法：/data/system/devices/keylayout/gpio-keys.kl 把兩個鍵改成系統不處理的 F11／F12，
# 這個腳本直接讀原始按鍵事件，再依前景 App 決定要翻頁還是調音量。
# 放在 /data/adb/service.d/。設定檔 /data/adb/momotune-keys.conf（每個 App 的翻頁方向，見檔內說明）。
# 長按音量鍵（約 0.8 秒後放開）＝把目前 App 的翻頁方向反過來，畫面會全刷一次當作回饋。
# 開機時由 Magisk 的 busybox ash 執行，從 App 開啟時由 mksh 執行，兩種 shell 都要能跑。
R=${MOMOTUNE_ROOT:-}   # 只有測試會設定
KL=$R/data/system/devices/keylayout/gpio-keys.kl
CONF=$R/data/adb/momotune-keys.conf
LOG=$R/data/adb/momotune-keys.log
RUN=$R/dev/.momotune-keys   # 在記憶體裡，重開機自動消失
CR=$(printf '\r')

# ---------------------------------------------------------------- 只跑一份

alive() { [ -n "$1" ] && grep -q momotune-keys "/proc/$1/cmdline" 2>/dev/null; }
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
  [ "${BASHPID:-$$}" = $$ ] || return   # 子 shell 結束時不要清掉主程序的鎖
  [ "$(cat "$RUN/pid" 2>/dev/null)" = $$ ] || return
  stop_getevent
  rm -rf "$RUN"
}

# ---------------------------------------------------------------- 設定檔

# 讀一個設定值到 V（不開子程序；後面的行優先）
cfg() {
  V=
  [ -f "$CONF" ] || return
  while IFS='=' read -r k x || [ -n "$k" ]; do
    [ "$k" = "$1" ] || continue
    x=${x%"$CR"}; x=${x%%#*}; V=${x%% *}
  done < "$CONF"
}
set_conf() {
  {
    [ -f "$CONF" ] && while IFS= read -r l || [ -n "$l" ]; do
      case "$l" in "$1="*) ;; *) printf '%s\n' "$l" ;; esac
    done < "$CONF"
    echo "$1=$2"
  } > "$CONF.tmp" && chmod 644 "$CONF.tmp" && mv "$CONF.tmp" "$CONF"
}

# ---------------------------------------------------------------- 翻頁方向

# HyRead、iLib：從 App 記錄的「最後閱讀封面」找到書的資料夾，讀 OPF 的 page-progression-direction。
# 找不到或看不懂一律當作 normal。結果放 RTL（1＝由右往左翻）。
detect_rtl() {
  RTL=0
  base=$R/data/data/$1
  hp=$base/shared_prefs/HIBERNATE_PIC.xml
  book=$(sed -n 's:.*<string name="LastReadCover">\(.*\)</string>.*:\1:p' "$hp" 2>/dev/null | head -n 1)
  case "$book" in */HYWEB/*) book=${book%%/HYWEB/*} ;; *) book= ;; esac
  # 每本書的排版設定檔如果比較新，代表後來又開了那一本
  ep=$(ls -t "$base"/shared_prefs/EPUB_SETTING_*.xml 2>/dev/null | head -n 1)
  if [ -n "$ep" ] && { [ ! -f "$hp" ] || [ "$ep" -nt "$hp" ]; }; then
    id=${ep##*/EPUB_SETTING_}; id=${id%.xml}
    case "$book" in
      */"${id}_EPUB") ;;
      *) book=
         for d in "$base"/files/*/*/*/"${id}_EPUB"; do [ -d "$d" ] && book=$d; done ;;
    esac
  fi
  [ -n "$book" ] || return
  if [ "$book" = "$cbook" ]; then RTL=$crtl; return; fi
  opf=$(tr '\r\n' '  ' < "$book/META-INF/container.xml" 2>/dev/null | sed -n 's/.*full-path="\([^"]*\)".*/\1/p')
  opf=$book/${opf:-OEBPS/content.opf}
  [ -f "$opf" ] || return
  grep -qi "page-progression-direction *= *[\"']rtl[\"']" "$opf" && RTL=1
  cbook=$book; crtl=$RTL
}

# 前景 App 的翻頁方向放 DIR：normal、reverse，空的＝不是閱讀 App
direction() {
  cfg "$1"; DIR=$V
  case "$1" in
    com.hyread.reader.v3|tw.edu.nlpi.reader) DIR=${DIR:-auto} ;;
    tw.ebookservice.voler|com.readmoo.mooreader.v2|com.moan.momoeinkreader) DIR=${DIR:-normal} ;;
  esac
  case "$DIR" in
    auto)
      case "$1" in com.hyread.reader.v3|tw.edu.nlpi.reader) detect_rtl "$1" ;; *) RTL=0 ;; esac
      if [ "$RTL" = 1 ]; then DIR=reverse; else DIR=normal; fi ;;
    reverse|normal|'') ;;
    *) DIR=normal ;;
  esac
}

# ---------------------------------------------------------------- 點一下畫面

ev() { sendevent "$ts" "$@" 2>/dev/null; }
axis() { echo "$axes" | sed -n "s/.*$1  *:.* max \([0-9]*\),.*/\1/p" | head -n 1; }
# 實驗（fast_tap=1 才用）：直接寫觸控事件，省掉 input 指令約 1 秒的啟動時間。
# 只在觸控晶片回報的座標範圍正好等於螢幕（1264×1680）、螢幕沒有旋轉時才做，其他情況回傳失敗改用 input tap。
fast_tap() {
  cfg fast_tap; [ "$V" = 1 ] || return 1
  if [ -z "$ts" ]; then
    ts=none
    for e in "$R"/sys/class/input/event*; do
      [ "$(cat "$e/device/name" 2>/dev/null)" = fts_ts ] && ts=$R/dev/input/${e##*/}
    done
    axes=$(getevent -lp "$ts" 2>/dev/null)
    slot=$(axis ABS_MT_SLOT); press=$(axis ABS_MT_PRESSURE); major=$(axis ABS_MT_TOUCH_MAJOR)
    { [ -n "$slot" ] && [ -n "$(axis ABS_MT_TRACKING_ID)" ] && [ "$(axis ABS_MT_POSITION_X)" = 1263 ] &&
      [ "$(axis ABS_MT_POSITION_Y)" = 1679 ]; } || ts=none
  fi
  [ "$ts" != none ] || return 1
  dumpsys input 2>/dev/null | grep -m1 SurfaceOrientation | grep -q ': 0' || return 1
  # 用最後一個觸點編號，避開手指正在用的（晶片從 0 開始編）
  ev 3 47 "$slot" || return 1
  ok=0
  ev 3 57 60000 && ev 3 53 "$1" && ev 3 54 "$2" || ok=1
  [ -n "$major" ] && ev 3 48 6
  [ -n "$press" ] && ev 3 58 $((press / 2 + 1))
  ev 1 330 1 && ev 0 0 0 || ok=1
  sleep 0.03
  # 不管前面成不成功都要放開，不然會變成一直按著
  [ -n "$press" ] && ev 3 58 0
  ev 3 47 "$slot"; ev 3 57 4294967295; ev 1 330 0; ev 0 0 0
  return $ok
}
tap() { fast_tap "$1" "$2" || input tap "$1" "$2" </dev/null; }

# 點右緣＝下一頁、左緣＝上一頁（避開中間會叫出選單的區域）；reverse 時左右對調
turn() {
  case "$1$2" in
    KEY_VOLUMEDOWNnormal|KEY_VOLUMEUPreverse) tap 1180 840 ;;
    *) tap 84 840 ;;
  esac
}

# ---------------------------------------------------------------- 按鍵

# getevent -t 的時間「[ 1234.567890]」換成毫秒放 MS（只留後 5 位秒數，避免 32 位元溢位）
to_ms() {
  s=${1##* }; f=${s#*.}; s=${s%%.*}
  while [ ${#s} -gt 5 ]; do s=${s#?}; done
  f=${f%"${f#???}"}
  while :; do case "$s" in 0?*) s=${s#0} ;; *) break ;; esac; done
  while :; do case "$f" in 0?*) f=${f#0} ;; *) break ;; esac; done
  MS=$((${s:-0} * 1000 + ${f:-0}))
}

log() {
  echo "$(date '+%m-%d %H:%M:%S') $*" >> "$LOG"
  tail -n 30 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
}

keys_loop() {
  pend=; cbook=; ts=
  while read -r line; do
    t=0.000
    case "$line" in '['*) t=${line#?}; t=${t%%]*}; line=${line#*]} ;; esac
    set -f; set -- $line; set +f   # 只在拆欄位時關掉萬用字元展開
    case "$1" in /dev/*) shift ;; esac
    [ "$1" = EV_KEY ] || continue
    case "$2" in KEY_VOLUMEDOWN|KEY_VOLUMEUP) ;; *) continue ;; esac
    key=$2
    case "$3" in
      DOWN)
        to_ms "$t"; t0=$MS; pend=
        fg=$(dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | sed -n 's/.* u0 \([^/ ]*\)\/.*/\1/p')
        case "$fg" in
          org.koreader.launcher*)
            # KOReader 自己會依書的方向翻頁，這裡不反轉
            if [ "$key" = KEY_VOLUMEDOWN ]; then input keyevent KEYCODE_PAGE_DOWN </dev/null
            else input keyevent KEYCODE_PAGE_UP </dev/null; fi
            log "$key $fg"; continue ;;
        esac
        direction "$fg"
        if [ -n "$DIR" ]; then pend=$key; continue; fi   # 閱讀 App：放開時才知道是短按還是長按
        if [ "$key" = KEY_VOLUMEDOWN ]; then input keyevent KEYCODE_VOLUME_DOWN </dev/null
        else input keyevent KEYCODE_VOLUME_UP </dev/null; fi
        log "$key ${fg:--}" ;;
      UP)
        [ "$pend" = "$key" ] || continue
        pend=
        to_ms "$t"; held=$((MS - t0)); [ $held -lt 0 ] && held=$((held + 100000000))
        cfg long_press_ms
        case "$V" in ''|*[!0-9]*) V=800 ;; esac
        if [ $held -ge "$V" ]; then
          if [ "$DIR" = reverse ]; then new=normal; else new=reverse; fi
          if set_conf "$fg" $new; then
            service call eink 5 s16 sys.eink.one_full_mode_timeline s16 $(($(date +%s) % 100000)) >/dev/null 2>&1
            log "長按 $fg 方向改成 $new"
          else log "長按 $fg 設定檔寫入失敗"; fi
        else
          turn "$key" "$DIR"
          log "$key $fg $DIR"
        fi ;;
    esac
  done
}

# ---------------------------------------------------------------- 主流程

find_dev() {
  dev=
  for e in "$R"/sys/class/input/event*; do
    [ "$(cat "$e/device/name" 2>/dev/null)" = gpio-keys ] && dev=$R/dev/input/${e##*/}
  done
  [ -n "$dev" ] && [ -e "$dev" ]
}

# 驅動重新綁定後，舊的 getevent 不會結束，而是一直空轉吃滿一顆 CPU（裝置消失時 poll 立刻返回）。
# 所以每 30 秒看一次裝置節點還是不是同一個，不是就結束它，主流程會重新找裝置。
watch_dev() {
  while sleep 30; do
    p=$(cat "$RUN/getevent" 2>/dev/null)
    [ -n "$p" ] && kill -0 "$p" 2>/dev/null || return
    [ "$(stat -c %i:%Z "$dev" 2>/dev/null)" = "$id" ] && [ -f "$KL" ] || { kill "$p" 2>/dev/null; return; }
  done
}

listen() {
  id=$(stat -c %i:%Z "$dev" 2>/dev/null)
  {
    getevent -qlt "$dev" </dev/null 2>/dev/null &
    echo $! > "$RUN/getevent"
    wait $!
  } | keys_loop &
  loop=$!
  sleep 1
  watch_dev </dev/null >/dev/null 2>&1 &
  watcher=$!
  wait $loop
  kill $watcher 2>/dev/null
  stop_getevent
}

lock || exit 0
trap cleanup EXIT
trap 'exit 143' TERM INT
if [ "$1" != now ]; then
  while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
  sleep 8
fi

delay=2
while [ -f "$KL" ]; do
  if find_dev; then
    begin=$(date +%s)
    listen
    [ $(($(date +%s) - begin)) -ge 60 ] && delay=2
  fi
  # 讀不到按鍵就等久一點再試（2、4、8… 最多 60 秒），不要一直重試吃 CPU
  sleep $delay
  delay=$((delay * 2)); [ $delay -gt 60 ] && delay=60
done
exit 0
