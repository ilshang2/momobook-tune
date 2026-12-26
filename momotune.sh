#!/system/bin/sh
# momotune — momoBOOK 電子紙調校
# 在電腦上：adb push momotune.sh /data/local/tmp/ && adb shell sh /data/local/tmp/momotune.sh help
# root：大部分指令用 adb shell 的一般身分就能執行；只有 contrast、fast（以及 reset／import 裡的這兩項）
#       需要 su -c。health 不用 root 也能跑，看不到的項目會標「未知（需要 root）」。
# 語法限制：Android 的 mksh＋toybox（沒有 sqlite3、bash 陣列、GNU 專屬選項）。
# SPDX-License-Identifier: Apache-2.0

VERSION=0.6.0
TESTED_FW=MOMO_EPD108_A06_T111_V05          # 實機測過的韌體
U=content://com.android.systemui.eink/einksettings

# 備份與紀錄的位置：平常放 SD_DIR（重設 /data/local/tmp 也不會不見），不能寫才退回 OLD_DIR。
# MOMOTUNE_* 環境變數只給 tests/ 用假目錄測試。
SD_DIR=${MOMOTUNE_SD:-/sdcard/momotune}
OLD_DIR=${MOMOTUNE_OLD:-/data/local/tmp}
FS=${MOMOTUNE_FS:-}
BACKUP_NAME=momotune-backup.txt             # 第一次修改前的整體狀態
STATE_NAME=momotune-apps.txt                # 每個動過的 App 第一次修改前的原始值
WORK=                                       # 這次執行採用的目錄，由 prepare 決定
BACKUP=
STATE=

# 設定表還有 app_contrast、app_bleach_*，但反編譯確認切換 App 時系統不會套用（沒有作用），所以不提供也不寫。
BASE_COLS="app_dpi is_dpi_setting refresh_mode refresh_frequency is_refresh_setting"
BASE_N=5

P_SAT=persist.sys.mogu.color_saturation
P_LUM=persist.sys.mogu.color_luminance
P_DEP=persist.sys.mogu.color_depth
P_CON=persist.vendor.rkcfa.contgain
FAST=$FS/data/adb/service.d/momotune-fast.sh
CPU_MIN=$FS/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq
GPU_MIN=$FS/sys/class/devfreq/fde60000.gpu/min_freq
NL='
'

# ---------------------------------------------------------------- 小工具

die() { echo "錯誤：$*" >&2; exit 1; }
warn() { echo "注意：$*" >&2; }

# 非負整數。太長（mksh 只有 32 位元運算，會溢位）或開頭多餘的 0 都不收
isnum() { case "$1" in ''|*[!0-9]*|0?*|????????*) return 1;; *) return 0;; esac; }
isint() { isnum "${1#-}"; }
inrange() { isnum "$1" && [ "$1" -ge "$2" ] && [ "$1" -le "$3" ]; }
ispkg() { case "$1" in ''|*[!A-Za-z0-9._]*|[!A-Za-z]*) return 1;; *) return 0;; esac; }
MYUID=$(id -u)
isroot() { [ "$MYUID" = 0 ]; }

# content 會讀標準輸入，在 while read 迴圈裡會把剩下的行吃掉，所以一律接 /dev/null
ct() { content "$@" </dev/null; }

# 從「Row: 0 a=1, b=2」取出欄位放進 FV，不管欄位順序。取不到就回傳 1
fld() {
  FV=
  _s=", ${2#Row: * }"
  case "$_s" in *", $1="*) ;; *) return 1 ;; esac
  _s=${_s#*", $1="}
  FV=${_s%%, *}
}

# 依欄位清單取出整數，用空白接起來；少一欄或不是整數就回傳 1
row_vals() {
  _row=$1; shift; _o=
  for _c in "$@"; do
    fld "$_c" "$_row" && isint "$FV" || return 1
    _o="$_o${_o:+ }$FV"
  done
  echo "$_o"
}

join_cols() { _j=; for _c in "$@"; do _j="$_j${_j:+:}$_c"; done; echo "$_j"; }
pkg_where() { echo "package_name='$1'"; }

get_row() { # 套件 欄位…
  _p=$1; shift
  _q=$(ct query --uri $U --projection "package_name:$(join_cols "$@")" --where "$(pkg_where "$_p")" 2>/dev/null)
  case "$_q" in "Row: "*) echo "${_q%%"$NL"*}" ;; esac
}

read_base() { row_vals "$(get_row "$1" $BASE_COLS)" $BASE_COLS; }

table_rows() { ct query --uri $U --projection package_name 2>/dev/null | grep -c '^Row: '; }

row_exists() { fld package_name "$(get_row "$1" app_dpi)" && [ "$FV" = "$1" ]; }

need_row() {
  ispkg "$1" || die "套件名稱不正確：$1"
  row_exists "$1" || die "設定表裡還沒有 $1（先把這個 App 打開一次，系統會自動建立）"
}

gget() { settings get global "$1" </dev/null 2>/dev/null; }

# 寫入 Settings.Global 並讀回確認；值是空的或 null 代表刪除
gput() {
  case "$2" in
    ''|null) settings delete global "$1" </dev/null >/dev/null 2>&1; _w=null ;;
    *) settings put global "$1" "$2" </dev/null >/dev/null 2>&1; _w=$2 ;;
  esac
  _g=$(gget "$1"); [ "${_g:-null}" = "$_w" ]
}

# 沒測過的韌體只提醒，不阻擋
FW_DONE=
fw_check() {
  [ -z "$FW_DONE" ] || return 0
  FW_DONE=1
  _fw=$(getprop ro.fota.version)
  [ "$_fw" = $TESTED_FW ] || warn "未驗證：這個韌體（${_fw:-讀不到版本}）沒有測過，momotune 只在 $TESTED_FW 實測。設定仍會寫入，結果請自行確認。"
}

# ---------------------------------------------------------------- 備份與紀錄

writable_dir() {
  mkdir -p "$1" 2>/dev/null
  [ -d "$1" ] && { : > "$1/.momotune-w"; } 2>/dev/null && rm -f "$1/.momotune-w"
}

# 複製到暫存檔、比對內容一致才改名
safe_copy() {
  rm -f "$2.tmp"
  cat "$1" > "$2.tmp" 2>/dev/null && cmp -s "$1" "$2.tmp" && mv -f "$2.tmp" "$2" && return 0
  rm -f "$2.tmp"; return 1
}

# 只讀：找出目前該看哪個檔案（SD_DIR 優先），不建立、不搬移
find_file() {
  if [ -f "$SD_DIR/$1" ]; then echo "$SD_DIR/$1"
  elif [ -f "$OLD_DIR/$1" ]; then echo "$OLD_DIR/$1"
  else return 1; fi
}

# 把舊位置的檔案接到 SD_DIR。兩邊都有時，SD_DIR 已有的紀錄是較早的原值，保留；只補上沒有的 App。
# 接手完成後舊檔改名 *.migrated（不刪），避免 reset 之後又被讀進來。
migrate() {
  _o=$OLD_DIR/$BACKUP_NAME; _n=$SD_DIR/$BACKUP_NAME
  if [ -f "$_o" ]; then
    if [ -f "$_n" ] || safe_copy "$_o" "$_n"; then
      mv -f "$_o" "$_o.migrated" 2>/dev/null
    else return 1; fi
  fi
  _o=$OLD_DIR/$STATE_NAME; _n=$SD_DIR/$STATE_NAME
  if [ -f "$_o" ]; then
    if [ -f "$_n" ]; then
      _add=
      while read -r _p _r; do
        [ -n "$_r" ] || continue
        state_line "$_p" "$_n" >/dev/null || _add="$_add$_p $_r$NL"
      done < "$_o"
      if [ -n "$_add" ]; then write_file "$_n" "$(cat "$_n")$NL$_add" || return 1; fi
    else safe_copy "$_o" "$_n" || return 1; fi
    mv -f "$_o" "$_o.migrated" 2>/dev/null || warn "舊紀錄 $_o 已沿用，但無法改名，請自行刪除"
  fi
  return 0
}

# 要寫入的指令先呼叫：決定目錄並沿用舊檔
prepare() {
  [ -z "$WORK" ] || return 0
  if writable_dir "$SD_DIR" && migrate; then WORK=$SD_DIR
  elif writable_dir "$OLD_DIR"; then
    WORK=$OLD_DIR
    # SD_DIR 讀得到但不能寫：把原值帶過來，別把已改過的值誤當成原值
    for _f in $BACKUP_NAME $STATE_NAME; do
      [ -f "$SD_DIR/$_f" ] && [ ! -f "$OLD_DIR/$_f" ] && { safe_copy "$SD_DIR/$_f" "$OLD_DIR/$_f" || die "讀得到 $SD_DIR/$_f 卻無法複製，為安全起見不修改"; }
    done
    warn "$SD_DIR 不能寫，紀錄改放 $OLD_DIR"
  else die "$SD_DIR 和 $OLD_DIR 都不能寫，無法備份，為安全起見不修改"; fi
  BACKUP=$WORK/$BACKUP_NAME
  STATE=$WORK/$STATE_NAME
}

# 整個檔案換成新內容，去掉空行（先寫暫存檔、讀回一致才改名）
write_file() {
  rm -f "$1.tmp"; _nl=
  while IFS= read -r _l; do [ -n "$_l" ] && _nl="$_nl${_nl:+$NL}$_l"; done <<EOF
$2
EOF
  printf '%s\n' "$_nl" > "$1.tmp"
  [ "$(cat "$1.tmp" 2>/dev/null)" = "$_nl" ] && mv -f "$1.tmp" "$1" && return 0
  rm -f "$1.tmp"; return 1
}

# 印出某個 App 的原值；沒有就回傳 1
state_line() {
  [ -f "$2" ] || return 1
  while read -r _sp _sr; do
    [ "$_sp" = "$1" ] && { echo "$_sr"; return 0; }
  done < "$2"
  return 1
}

# 備份檔裡的一個值；沒有這一行就回傳 1（舊版備份沒有 mogu_auto_* 和 contgain）
backup_get() {
  _bf=${BACKUP:-$(find_file $BACKUP_NAME)}
  [ -n "$_bf" ] && [ -f "$_bf" ] || return 1
  while IFS= read -r _l; do
    case "$_l" in "$1="*) echo "${_l#*=}"; return 0 ;; esac
  done < "$_bf"
  return 1
}

backup_body() {
  echo "# momotune $VERSION 第一次修改前的狀態 $(date '+%Y-%m-%d %H:%M:%S')"
  for _k in $P_SAT $P_LUM $P_DEP persist.sys.mogu.refresh_type persist.vendor.fullmode_cnt $P_CON; do
    echo "$_k=$(getprop $_k)"
  done
  for _k in moan_eink_mode mogu_auto_light_status mogu_auto_warm_status; do
    _g=$(gget $_k); echo "$_k=${_g:-讀取失敗}"
  done
  ct query --uri $U --projection "package_name:$(join_cols $BASE_COLS)" 2>/dev/null
}

# 第一次修改前備份。內容不完整就不留檔、也不修改任何設定
backup_once() {
  prepare; fw_check
  [ -f "$BACKUP" ] && return 0
  rm -f "$BACKUP.tmp"
  { backup_body && echo "# 完"; } > "$BACKUP.tmp" 2>/dev/null
  _n=$(grep -c '^Row: ' "$BACKUP.tmp" 2>/dev/null)
  _t=$(table_rows)
  if [ "$(tail -n 1 "$BACKUP.tmp" 2>/dev/null)" != "# 完" ] || [ "${_n:-0}" -lt 1 ] || [ "$_n" != "$_t" ] || grep -q '=讀取失敗$' "$BACKUP.tmp"; then
    rm -f "$BACKUP.tmp"
    die "備份不完整（設定表讀到 ${_n:-0} 列，應有 ${_t:-0} 列），沒有修改任何設定"
  fi
  sync
  mv -f "$BACKUP.tmp" "$BACKUP" && [ -s "$BACKUP" ] || { rm -f "$BACKUP.tmp"; die "無法寫入備份 $BACKUP，沒有修改任何設定"; }
  echo "（已備份原始設定到 $BACKUP）" >&2
}

# 記下 App 第一次修改前的原值
remember_app() {
  state_line "$1" "$STATE" >/dev/null && return 0
  _v=$(read_base "$1") || die "讀不到 $1 的原始設定，為安全起見不修改"
  _all=; [ -f "$STATE" ] && _all=$(cat "$STATE")
  write_file "$STATE" "$_all$NL$1 $_v" || die "無法記錄 $1 的原始設定，沒有修改"
}

# ---------------------------------------------------------------- 寫入

# 透過墨案 eink 服務（IEinkManager.setProperty，binder 5）以 system 身分寫屬性。
# 只允許下面白名單裡的屬性與範圍，避免寫到會讓畫面停住的值（例如 refresh_type=4）。
eink_put() {
  case "$1" in
    $P_SAT|$P_LUM|$P_DEP) inrange "$2" 0 100 || return 2 ;;
    sys.eink.one_full_mode_timeline) isnum "$2" || return 2 ;;
    *) return 2 ;;
  esac
  service call eink 5 s16 "$1" s16 "$2" </dev/null >/dev/null 2>&1 || return 1
  case "$1" in sys.*) return 0 ;; esac
  [ "$(getprop "$1")" = "$2" ]
}

eink_set() {
  eink_put "$1" "$2"
  case $? in
    0) ;;
    2) die "$1 不接受 $2（彩色參數只接受 0–100）" ;;
    *) die "$1 沒有寫入成功" ;;
  esac
}

# 墨案 PackageManager 擴充：201 寫入單一 App 的 DPI，203 讀回。
# 讀回格式是 Parcel(00000000 0000012c …)；格式看不懂就不判斷，只有明確不同才算失敗
dpi_apply() {
  service call package 201 s16 "$1" i32 "$2" </dev/null >/dev/null 2>&1
  _h=$(service call package 203 s16 "$1" </dev/null 2>/dev/null | sed -n 's/.*Parcel(00000000 \([0-9a-f]\{8\}\)[^0-9a-f].*/\1/p' | head -n 1)
  [ -n "$_h" ] || return 0
  if [ "$2" -lt 0 ]; then [ "$_h" = ffffffff ] || [ "$_h" = 00000000 ]   # 沒有自訂
  else [ "$_h" = "$(printf '%08x' "$2")" ]; fi
}

# 把 5 個基本欄位寫進設定表，再讀回比對
row_write() { # 套件 dpi dpiOn refresh freq refreshOn
  ct update --uri $U --bind app_dpi:i:$2 --bind is_dpi_setting:i:$3 --bind refresh_mode:i:$4 \
    --bind refresh_frequency:i:$5 --bind is_refresh_setting:i:$6 --where "$(pkg_where "$1")" >/dev/null 2>&1
  [ "$(read_base "$1")" = "$2 $3 $4 $5 $6" ]
}

# 只改其中幾欄（欄位=值 …），再讀回比對
row_set() {
  _p=$1; shift; _b=; _k=
  for _kv in "$@"; do _b="$_b --bind ${_kv%%=*}:i:${_kv#*=}"; _k="$_k ${_kv%%=*}"; done
  ct update --uri $U $_b --where "$(pkg_where "$_p")" >/dev/null 2>&1
  _r=$(get_row "$_p" $_k)
  for _kv in "$@"; do
    fld "${_kv%%=*}" "$_r" && [ "$FV" = "${_kv#*=}" ] || return 1
  done
}

reopen() {
  am force-stop "$1" </dev/null 2>/dev/null
  monkey -p "$1" -c android.intent.category.LAUNCHER 1 </dev/null >/dev/null 2>&1
}

# ---------------------------------------------------------------- 讀取狀態

mode_name() {
  case "$1" in 2) echo quick ;; 0|1) echo clear ;; *) echo default ;; esac
}

# 翻頁加速：on、off、unknown（沒有 root 看不到 /data/adb，改用 CPU 最低頻率推測）
fast_state() {
  if [ -f "$FAST" ]; then echo on; return; fi
  if isroot; then echo off; return; fi
  _f=$(cat "$CPU_MIN" 2>/dev/null)
  case "$_f" in ''|*[!0-9]*) echo unknown ;; 1104000) echo on ;; *) echo off ;; esac
}

contrast_now() { _c=$(getprop $P_CON); echo "${_c:-64}"; }

# 目前值跟修改前不同的全域設定，一行一個：名稱 目前值 原值
global_changes() {
  for _t in "color.saturation $P_SAT 80" "color.luminance $P_LUM 60" "color.depth $P_DEP 70"; do
    set -- $_t
    _now=$(getprop $2); [ -n "$_now" ] || continue
    _was=$(backup_get $2); isnum "$_was" || _was=$3
    [ "$_now" = "$_was" ] || echo "$1 $_now $_was"
  done
  for _t in "mode moan_eink_mode" "light.auto mogu_auto_light_status" "light.warm mogu_auto_warm_status"; do
    set -- $_t
    _now=$(gget $2); _now=${_now:-null}
    _was=$(backup_get $2); _was=${_was:-null}
    [ "$_now" = "$_was" ] || echo "$1 $_now $_was"
  done
  _now=$(contrast_now); _was=$(backup_get $P_CON); _was=${_was:-64}
  [ "$_now" = "$_was" ] || echo "contrast $_now $_was"
  [ "$(fast_state)" = on ] && echo "fast on off"
  return 0
}

# ---------------------------------------------------------------- 指令

cmd_status() {
  echo "momotune $VERSION"
  echo "型號：$(getprop ro.product.model)  韌體：$(getprop ro.fota.version)"
  echo "面板：waveform $(cat $FS/sys/devices/platform/ebc-dev/waveform_version 2>/dev/null)  溫度 $(cat $FS/sys/devices/platform/ebc-dev/pmic_temp 2>/dev/null)°C"
  m=$(gget moan_eink_mode)
  case "$m" in 2) mt="快速（DU）";; 0|1) mt="清楚（GC16）";; *) mt="原廠預設（清楚）";; esac
  echo "全域刷新：$mt  [moan_eink_mode=$m]"
  c=$(getprop $P_CON)
  echo "彩色：飽和度 $(getprop $P_SAT)  亮度 $(getprop $P_LUM)  深度 $(getprop $P_DEP)  對比 ${c:-64（原廠）}"
  case "$(fast_state)" in on) t=開 ;; off) t=關 ;; *) t="未知（需要 root）" ;; esac
  echo "翻頁加速：$t"
  if [ "$(gget mogu_auto_light_status)" = 1 ]; then t=開; else t=關; fi
  echo "自動調光：$t"
  echo "momotune 調過的 App："
  sf=$(find_file $STATE_NAME)
  if [ -n "$sf" ] && [ -s "$sf" ]; then
    while read -r p rest; do
      [ -n "$rest" ] || continue
      r=$(get_row "$p" $BASE_COLS)
      if [ -n "$r" ]; then echo "  ${r#Row: * }"; else echo "  $p（設定表裡已經沒有）"; fi
    done < "$sf"
  else echo "  （無）"; fi
}

cmd_mode() {
  case "$1" in quick) v=2 ;; clear) v=0 ;; default) v=null ;; *) die "用法：mode quick|clear|default" ;; esac
  backup_once
  gput moan_eink_mode $v || die "全域刷新沒有寫入成功"
  echo "全域刷新已設為 $1（切換 App 後生效）"
}

cmd_app() {
  pkg=$1; what=$2; val=$3
  [ -n "$pkg" ] || die "用法：app <套件名> mode quick|clear|default  或  dpi <160-480>|default  或  ghost <1-1000>|default"
  # 先檢查參數，都正確才備份與寫入
  case "$what" in
    mode)
      case "$val" in
        quick) set -- refresh_mode=2 is_refresh_setting=1 ;;
        clear) set -- refresh_mode=0 is_refresh_setting=1 ;;
        default) set -- refresh_mode=-1 is_refresh_setting=0 ;;
        *) die "mode 只接受 quick|clear|default" ;;
      esac ;;
    dpi)
      if [ "$val" = default ]; then dpi=-1; set -- app_dpi=-1 is_dpi_setting=0
      else
        inrange "$val" 160 480 || die "dpi 只接受 160–480（原廠 300，數字越小字越小）"
        dpi=$val; set -- app_dpi=$val is_dpi_setting=1
      fi ;;
    ghost)
      case "$val" in default|-1) n=-1 ;; *) inrange "$val" 1 1000 || die "ghost 只接受 1–1000 或 default"; n=$val ;; esac
      set -- refresh_frequency=$n is_refresh_setting=1 ;;
    *) die "app 子指令只有 mode、dpi、ghost" ;;
  esac
  need_row "$pkg"; backup_once; remember_app "$pkg"
  row_set "$pkg" "$@" || die "$pkg 的 $what 沒有寫入成功（原值已記錄，可以用 reset 還原）"
  case "$what" in
    mode) echo "$pkg 刷新模式：${val}（下次切到這個 App 時生效）" ;;
    dpi)
      dpi_apply "$pkg" $dpi || die "$pkg 的 DPI 已寫入設定表，但系統讀回的值不同"
      if [ -n "$NO_REOPEN" ]; then echo "$pkg DPI：${val}（重新開啟 App 後生效）"
      else reopen "$pkg"; echo "$pkg DPI：${val}（已重開 App）"; fi
      [ $dpi = -1 ] || echo "（這個值只在系統記憶體裡，重開機後可能回到預設；沒有生效就再執行一次）" ;;
    ghost)
      if [ $n = -1 ]; then echo "$pkg：全刷間隔回到系統預設（下次切到這個 App 時生效）"
      else echo "$pkg：每 $n 次局部刷新自動全刷一次（下次切到這個 App 時生效）"; fi ;;
  esac
}

# 彩色參數的原值：備份裡有合法數字就用，沒有才用出廠值
color_orig() { _v=$(backup_get "$1"); if inrange "$_v" 0 100; then echo "$_v"; else echo "$2"; fi; }

cmd_color() {
  case "$1" in
    saturation) k=$P_SAT ;; luminance) k=$P_LUM ;; depth) k=$P_DEP ;; default) k= ;;
    *) die "用法：color saturation|luminance|depth <0-100>  或  color default" ;;
  esac
  [ -z "$k" ] || inrange "$2" 0 100 || die "$1 只接受 0–100"
  backup_once
  if [ -n "$k" ]; then eink_set $k "$2"
  else
    eink_set $P_SAT "$(color_orig $P_SAT 80)"
    eink_set $P_LUM "$(color_orig $P_LUM 60)"
    eink_set $P_DEP "$(color_orig $P_DEP 70)"
  fi
  echo "彩色參數：飽和度 $(getprop $P_SAT)、亮度 $(getprop $P_LUM)、深度 $(getprop $P_DEP)（下一次畫面更新就套用）"
}

cmd_light() {
  [ "$1" = auto ] || die "用法：light auto on|off"
  case "$2" in on) v=1 ;; off) v=null ;; *) die "用法：light auto on|off" ;; esac
  backup_once
  gput mogu_auto_light_status $v && gput mogu_auto_warm_status $v || die "自動調光沒有寫入成功"
  if [ "$2" = on ]; then echo "已開啟自動調光與自動色溫（原廠隱藏功能）。重新開機後生效。"
  else echo "已關閉自動調光。重新開機後生效；亮度會回到下拉選單滑桿的值。"; fi
}

fast_off() {
  rm -f "$FAST"
  echo 216000 > "$CPU_MIN"
  echo 100000000 > "$GPU_MIN"
  [ ! -f "$FAST" ]
}

cmd_fast() {
  isroot || die "翻頁加速需要 root：請用 su -c 執行"
  case "$1" in
    on)
      fw_check
      mkdir -p "${FAST%/*}"
      cat > "$FAST.tmp" <<'EOS'
#!/system/bin/sh
# momotune 翻頁加速：CPU 最低 1104 MHz、GPU 最低 600 MHz。
# 這兩個頻率仍在最低電壓（825 mV）檔，不升壓；翻頁時不必等調速器升頻。
while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
# 原廠 init.rk30board.rc 在 boot_completed 時會把 scaling_min_freq 寫回 0，等它寫完再套用
sleep 15
echo 1104000 > /sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq
echo 600000000 > /sys/class/devfreq/fde60000.gpu/min_freq
EOS
      [ "$(tail -n 1 "$FAST.tmp")" = "echo 600000000 > /sys/class/devfreq/fde60000.gpu/min_freq" ] &&
        mv -f "$FAST.tmp" "$FAST" && chmod 755 "$FAST" || { rm -f "$FAST.tmp"; die "無法寫入 $FAST"; }
      echo 1104000 > "$CPU_MIN"
      echo 600000000 > "$GPU_MIN"
      c=$(cat "$CPU_MIN" 2>/dev/null); g=$(cat "$GPU_MIN" 2>/dev/null)
      [ "$c" = 1104000 ] && [ "$g" = 600000000 ] || die "開機腳本已寫入，但目前頻率沒有改成功（CPU=${c:-讀不到}、GPU=${g:-讀不到}）"
      echo "已開啟翻頁加速（開機自動套用）：CPU≥1104 MHz、GPU≥600 MHz。" ;;
    off)
      fast_off || die "無法刪除 $FAST"
      echo "已關閉翻頁加速，CPU／GPU 最低頻率回到原廠值。" ;;
    *) die "用法：fast on|off" ;;
  esac
}

cmd_full() {
  fw_check
  eink_set sys.eink.one_full_mode_timeline "$(( $(date +%s) % 100000 ))"
  echo "已要求全螢幕刷新一次"
}

# 彩色對比：Rockchip CFA 的 persist.vendor.rkcfa.contgain（原廠 64），每一格都重新讀取。
# SELinux 不讓 eink 服務（system_server）寫 vendor 屬性，所以要 root。
# 注意：不要碰 persist.vendor.rkcfa.decolor，設成 1 會把整個畫面變成黑白。
contrast_put() {
  if [ -z "$1" ]; then resetprop -p --delete $P_CON </dev/null >/dev/null 2>&1
  else setprop $P_CON "$1"; fi
  [ "$(getprop $P_CON)" = "$1" ]
}

cmd_contrast() {
  [ "$1" = default ] || inrange "$1" 32 128 || die "用法：contrast <32-128>|default（原廠 64，盲測 80 最好）"
  isroot || die "對比需要 root：請用 su -c 執行"
  backup_once
  if [ "$1" = default ]; then
    contrast_put "" || die "對比沒有還原成功"
    echo "對比已還原原廠（64）"
  else
    contrast_put "$1" || die "對比沒有寫入成功"
    echo "對比已設為 $1（下一次畫面更新就套用，重開機保留）"
  fi
}

# ---------------------------------------------------------------- 還原

BAD=0
ok() { echo "  成功　$1"; }
bad() { echo "  失敗　$1"; BAD=$((BAD + 1)); }
rep() { if [ "$1" = 0 ]; then ok "$2"; else bad "$2"; fi; }

reset_color() { # 名稱 屬性 出廠值
  _o=$(color_orig $2 $3)
  if [ -z "$(getprop $2)" ] && ! inrange "$(backup_get $2)" 0 100; then echo "  略過　$1（這台沒有這個屬性）"; return; fi
  eink_put $2 "$_o"; rep $? "$1 → $_o"
}

reset_global() { # 名稱 設定鍵
  _o=$(backup_get $2); isnum "$_o" || _o=null
  [ "$2 $_o" = "moan_eink_mode 4" ] && _o=null     # 4 會讓畫面停住，就算原本是 4 也不寫回去
  if [ "$_o" = null ]; then _t=原廠（未設定）; else _t=$_o; fi
  gput $2 "$_o"; rep $? "$1 → $_t"
}

# 還原一個 App。0 成功、1 失敗、2 設定表裡已經沒有
reset_app() { # 套件 原值…
  _a=$1; shift
  ispkg "$_a" && [ $# -ge $BASE_N ] || return 1
  for _i in "$@"; do isint "$_i" || return 1; done
  if ! row_exists "$_a"; then
    [ "$(table_rows)" -gt 0 ] && return 2     # 表讀得到、只是沒有這一列（App 已移除）
    return 1
  fi
  _m=$3; [ "$_m" = 4 ] && _m=-1               # 刷新 4 會讓畫面停住，絕不寫回
  row_write "$_a" "$1" "$2" "$_m" "$4" "$5" || return 1
  if [ "$2" = 1 ]; then dpi_apply "$_a" "$1"; else dpi_apply "$_a" -1; fi
}

cmd_reset() {
  prepare; fw_check
  BAD=0
  echo "還原 momotune 改過的設定："
  [ -f "$BACKUP" ] || echo "  （沒有備份檔，彩色參數改用出廠值 80／60／70）"
  reset_global 全域刷新 moan_eink_mode
  reset_global 自動調光 mogu_auto_light_status
  reset_global 自動色溫 mogu_auto_warm_status
  reset_color 飽和度 $P_SAT 80
  reset_color 亮度 $P_LUM 60
  reset_color 深度 $P_DEP 70

  co=$(backup_get $P_CON); inrange "$co" 32 128 || co=
  need=
  if isroot; then
    if [ "$(getprop $P_CON)" = "$co" ]; then ok "彩色對比 → ${co:-64（原廠）}"
    else contrast_put "$co"; rep $? "彩色對比 → ${co:-64（原廠）}"; fi
    if [ -f "$FAST" ]; then fast_off 2>/dev/null; rep $? "翻頁加速 → 關"
    else ok "翻頁加速 → 關"; fi
  else
    [ "$(getprop $P_CON)" = "$co" ] || need="彩色對比（目前 $(contrast_now)）"
    case "$(fast_state)" in
      on) need="$need${need:+、}翻頁加速" ;;
      unknown) echo "  未知　翻頁加速（需要 root 才看得到）" ;;
    esac
  fi

  if [ -f "$STATE" ]; then
    keep=
    while read -r p rest; do
      [ -n "$p" ] || continue
      reset_app "$p" $rest
      case $? in
        0) ok "$p" ;;
        2) echo "  略過　${p}（設定表裡已經沒有這個 App）" ;;
        *) bad "$p"; keep="$keep$p $rest$NL" ;;
      esac
    done < "$STATE"
    # 只留下失敗的，下次再執行 reset 會重試
    if [ -z "$keep" ]; then rm -f "$STATE"
    else write_file "$STATE" "$keep" || warn "無法更新 $STATE，下次 reset 會全部重做一次（不影響結果）"; fi
  fi

  if [ -n "$need" ]; then
    echo "還沒還原：${need}。這兩項需要 root，請執行："
    echo "  adb shell su -c 'sh $0 reset'"
  fi
  if [ $BAD -gt 0 ]; then
    echo "有 $BAD 項沒有還原成功，原值還留著，可以再執行一次 reset。"
    return 1
  fi
  [ -z "$need" ] || return 1
  echo "全部還原完成。"
}

# ---------------------------------------------------------------- 匯出／匯入

EXPORT_MAGIC="# momotune-settings v1"

export_body() {
  cat <<EOF
$EXPORT_MAGIC
# momotune $VERSION 匯出，$(date '+%Y-%m-%d %H:%M')，韌體 $(getprop ro.fota.version)
#
# 格式：第一行一定要是「$EXPORT_MAGIC」。之後一行一個設定，跟 momotune.sh 的指令相同；# 開頭是註解。
#   mode quick|clear|default              全域刷新
#   color saturation|luminance|depth <0-100>
#   light auto on|off                     自動調光（重開機後生效）
#   contrast <32-128>|default             彩色對比（需要 root）
#   fast on|off                           翻頁加速（需要 root）
#   app <套件名> mode quick|clear|default
#   app <套件名> dpi <160-480>|default
#   app <套件名> ghost <1-1000>|default   （寫在同一個 App 的 mode 後面）
# 匯入：sh momotune.sh import <檔案>。不在上面的指令或超出範圍的行會略過並回報。
# 只列 momotune 改過、跟原值不同的設定；不含帳號、序號、網路資料。

EOF
  global_changes | while read -r k now was; do
    case "$k" in
      mode) echo "mode $(mode_name "$now")" ;;
      color.*) echo "color ${k#color.} $now" ;;
      light.auto) if [ "$now" = 1 ]; then echo "light auto on"; else echo "light auto off"; fi ;;
      contrast) inrange "$now" 32 128 && echo "contrast $now" ;;
      fast) echo "fast on" ;;
    esac
  done
  sf=$(find_file $STATE_NAME) || return 0
  while read -r p rest; do
    [ -n "$rest" ] || continue
    v=$(read_base "$p") || { echo "# $p：讀不到設定，略過"; continue; }
    export_app "$p" $v
  done < "$sf"
}

export_app() { # 套件 dpi dpiOn refresh freq refreshOn
  if [ "$6" = 1 ]; then
    if [ "$4" -lt 0 ] || [ "$4" = 4 ]; then echo "app $1 mode default"; else
      if [ "$4" = 2 ]; then echo "app $1 mode quick"; else echo "app $1 mode clear"; fi
    fi
    if inrange "$5" 1 1000; then echo "app $1 ghost $5"; else echo "app $1 ghost default"; fi
  else echo "app $1 mode default"; fi
  if [ "$3" = 1 ] && inrange "$2" 160 480; then echo "app $1 dpi $2"
  elif [ "$3" = 1 ]; then echo "# app $1 dpi $2（超出 momotune 的範圍，不匯出）"
  else echo "app $1 dpi default"; fi
}

cmd_export() {
  out=$1
  if [ "$out" = - ]; then export_body; return; fi
  if [ -z "$out" ]; then
    d=$SD_DIR; writable_dir "$d" || { d=$OLD_DIR; writable_dir "$d" || die "$SD_DIR 和 $OLD_DIR 都不能寫"; }
    out=$d/settings-$(date +%Y%m%d-%H%M%S).txt
  fi
  [ ! -d "$out" ] || die "$out 是資料夾，請指定檔名"
  if [ -e "$out" ] && [ "$(head -n 1 "$out" 2>/dev/null)" != "$EXPORT_MAGIC" ]; then die "$out 已存在而且不是 momotune 設定檔，不覆蓋"; fi
  rm -f "$out.tmp"
  { export_body && echo "# 完"; } > "$out.tmp" 2>/dev/null
  [ "$(tail -n 1 "$out.tmp" 2>/dev/null)" = "# 完" ] && mv -f "$out.tmp" "$out" || { rm -f "$out.tmp"; die "無法寫入 $out"; }
  echo "已匯出 $(grep -c '^[a-z]' "$out") 項設定到 $out"
}

# 檢查匯入檔的一行。0 合法，其他不合法（原因放在 WHY）
check_line() {
  WHY="不認得的設定"
  case "$1" in
    mode) [ $# = 2 ] || return 1; WHY="只接受 quick|clear|default"
      case "$2" in quick|clear|default) return 0 ;; esac ;;
    color) [ $# = 3 ] || return 1
      case "$2" in saturation|luminance|depth) ;; *) return 1 ;; esac
      WHY="只接受 0–100"; inrange "$3" 0 100 && return 0 ;;
    light) [ $# = 3 ] && [ "$2" = auto ] || return 1; WHY="只接受 on|off"
      case "$3" in on|off) return 0 ;; esac ;;
    contrast) [ $# = 2 ] || return 1; WHY="只接受 32–128 或 default"
      { [ "$2" = default ] || inrange "$2" 32 128; } && return 0 ;;
    fast) [ $# = 2 ] || return 1; WHY="只接受 on|off"
      case "$2" in on|off) return 0 ;; esac ;;
    app) [ $# = 4 ] || return 1
      WHY="套件名稱不正確"; ispkg "$2" || return 1
      case "$3" in
        mode) WHY="只接受 quick|clear|default"; case "$4" in quick|clear|default) return 0 ;; esac ;;
        dpi) WHY="只接受 160–480 或 default"; { [ "$4" = default ] || inrange "$4" 160 480; } && return 0 ;;
        ghost) WHY="只接受 1–1000 或 default"; { [ "$4" = default ] || inrange "$4" 1 1000; } && return 0 ;;
        *) WHY="不認得的 App 設定" ;;
      esac ;;
  esac
  return 1
}

cmd_import() {
  f=$1
  [ -n "$f" ] || die "用法：import <檔案>（export 產生的檔案在 $SD_DIR）"
  [ -f "$f" ] && [ -r "$f" ] || die "讀不到 $f"
  # 第一輪只檢查，不寫任何東西。去掉 Windows 換行；set -f 避免 * 被展開成檔名
  set -f
  good=; n=0; ngood=0; nbad=0; first=1
  while IFS= read -r line || [ -n "$line" ]; do
    n=$((n + 1))
    if [ $first = 1 ]; then
      first=0
      case "$line" in *"$EXPORT_MAGIC") continue ;; esac
      die "$f 不是 momotune 設定檔（第一行應該是「$EXPORT_MAGIC」），沒有修改任何設定"
    fi
    case "$line" in ''|'#'*) continue ;; esac
    if [ ${#line} -gt 200 ]; then echo "  略過　第 $n 行：太長"; nbad=$((nbad + 1)); continue; fi
    set -- $line
    [ $# -gt 0 ] || continue
    if check_line "$@"; then good="$good$*$NL"; ngood=$((ngood + 1))
    else printf '  略過　第 %s 行：%s（%s）\n' "$n" "$line" "$WHY"; nbad=$((nbad + 1)); fi
  done <<EOF
$(tr -d '\r' < "$f")
EOF
  [ $ngood -gt 0 ] || die "$f 裡沒有可以套用的設定，沒有修改任何設定"

  # 第二輪套用。原值（整體備份與每個 App）在寫入前先記好
  backup_once
  NO_REOPEN=1; nfail=0; ndone=0
  while IFS= read -r line; do
    [ -n "$line" ] || continue
    set -- $line
    c=$1; shift
    case "$c" in
      contrast|fast) if ! isroot; then echo "  略過　$line（需要 root）"; nfail=$((nfail + 1)); continue; fi ;;
      app) if ! row_exists "$1"; then echo "  略過　$line（設定表裡沒有這個 App，先打開一次再匯入）"; nfail=$((nfail + 1)); continue; fi ;;
    esac
    # 放在子 shell：單項失敗不會中斷後面的
    if msg=$( (cmd_$c "$@") 2>&1 </dev/null ); then echo "  成功　$line"; ndone=$((ndone + 1))
    else echo "  失敗　$line：${msg#錯誤：}"; nfail=$((nfail + 1)); fi
  done <<EOF
$good
EOF
  set +f
  echo "匯入完成：套用 $ndone 項、沒有套用 $nfail 項、不合法 $nbad 行。要回到修改前的設定，用 reset。"
  [ $nfail = 0 ] && [ $nbad = 0 ]
}

# ---------------------------------------------------------------- 健康報告（唯讀）
# 只輸出下面明列的項目，不傾印 getprop／dumpsys 原文；絕不含序號、MAC、IP、SSID、權杖。
# 這裡面不可以呼叫 prepare、backup_once 或任何寫入。
# --json：每個項目一個鍵；讀不到是 null，因為沒有 root 才讀不到的鍵會列在 needs_root。

UNK=未知
UNKR="未知（需要 root）"
JSON=
HNEED=
HWARN=
SERIAL=

# 最後一道保險：值裡如果出現序號或 MAC 就遮掉。結果放在 SV
CR=$(printf '\r')
scrub() {
  SV=$1
  case "$SERIAL" in ''|unknown) ;; ?????*)
    while :; do case "$SV" in *"$SERIAL"*) SV="${SV%%"$SERIAL"*}***${SV#*"$SERIAL"}" ;; *) break ;; esac; done ;;
  esac
  case "$SV" in
    *[0-9A-Fa-f]:[0-9A-Fa-f][0-9A-Fa-f]:*) SV=$(printf '%s\n' "$SV" | sed 's/[0-9A-Fa-f][0-9A-Fa-f]\(:[0-9A-Fa-f][0-9A-Fa-f]\)\{5\}/***/g') ;;
  esac
}
# JSON 字串放進 JS；反斜線、引號、換行很少出現，有才處理
jstr() {
  scrub "$1"
  case "$SV" in *\\*|*\"*|*"$CR"*) SV=$(printf '%s\n' "$SV" | tr -d '\r' | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g') ;; esac
  JS="\"$SV\""
}

# hv 鍵 說明 值 [n]   （n：JSON 輸出成數字或布林，不加引號）
hv() {
  if [ -z "$JSON" ]; then scrub "${3:-$UNK}"; printf '%s：%s\n' "$2" "$SV"; return; fi
  case "$3" in
    ''|"$UNK") JS=null ;;
    "$UNKR") JS=null; HNEED="$HNEED$1$NL" ;;
    *) if [ "$4" = n ]; then JS=$3; else jstr "$3"; fi ;;
  esac
  printf '  "%s": %s,\n' "$1" "$JS"
}
# 清單：鍵 說明 內容（一行一個）
hl() {
  if [ -z "$JSON" ]; then
    if [ -z "$3" ]; then echo "$2：（無）"; else echo "$2："; fi
  fi
  _j=
  while IFS= read -r _i; do
    [ -n "$_i" ] || continue
    if [ -n "$JSON" ]; then jstr "$_i"; _j="$_j${_j:+, }$JS"
    else scrub "$_i"; printf '  %s\n' "$SV"; fi
  done <<EOF
$3
EOF
  [ -z "$JSON" ] || printf '  "%s": [%s],\n' "$1" "$_j"
}
hw() { HWARN="$HWARN$1$NL"; }
has_line() { case "$NL$1$NL" in *"$NL$2$NL"*) return 0 ;; esac; return 1; }
yesno() { # 值 → JSON 用 true/false，人看用 是/否
  if [ -n "$JSON" ]; then case "$1" in 1) echo true ;; 0) echo false ;; esac
  else case "$1" in 1) echo 是 ;; 0) echo 否 ;; esac; fi
}
meminfo() { sed -n "s/^$1: *\([0-9]*\) kB.*/\1/p" $FS/proc/meminfo 2>/dev/null | head -n 1; }
mb() { case "$1" in ''|*[!0-9]*) ;; *) echo $(($1 / 1024)) ;; esac; }
pkg_state() { # 套件 → 已停用／啟用中／沒有安裝
  if [ -z "$ALLPK" ]; then return; fi
  if ! has_line "$ALLPK" "package:$1"; then echo 沒有安裝
  elif has_line "$OFFPK" "package:$1"; then echo 已停用
  else echo 啟用中; fi
}
pml() { pm list packages "$@" </dev/null 2>/dev/null | tr -d '\r' | grep '^package:'; }

health_molauncher() {
  if [ -n "$ALLPK" ]; then
    m=0; has_line "$ALLPK" package:local.momobook.dashboard && m=1
    hv molauncher_installed "molauncher 已安裝" "$(yesno $m)" n
  else m=0; hv molauncher_installed "molauncher 已安裝" "" n; fi

  # /data/adb/momobook-ha 是 momotune 與 molauncher 共用的目錄，看回報腳本把狀態卡送給誰
  own=$UNKR; kl=$UNKR
  if isroot; then
    d=$FS/data/adb/momobook-ha
    if [ ! -d "$d" ]; then own=沒有安裝
    elif [ ! -f "$d/ha-report.sh" ]; then own="有目錄但沒有回報腳本"
    elif grep -q 'tw\.momotune/' "$d/ha-report.sh"; then own=momotune
    elif grep -q 'local\.momobook\.dashboard' "$d/ha-report.sh"; then own=molauncher
    else own=不明; fi
    sd=$FS/data/adb/service.d
    if [ ! -f "$FS/data/system/devices/keylayout/gpio-keys.kl" ]; then kl=原廠
    else
      a=; b=
      [ -f "$sd/momotune-keys.sh" ] && a=1
      [ -f "$sd/momo-keys.sh" ] && b=1
      case "$a$b" in
        11) kl="momotune 與 molauncher 同時啟用"; hw "音量鍵腳本 momotune 與 molauncher 各裝了一份，按一次會翻兩頁，請關掉其中一個" ;;
        1) if [ -n "$a" ]; then kl=momotune; else kl=molauncher; fi ;;
        *) kl="已改但找不到腳本"; hw "音量鍵對應檔還在，但沒有處理按鍵的腳本，音量鍵可能沒有作用" ;;
      esac
    fi
  fi
  hv ha_dir_owner "狀態回報腳本屬於" "$own"
  hv keylayout_owner "音量鍵對應檔屬於" "$kl"
  [ "$own" = molauncher ] && hw "/data/adb/momobook-ha 目前是 molauncher 的腳本，momotune 的狀態卡與待機儀表板不會更新"

  wp=$(getprop persist.sys.mogu.wallpaper)
  case "$wp" in
    /data/mogu/dash.png) w="儀表板（momotune 或 molauncher 產生）" ;;
    ?*) w=原廠或其他圖片 ;;
    *) if isroot; then w=原廠（未設定）; else w=$UNKR; fi ;;
  esac
  hv standby_image "待機圖" "$w"
  if [ "$w" != "${w#儀表板}" ] && [ $m = 1 ] && [ "$own" = momotune ]; then
    hw "待機儀表板由 momotune 產生；如果 molauncher 也開了儀表板，兩邊會互相覆蓋，請只留一個"
  fi
}

cmd_health() {
  case "$1" in ''|--json) ;; *) die "用法：health [--json]" ;; esac
  [ "$1" = --json ] && JSON=1
  HNEED=; HWARN=
  SERIAL=$(getprop ro.serialno); [ -n "$SERIAL" ] || SERIAL=$(getprop ro.boot.serialno)
  ALLPK=$(pml); OFFPK=$(pml -d); TPPK=$(pml -3)

  if [ -n "$JSON" ]; then echo "{"; else echo "momotune 健康報告（唯讀，沒有修改任何設定）"; fi
  hv momotune "momotune 腳本" $VERSION

  # 韌體與硬體
  fw=$(getprop ro.fota.version)
  hv firmware "韌體" "$fw"
  t=0; [ "$fw" = $TESTED_FW ] && t=1
  hv firmware_tested "韌體實測過" "$(yesno $t)" n
  [ $t = 1 ] || hw "這個韌體 momotune 沒有測過（只測過 $TESTED_FW）"
  hv model "型號" "$(getprop ro.product.model)"
  case "$fw" in
    *_A06_*) pn="彩色（A06）" ;;
    *_A03_*) pn="黑白（A03）" ;;
    *) if [ -f $FS/vendor/lib64/librkcfa.so ]; then pn="彩色（由彩色函式庫推測）"; else pn=; fi ;;
  esac
  hv panel "面板（推測）" "$pn"
  hv abilist "CPU ABI" "$(getprop ro.product.cpu.abilist)"
  hv android "Android" "$(getprop ro.build.version.release)"
  hv slot "目前槽位" "$(getprop ro.boot.slot_suffix)"

  # root
  if isroot; then r="有（這次以 root 執行）"
  elif command -v su >/dev/null 2>&1; then r="有 su（這次沒有用 root 執行）"
  else r="沒有找到 su"; fi
  hv root "root" "$r"
  mg=$(magisk -c </dev/null 2>/dev/null | head -n 1); mg=${mg%%:*}
  [ -n "$mg" ] || mg=$(dumpsys package com.topjohnwu.magisk </dev/null 2>/dev/null | sed -n 's/^ *versionName=//p' | head -n 1)
  hv magisk "Magisk" "$mg"

  # 記憶體
  hv ram_total_mb "RAM 總量（MB）" "$(mb "$(meminfo MemTotal)")" n
  hv ram_available_mb "RAM 可用（MB）" "$(mb "$(meminfo MemAvailable)")" n
  sw=$(mb "$(meminfo SwapTotal)"); sf=$(mb "$(meminfo SwapFree)")
  hv zram_total_mb "ZRAM 總量（MB）" "$sw" n
  if [ -n "$sw" ] && [ -n "$sf" ]; then hv zram_used_mb "ZRAM 已用（MB）" $((sw - sf)) n; else hv zram_used_mb "ZRAM 已用（MB）" "" n; fi
  [ "$sw" = 0 ] && hw "沒有啟用 ZRAM，記憶體比較吃緊"

  # WebView：Current WebView package (name, version): (com.android.webview, 153.0.x)
  wv=$(dumpsys webviewupdate </dev/null 2>/dev/null | sed -n 's/^ *Current WebView package (name, version): (\([^,)]*\), \([^)]*\)).*/\1 \2/p' | head -n 1)
  hv webview_package "WebView 套件" "${wv% *}"
  hv webview_version "WebView 版本" "${wv#* }"

  # 桌面：只算有 DEFAULT 類別、已啟用的；原廠 HomeActivity 沒有 DEFAULT，設定 App 的 FallbackHome 不算
  hq=$(cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME -c android.intent.category.DEFAULT </dev/null 2>/dev/null | tr -d '\r')
  if [ -n "$hq" ]; then
    hp=$(printf '%s\n' "$hq" | sed -n 's/^ *\([A-Za-z][A-Za-z0-9._]*\)\/[^ ]*$/\1/p' | grep -v '^com\.android\.settings$' | sort -u)
    n=0; n3=0
    for p in $hp; do n=$((n + 1)); has_line "$TPPK" "package:$p" && n3=$((n3 + 1)); done
    hv home_count "已啟用的桌面數" $n n
    hv home_third_party "其中第三方桌面" $n3 n
    hl home_packages "桌面套件" "$hp"
    [ $n3 -lt 2 ] || hw "同時啟用 $n3 個第三方桌面，system_server 可能反覆當機，請只留一個"
  else
    hv home_count "已啟用的桌面數" "" n
    hv home_third_party "其中第三方桌面" "" n
    hl home_packages "桌面套件" ""
  fi

  # OTA
  o1=$(pkg_state com.abupdate.fota_demo_iot); o2=$(pkg_state android.rockchip.update.service)
  hv ota_moaan "OTA（com.abupdate.fota_demo_iot）" "$o1"
  hv ota_rockchip "OTA（android.rockchip.update.service）" "$o2"
  case "$o1$o2" in *啟用中*) hw "OTA 還開著；已改機的話，更新會切換槽位、讓 root 失效" ;; esac

  # 電子紙設定表
  [ "$(gget moan_eink_mode)" = 4 ] && hw "全域刷新是 4（原廠「清晰模式」），會讓畫面停止更新，請執行 mode default"
  tr_=$(table_rows)
  if [ "${tr_:-0}" -gt 0 ]; then t=1; else t=0; hw "讀不到墨案的電子紙設定表，單一 App 設定不能用"; fi
  hv table_exists "設定表存在" "$(yesno $t)" n
  hv table_rows "設定表列數" "${tr_:-0}" n

  # 除錯日誌
  dl=
  for k in persist.debug.moanlog persist.debug.kernel_log.enable persist.debug.logcat.enable persist.debug.logpersistd persist.logd.logpersistd; do
    v=$(getprop $k); dl="$dl$k=${v:-（未設定）}$NL"
  done
  hl debug_log "除錯日誌屬性" "$dl"

  # 休眠、動畫、ADB
  ms=$(cat $FS/sys/power/mem_sleep 2>/dev/null)
  if [ -z "$ms" ] && ! isroot; then ms=$UNKR; fi
  hv mem_sleep "睡眠模式（[]＝使用中）" "$ms"
  an=
  for k in window_animation_scale transition_animation_scale animator_duration_scale; do
    v=$(gget $k); [ "$v" = null ] && v="1（預設）"; an="$an${an:+／}${v:-$UNK}"
  done
  hv animation_scale "動畫比例（視窗／轉場／程式）" "$an"
  v=$(gget adb_enabled); case "$v" in 0|1) ;; *) v= ;; esac
  hv adb_usb "USB 偵錯開啟" "$(yesno "$v")" n
  # 只說有沒有開，不輸出位址
  w=0; [ "$(gget adb_wifi_enabled)" = 1 ] && w=1
  p=$(getprop service.adb.tcp.port); [ -n "$p" ] || p=$(getprop persist.adb.tcp.port)
  case "$p" in ''|0|-1) ;; *) w=1 ;; esac
  hv adb_network "無線偵錯開啟" "$(yesno $w)" n
  [ $w = 0 ] || hw "無線偵錯開著，同網路的電腦可能連得進來，用完請關閉"

  # 感測器：只取類型，不取廠牌字串
  se=$(dumpsys sensorservice </dev/null 2>/dev/null | sed -n 's/.*type: android\.sensor\.\([a-z_0-9]*\)(.*/\1/p' | sort -u)
  hl sensors "感測器" "$se"

  # momotune 改動清單
  ch=$(global_changes | while read -r k now was; do echo "$k：$was → $now"; done)
  f=$(find_file $STATE_NAME)
  if [ -n "$f" ]; then
    ap=$(while read -r p rest; do
      [ -n "$rest" ] || continue
      set -- $rest
      v=$(read_base "$p") || v="讀不到"
      echo "app $p：$1 $2 $3 $4 $5 → $v"
    done < "$f")
    ch="$ch$NL$ap"
  fi
  hl changes "momotune 改動（原值 → 目前；App 依序是 DPI、DPI開、刷新、全刷間隔、刷新開）" "$ch"
  case "$(fast_state)" in on) v=開 ;; off) v=關 ;; *) v=$UNKR ;; esac
  hv fast "翻頁加速" "$v"
  if [ -n "$(find_file $BACKUP_NAME)" ]; then t=1; else t=0; fi
  hv backup_exists "有原始設定備份" "$(yesno $t)" n

  health_molauncher

  hl warnings "警告" "$HWARN"
  if [ -n "$JSON" ]; then
    j=; while IFS= read -r i; do [ -n "$i" ] && j="$j${j:+, }\"$i\""; done <<EOF
$HNEED
EOF
    printf '  "needs_root": [%s]\n}\n' "$j"
  fi
  return 0
}

cmd_help() {
  cat <<EOF
momotune $VERSION — momoBOOK 電子紙調校

不需要 root（adb shell 直接執行）：
  status                              目前狀態
  health [--json]                     健康報告（唯讀；不含序號、網路資料。用 root 執行看得到更多）
  mode quick|clear|default            全域刷新：快速（DU）／清楚（GC16）／原廠
  app <套件名> mode quick|clear|default  單一 App 的刷新模式
  app <套件名> dpi <160-480>|default   單一 App 的 DPI（原廠 300，小＝字小、一頁更多）
  app <套件名> ghost <1-1000>|default  單一 App 每 N 次局部刷新自動全刷一次（清殘影）
  color saturation|luminance|depth <0-100>   彩色參數（原廠 80／60／70）
  color default                       彩色參數還原成修改前的值
  full                                全螢幕刷新一次（清殘影）
  light auto on|off                   原廠隱藏的自動調光＋自動色溫（依光感測器；重開機後生效）
  export [檔案|-]                     匯出 momotune 改過的設定（預設放 $SD_DIR；- 直接印出）
  import <檔案>                       檢查後套用設定檔，不合法的行會略過並回報
  reset                               還原 momotune 改過的設定，逐項回報，失敗的可以再執行一次

需要 root（用 su -c 執行）：
  contrast <32-128>|default           彩色對比：原廠 64，盲測 80 最好
  fast on|off                         翻頁加速：CPU／GPU 最低頻率拉到同電壓上限，翻頁快約 30%
  （reset、import 遇到這兩項也要 root，沒有 root 會提示並跳過）

第一次修改前會把原始設定備份到 $SD_DIR/$BACKUP_NAME
（不能寫時改放 $OLD_DIR；舊版放在那裡的紀錄會自動沿用）
EOF
}

c=$1; [ $# -gt 0 ] && shift
case "$c" in
  status) cmd_status ;;
  health) cmd_health "$@" ;;
  mode) cmd_mode "$@" ;;
  app) cmd_app "$@" ;;
  color) cmd_color "$@" ;;
  full) cmd_full ;;
  light) cmd_light "$@" ;;
  fast) cmd_fast "$@" ;;
  contrast) cmd_contrast "$@" ;;
  export) cmd_export "$@" ;;
  import) cmd_import "$@" ;;
  reset) cmd_reset ;;
  ""|help|-h|--help) cmd_help ;;
  *) die "不認得的指令 ${c}（用 help 看說明）" ;;
esac
