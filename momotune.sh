#!/system/bin/sh
# momotune — momoBOOK 電子紙調校（不需要 root）
# 在電腦上：adb push momotune.sh /data/local/tmp/ && adb shell sh /data/local/tmp/momotune.sh help
# SPDX-License-Identifier: Apache-2.0

VERSION=0.3.0
U=content://com.android.systemui.eink/einksettings
BACKUP=/data/local/tmp/momotune-backup.txt
STATE=/data/local/tmp/momotune-apps.txt   # 每個動過的 App 第一次修改前的原始值

die() { echo "錯誤：$*" >&2; exit 1; }
isnum() { case "$1" in ''|*[!0-9]*) return 1;; *) return 0;; esac; }

# 透過墨案 eink 服務（IEinkManager.setProperty，binder 5）以 system 身分寫屬性。
# 只允許下面白名單裡的屬性與範圍，避免寫到會讓畫面停住的值（例如 refresh_type=4）。
eink_set() {
  key=$1; val=$2
  case "$key" in
    persist.sys.mogu.color_saturation|persist.sys.mogu.color_luminance|persist.sys.mogu.color_depth)
      isnum "$val" && [ "$val" -le 100 ] || die "$key 只接受 0–100" ;;
    sys.eink.one_full_mode_timeline) isnum "$val" || die "需要數字" ;;
    *) die "不允許寫入 $key" ;;
  esac
  service call eink 5 s16 "$key" s16 "$val" >/dev/null || die "eink 服務呼叫失敗"
}

pkg_where() { echo "package_name='$1'"; }

row_exists() {
  content query --uri $U --projection package_name --where "$(pkg_where "$1")" 2>/dev/null | grep -q "package_name=$1"
}

need_row() {
  row_exists "$1" || die "設定表裡還沒有 $1（先把這個 App 打開一次，系統會自動建立）"
}

backup_once() {
  [ -f $BACKUP ] && return
  {
    echo "# momotune $VERSION 第一次修改前的狀態 $(date)"
    for p in persist.sys.mogu.color_saturation persist.sys.mogu.color_luminance persist.sys.mogu.color_depth persist.sys.mogu.refresh_type persist.vendor.fullmode_cnt; do
      echo "$p=$(getprop $p)"
    done
    echo "moan_eink_mode=$(settings get global moan_eink_mode)"
    content query --uri $U --projection package_name:app_dpi:is_dpi_setting:refresh_mode:is_refresh_setting
  } > $BACKUP
  echo "（已備份原始設定到 $BACKUP）"
}

COLS=app_dpi:is_dpi_setting:refresh_mode:refresh_frequency:is_refresh_setting

remember_app() {
  grep -q "^$1 " $STATE 2>/dev/null && return
  r=$(content query --uri $U --projection package_name:$COLS --where "$(pkg_where "$1")" | head -1)
  v=$(echo "$r" | sed -E 's/.*app_dpi=(-?[0-9]+), is_dpi_setting=([0-9]+), refresh_mode=(-?[0-9]+), refresh_frequency=(-?[0-9]+), is_refresh_setting=([0-9]+).*/\1 \2 \3 \4 \5/')
  case "$v" in *[!0-9\ -]*|'') die "讀不到 $1 的原始設定，為安全起見不修改" ;; esac
  echo "$1 $v" >> $STATE
}

reopen() {
  am force-stop "$1" 2>/dev/null
  monkey -p "$1" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
}

cmd_status() {
  echo "momotune $VERSION"
  echo "型號：$(getprop ro.product.model)  韌體：$(getprop ro.fota.version)"
  echo "面板：waveform $(cat /sys/devices/platform/ebc-dev/waveform_version 2>/dev/null)  溫度 $(cat /sys/devices/platform/ebc-dev/pmic_temp 2>/dev/null)°C"
  m=$(settings get global moan_eink_mode)
  case "$m" in 2) mt="快速（DU）";; 0|1) mt="清楚（GC16）";; *) mt="原廠預設（清楚）";; esac
  echo "全域刷新：$mt  [moan_eink_mode=$m]"
  echo "彩色：飽和度 $(getprop persist.sys.mogu.color_saturation)  亮度 $(getprop persist.sys.mogu.color_luminance)  深度 $(getprop persist.sys.mogu.color_depth)  對比 $(c=$(getprop persist.vendor.rkcfa.contgain); echo ${c:-64（原廠）})"
  echo "翻頁加速：$( [ -f /data/adb/service.d/momotune-fast.sh ] && echo 開 || echo 關 )"
  echo "自動調光：$( [ "$(settings get global mogu_auto_light_status)" = 1 ] && echo 開 || echo 關 )"
  echo "momotune 調過的 App："
  if [ -s $STATE ]; then
    while read -r p rest; do
      content query --uri $U --projection package_name:$COLS --where "$(pkg_where "$p")" | sed -E 's/^Row: [0-9]+ /  /'
    done < $STATE
  else echo "  （無）"; fi
}

cmd_mode() {
  backup_once
  case "$1" in
    quick) settings put global moan_eink_mode 2 ;;
    clear) settings put global moan_eink_mode 0 ;;
    default) settings delete global moan_eink_mode >/dev/null ;;
    *) die "用法：mode quick|clear|default" ;;
  esac
  echo "全域刷新已設為 $1（切換 App 後生效）"
}

cmd_app() {
  pkg=$1; what=$2; val=$3
  [ -n "$pkg" ] || die "用法：app <套件名> mode quick|clear|default  或  app <套件名> dpi <數值>|default"
  need_row "$pkg"; backup_once; remember_app "$pkg"
  case "$what" in
    mode)
      case "$val" in
        quick) content update --uri $U --bind refresh_mode:i:2 --bind is_refresh_setting:i:1 --where "$(pkg_where "$pkg")" ;;
        clear) content update --uri $U --bind refresh_mode:i:0 --bind is_refresh_setting:i:1 --where "$(pkg_where "$pkg")" ;;
        default) content update --uri $U --bind refresh_mode:i:-1 --bind is_refresh_setting:i:0 --where "$(pkg_where "$pkg")" ;;
        *) die "mode 只接受 quick|clear|default" ;;
      esac
      echo "$pkg 刷新模式：$val（下次切到這個 App 時生效）" ;;
    dpi)
      if [ "$val" = default ]; then
        content update --uri $U --bind app_dpi:i:-1 --bind is_dpi_setting:i:0 --where "$(pkg_where "$pkg")"
        service call package 201 s16 "$pkg" i32 -1 >/dev/null
      else
        isnum "$val" && [ "$val" -ge 160 ] && [ "$val" -le 480 ] || die "dpi 只接受 160–480（原廠 300，數字越小字越小）"
        content update --uri $U --bind app_dpi:i:$val --bind is_dpi_setting:i:1 --where "$(pkg_where "$pkg")"
        service call package 201 s16 "$pkg" i32 $val >/dev/null
      fi
      reopen "$pkg"
      echo "$pkg DPI：$val（已重開 App）" ;;
    ghost)
      [ "$val" = default ] && val=-1
      [ "$val" = -1 ] || { isnum "$val" && [ "$val" -ge 1 ] && [ "$val" -le 1000 ]; } || die "ghost 只接受 1–1000 或 default"
      content update --uri $U --bind refresh_frequency:i:$val --bind is_refresh_setting:i:1 --where "$(pkg_where "$pkg")"
      echo "$pkg：每 $val 次局部刷新自動全刷一次（-1＝系統預設；下次切到這個 App 時生效）" ;;
    *) die "app 子指令只有 mode、dpi、ghost" ;;
  esac
}

cmd_color() {
  backup_once
  case "$1" in
    saturation) eink_set persist.sys.mogu.color_saturation "$2" ;;
    luminance) eink_set persist.sys.mogu.color_luminance "$2" ;;
    depth) eink_set persist.sys.mogu.color_depth "$2" ;;
    default)
      eink_set persist.sys.mogu.color_saturation 80
      eink_set persist.sys.mogu.color_luminance 60
      eink_set persist.sys.mogu.color_depth 70 ;;
    *) die "用法：color saturation|luminance|depth <0-100>  或  color default" ;;
  esac
  echo "彩色參數已更新（下一次畫面更新就套用）"
}

cmd_light() {
  [ "$1" = auto ] || die "用法：light auto on|off"
  backup_once
  case "$2" in
    on)
      settings put global mogu_auto_light_status 1
      settings put global mogu_auto_warm_status 1
      echo "已開啟自動調光與自動色溫（原廠隱藏功能）。重新開機後生效。" ;;
    off)
      settings delete global mogu_auto_light_status >/dev/null
      settings delete global mogu_auto_warm_status >/dev/null
      echo "已關閉自動調光。重新開機後生效；亮度會回到下拉選單滑桿的值。" ;;
    *) die "用法：light auto on|off" ;;
  esac
}

FAST=/data/adb/service.d/momotune-fast.sh
CPU=/sys/devices/system/cpu/cpufreq/policy0
GPU=/sys/class/devfreq/fde60000.gpu
cmd_fast() {
  [ "$(id -u)" = 0 ] || die "翻頁加速需要 root：請用 su -c 執行"
  case "$1" in
    on)
      mkdir -p /data/adb/service.d
      cat > $FAST <<'EOS'
#!/system/bin/sh
# momotune 翻頁加速：CPU 最低 1104 MHz、GPU 最低 600 MHz。
# 這兩個頻率仍在最低電壓（825 mV）檔，不升壓；翻頁時不必等調速器升頻。
while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
# 原廠 init.rk30board.rc 在 boot_completed 時會把 scaling_min_freq 寫回 0，等它寫完再套用
sleep 15
echo 1104000 > /sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq
echo 600000000 > /sys/class/devfreq/fde60000.gpu/min_freq
EOS
      chmod 755 $FAST
      sh $FAST
      echo "已開啟翻頁加速（開機自動套用）：CPU≥$(($(cat $CPU/scaling_min_freq)/1000)) MHz、GPU≥$(($(cat $GPU/min_freq)/1000000)) MHz。" ;;
    off)
      rm -f $FAST
      echo 216000 > $CPU/scaling_min_freq
      echo 100000000 > $GPU/min_freq
      echo "已關閉翻頁加速，CPU／GPU 最低頻率回到原廠值。" ;;
    *) die "用法：fast on|off" ;;
  esac
}

cmd_full() {
  eink_set sys.eink.one_full_mode_timeline "$(( $(date +%s) % 100000 ))"
  echo "已要求全螢幕刷新一次"
}

# 彩色對比：Rockchip CFA 的 persist.vendor.rkcfa.contgain（原廠 64），每一格都重新讀取。
# SELinux 不讓 eink 服務（system_server）寫 vendor 屬性，所以要 root。
# 注意：不要碰 persist.vendor.rkcfa.decolor，設成 1 會把整個畫面變成黑白。
cmd_contrast() {
  [ "$(id -u)" = 0 ] || die "對比需要 root：請用 su -c 執行"
  case "$1" in
    default) resetprop -p --delete persist.vendor.rkcfa.contgain; echo "對比已還原原廠（64）" ;;
    *) { isnum "$1" && [ "$1" -ge 32 ] && [ "$1" -le 128 ]; } || die "用法：contrast <32-128>|default（原廠 64，作者實測 96 最好）"
       setprop persist.vendor.rkcfa.contgain "$1"; echo "對比已設為 $1（下一次畫面更新就套用，重開機保留）" ;;
  esac
}

cmd_reset() {
  settings delete global moan_eink_mode >/dev/null
  settings delete global mogu_auto_light_status >/dev/null
  settings delete global mogu_auto_warm_status >/dev/null
  eink_set persist.sys.mogu.color_saturation 80
  eink_set persist.sys.mogu.color_luminance 60
  eink_set persist.sys.mogu.color_depth 70
  if [ -f $STATE ]; then
    while read -r p d ds r f rs; do
      [ -n "$p" ] || continue
      content update --uri $U --bind app_dpi:i:$d --bind is_dpi_setting:i:$ds --bind refresh_mode:i:$r --bind refresh_frequency:i:$f --bind is_refresh_setting:i:$rs --where "$(pkg_where "$p")"
      if [ "$ds" = 1 ]; then service call package 201 s16 "$p" i32 $d >/dev/null; else service call package 201 s16 "$p" i32 -1 >/dev/null; fi
      echo "  還原 $p"
    done < $STATE
    rm -f $STATE
  fi
  echo "已還原：全域刷新、彩色參數、自動調光，以及 momotune 動過的 App（回到第一次修改前的值）"
}

cmd_help() {
  cat <<EOF
momotune $VERSION — momoBOOK 電子紙調校（不需要 root）

  status                              目前狀態
  mode quick|clear|default            全域刷新：快速（DU）／清楚（GC16）／原廠
  app <套件名> mode quick|clear|default  單一 App 的刷新模式
  app <套件名> dpi <160-480>|default   單一 App 的 DPI（原廠 300，小＝字小、一頁更多）
  app <套件名> ghost <1-1000>|default  單一 App 每 N 次局部刷新自動全刷一次（清殘影）
  color saturation|luminance|depth <0-100>   彩色參數（原廠 80／60／70）
  color default                       彩色參數還原
  full                                全螢幕刷新一次（清殘影）
  contrast <32-128>|default           彩色對比（需 root）：原廠 64，實測 96 文字較黑、畫面較銳利
  fast on|off                         翻頁加速（需 root）：CPU／GPU 最低頻率拉到同電壓上限，翻頁快約 30%
  light auto on|off                   原廠隱藏的自動調光＋自動色溫（依光感測器；重開機後生效）
  reset                               還原 momotune 改過的所有設定

第一次修改前會把原始設定備份到 $BACKUP
EOF
}

c=$1; [ $# -gt 0 ] && shift
case "$c" in
  status) cmd_status ;;
  mode) cmd_mode "$@" ;;
  app) cmd_app "$@" ;;
  color) cmd_color "$@" ;;
  full) cmd_full ;;
  light) cmd_light "$@" ;;
  fast) cmd_fast "$@" ;;
  contrast) cmd_contrast "$@" ;;
  reset) cmd_reset ;;
  ""|help|-h|--help) cmd_help ;;
  *) die "不認得的指令 $c（用 help 看說明）" ;;
esac
