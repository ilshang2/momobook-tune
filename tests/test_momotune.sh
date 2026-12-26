#!/bin/sh
# momotune.sh 的測試：用假的 Android 指令模擬，不碰裝置。
# 用法：sh tests/test_momotune.sh        （MKSH=路徑 可改用 mksh 執行並做語法檢查）
# SPDX-License-Identifier: Apache-2.0
cd "$(dirname "$0")/.." || exit 1
SCRIPT=$PWD/momotune.sh
[ -n "$MKSH" ] || MKSH=$(command -v mksh 2>/dev/null)
RUNSH=${MKSH:-sh}
T=$(mktemp -d) || exit 1
trap 'rm -rf "$T"' EXIT
FAILED=0; N=0; K=0
SER=SN9876543210ABC; MAC=12:34:56:ab:cd:ef; IP=192.168.77.88; SSID=MyHomeWifi

pass() { N=$((N + 1)); }
fail() { N=$((N + 1)); FAILED=$((FAILED + 1)); echo "  ✗ [$CASE] $*"; }
eq() { if [ "$2" = "$3" ]; then pass; else fail "$1：應為「$3」，實際「$2」"; fi; }
has() { case "$2" in *"$3"*) pass ;; *) fail "$1：找不到「$3」於：$2" ;; esac; }
hasnt() { case "$2" in *"$3"*) fail "$1：不該出現「$3」" ;; *) pass ;; esac; }
rc() { eq "$1 結束碼" "$RC" "$2"; }

# ---- 假指令。資料：$W/table（套件 五個欄位）、$W/prop/<名>、$W/set/<名>、$W/dpi/<套件>
# 寫成函式、先載入再載入 momotune.sh：Git Bash 開子程序很慢，用執行檔會跑好幾分鐘。只用 sh 內建語法；
# 會用到一般變數名的函式本體放在 ( ) 裡，才不會改到 momotune.sh 的變數。
cat > "$T/fake.sh" <<'FAKE'
eat() { while read -r _e; do :; done; }       # 把標準輸入讀光，模擬 app_process 會吃掉迴圈的輸入
has_ro() { [ -f "$W/ro" ] || return 1; while read -r _e; do [ "$_e" = "$1" ] && return 0; done < "$W/ro"; return 1; }
rd() { if [ -f "$1" ]; then read -r _e < "$1"; echo "$_e"; else echo "$2"; fi; }
content() (
  eat; echo "content $*" >> "$W/log"
  op=$1; shift; proj=; pkg=; binds=
  while [ $# -gt 0 ]; do
    case "$1" in
      --projection) proj=$2; shift ;;
      --where) pkg=${2#*\'}; pkg=${pkg%\'*}; shift ;;
      --bind) binds="$binds $2"; shift ;;
    esac; shift
  done
  [ -f "$W/content_dead" ] && { echo "Error while accessing provider" >&2; return 0; }
  case "$op" in
    query)
      i=0; cut=$(rd "$W/cut" 999)
      while read -r package_name app_dpi is_dpi_setting refresh_mode refresh_frequency is_refresh_setting; do
        [ -z "$pkg" ] || [ "$pkg" = "$package_name" ] || continue
        case "$proj" in *app_dpi:is_dpi*) [ $i -lt $cut ] || break ;; esac
        o=; for q in $(IFS=:; echo $proj); do
          eval "v=\$$q"
          if [ -f "$W/reverse" ]; then o="$q=$v${o:+, }$o"; else o="$o${o:+, }$q=$v"; fi
        done
        echo "Row: $i $o"; i=$((i + 1))
      done < "$W/table"
      [ $i -gt 0 ] || echo "No result found." ;;
    update)
      has_ro "$pkg" && return 0
      while read -r package_name app_dpi is_dpi_setting refresh_mode refresh_frequency is_refresh_setting; do
        [ "$package_name" = "$pkg" ] && for b in $binds; do eval "${b%%:*}=${b##*:}"; done
        echo "$package_name $app_dpi $is_dpi_setting $refresh_mode $refresh_frequency $is_refresh_setting"
      done < "$W/table" > "$W/table.new"
      mv "$W/table.new" "$W/table" ;;
  esac
)
settings() {
  eat
  [ "$1" = get ] && { rd "$W/set/$3" null; return 0; }
  echo "settings $*" >> "$W/log"
  has_ro "$3" && return 0
  case "$1" in
    put) echo "$4" > "$W/set/$3" ;;
    delete) rm -f "$W/set/$3"; echo "Deleted 1 rows" ;;
  esac
}
getprop() { if [ -z "$1" ]; then for f in "$W"/prop/*; do echo "[${f##*/}]: [$(rd "$f")]"; done; else rd "$W/prop/$1" ""; fi; }
setprop() { echo "setprop $*" >> "$W/log"; echo "$2" > "$W/prop/$1"; }
resetprop() { echo "resetprop $*" >> "$W/log"; [ "$2" = --delete ] && rm -f "$W/prop/$3"; return 0; }
service() (
  eat
  [ "$3" = 203 ] || echo "service $*" >> "$W/log"
  case "$2 $3" in
    "eink 5") has_ro "$5" || echo "$7" > "$W/prop/$5"; echo "Result: Parcel(00000000    '....')" ;;
    "package 201") if [ "$7" = -1 ]; then rm -f "$W/dpi/$5"; else echo "$7" > "$W/dpi/$5"; fi; echo "Result: Parcel(00000000    '....')" ;;
    "package 203") v=$(rd "$W/dpi/$5" -1); if [ "$v" = -1 ]; then h=ffffffff; else h=$(printf %08x "$v"); fi
      echo "Result: Parcel(00000000 $h   '....,...')" ;;
  esac
)
id() { rd "$W/uid"; }
pm() (
  case "$*" in "list packages") f=pk_all ;; "list packages -d") f=pk_off ;; "list packages -3") f=pk_3 ;; *) echo "pm $*" >> "$W/log"; return ;; esac
  while read -r x; do echo "package:$x"; done < "$W/$f"
)
cmd() (
  echo "N activities found:"
  while read -r h; do echo "  Activity #0:"; echo "    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true"; echo "    $h"; done < "$W/homes"
)
dumpsys() {
  case "$1" in
    webviewupdate) echo "Current WebView Update Service state"; echo "  Current WebView package (name, version): (com.android.webview, 153.0.7680.120)" ;;
    sensorservice) echo "Sensor List:"
      echo "0x01) Light sensor | $SER | ver: 1 | type: android.sensor.light(5) | perm: n/a | $MAC"
      echo "0x02) Gsensor | x | ver: 1 | type: android.sensor.accelerometer(1) | perm: n/a" ;;
    *) echo "serial=$SER mac=$MAC ip=$IP ssid=$SSID" ;;
  esac
}
magisk() { echo "31.1:MAGISK:R (31100)"; }
am() { echo "am $*" >> "$W/log"; }
monkey() { echo "monkey $*" >> "$W/log"; }
su() { echo "su $*" >> "$W/log"; }
sync() { :; }
sleep() { :; }
FAKE

fresh() { # 乾淨的假裝置；每個案例有自己的目錄，才能同時跑
  CASE=$1
  W=$T/w.$CASE
  rm -rf "$W"; mkdir -p "$W/prop" "$W/set" "$W/dpi" "$W/old" "$W/fs/proc" "$W/fs/sys/power" \
    "$W/fs/sys/devices/system/cpu/cpufreq/policy0" "$W/fs/sys/class/devfreq/fde60000.gpu"
  echo 2000 > "$W/uid"; : > "$W/log"
  cat > "$W/table" <<'E'
com.hyread.reader.v3 -1 0 -1 -1 0
org.koreader.launcher 300 1 7 -1 0
com.duokan.reader 320 1 12 20 1
tw.a -1 0 -1 -1 0
E
  echo 300 > "$W/dpi/org.koreader.launcher"; echo 320 > "$W/dpi/com.duokan.reader"
  P=persist.sys.mogu.color_
  echo 75 > "$W/prop/${P}saturation"; echo 55 > "$W/prop/${P}luminance"; echo 65 > "$W/prop/${P}depth"
  echo MOMO_EPD108_A06_T111_V05 > "$W/prop/ro.fota.version"
  echo ME0701-C-N > "$W/prop/ro.product.model"; echo 11 > "$W/prop/ro.build.version.release"
  echo arm64-v8a > "$W/prop/ro.product.cpu.abilist"; echo _b > "$W/prop/ro.boot.slot_suffix"
  echo $SER > "$W/prop/ro.serialno"; echo $SER > "$W/prop/ro.boot.serialno"
  echo $MAC > "$W/prop/persist.wifi.mac"; echo $IP > "$W/prop/dhcp.wlan0.ipaddress"
  echo 1 > "$W/set/adb_enabled"
  printf 'MemTotal:        1980000 kB\nMemAvailable:     600000 kB\nSwapTotal:       1536000 kB\nSwapFree:        1024000 kB\n' > "$W/fs/proc/meminfo"
  echo 's2idle [deep]' > "$W/fs/sys/power/mem_sleep"
  echo 216000 > "$W/fs/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq"
  echo 100000000 > "$W/fs/sys/class/devfreq/fde60000.gpu/min_freq"
  printf '%s\n' com.abupdate.fota_demo_iot android.rockchip.update.service local.momobook.dashboard app.olauncher tw.momotune > "$W/pk_all"
  printf '%s\n' com.abupdate.fota_demo_iot > "$W/pk_off"
  printf '%s\n' local.momobook.dashboard app.olauncher tw.momotune > "$W/pk_3"
  echo local.momobook.dashboard/com.saranomy.nolauncher.MainActivity > "$W/homes"
  SDD=$W/sd
}
snap() { cat "$W/table"; for f in "$W"/prop/persist* "$W"/set/* "$W"/dpi/*; do [ -f "$f" ] && echo "${f##*/}=$(cat "$f")"; done; }
m() { OUT=$(F=$T/fake.sh S=$SCRIPT W=$W SER=$SER MAC=$MAC IP=$IP SSID=$SSID MOMOTUNE_SD=$SDD MOMOTUNE_OLD=$W/old MOMOTUNE_FS=$W/fs "$RUNSH" -c '. "$F"; . "$S"' momotune.sh "$@" 2>&1 </dev/null); RC=$?; }
row() { grep "^$1 " "$W/table"; }

echo "執行用的 shell：$RUNSH"
# 案例放在函式裡同時執行，結果各寫一個檔，最後再加總
run() { K=$((K + 1)); ( N=0; FAILED=0; "$1" > "$T/out.$K" 2>&1; echo "$N $FAILED" > "$T/res.$K" ) & }

t1() {
CASE=語法
for s in sh dash bash $MKSH; do command -v $s >/dev/null 2>&1 || continue; if $s -n "$SCRIPT"; then pass; else fail "$s -n"; fi; done
if grep -q "$(printf '\r')" "$SCRIPT"; then fail "有 CRLF"; else pass; fi
}

t2() {
fresh 基本寫入與還原; B=$(snap)
m app com.hyread.reader.v3 dpi 260; rc dpi 0; eq 列 "$(row com.hyread.reader.v3)" "com.hyread.reader.v3 260 1 -1 -1 0"
m app com.hyread.reader.v3 mode quick; m app com.hyread.reader.v3 ghost 10
eq 列 "$(row com.hyread.reader.v3)" "com.hyread.reader.v3 260 1 2 10 1"
m app com.duokan.reader mode default; m app com.duokan.reader dpi default; rc dpi預設 0
m color saturation 100; rc color 0; m mode quick; m light auto on; rc light 0
eq 原值只記第一次 "$(cat "$SDD/momotune-apps.txt")" "com.hyread.reader.v3 -1 0 -1 -1 0
com.duokan.reader 320 1 12 20 1"
m status; has status "$OUT" "app_dpi=260"; has status "$OUT" "快速（DU）"
m reset; rc reset 0; eq 完全回到修改前 "$(snap)" "$B"
if [ -e "$SDD/momotune-apps.txt" ]; then fail "STATE 應已移除"; else pass; fi
m reset; rc 再次reset 0; eq 可重複執行 "$(snap)" "$B"
}

t3() {
fresh 欄位順序; echo 1 > "$W/reverse"; B=$(snap)
m app com.duokan.reader mode clear; rc 倒序 0; eq 列 "$(row com.duokan.reader)" "com.duokan.reader 320 1 0 20 1"
m reset; rc reset 0; eq 還原 "$(snap)" "$B"
}

t4() {
fresh 參數範圍; B=$(snap)
for a in "color saturation 101" "color saturation 4294967297" "color depth 080" "color depth" "app tw.a dpi 159" "app tw.a dpi 99999999999" \
  "app tw.a ghost 0" "app tw.a mode x" "app tw.a foo 1" "app x'y dpi 200" "app no.such dpi 200" "mode x" "light auto x" "contrast 20" "contrast 80" "fast on" "health x" nosuch; do
  m $a; rc "$a" 1
done
eq 都沒改到 "$(snap)" "$B"
}

t5() {
fresh 備份中斷; B=$(snap); echo 2 > "$W/cut"
m mode quick; rc 列數不足 1; has 訊息 "$OUT" 備份不完整; eq 沒改 "$(snap)" "$B"
eq 不留備份 "$(ls "$SDD")" ""
rm "$W/cut"; mkdir -p "$SDD"; echo "# 上次中斷留下的半份" > "$SDD/momotune-backup.txt.tmp"
m mode quick; rc 重試 0; eq 完整 "$(tail -n 1 "$SDD/momotune-backup.txt")" "# 完"
eq 列數 "$(grep -c '^Row' "$SDD/momotune-backup.txt")" 4
if [ -e "$SDD/momotune-backup.txt.tmp" ]; then fail 殘留暫存檔; else pass; fi
fresh 設定表讀不到; : > "$W/content_dead"; B=$(snap); m mode quick; rc 讀不到 1; eq 沒改 "$(snap)" "$B"
}

t6() {
fresh 還原部分失敗; B=$(snap)
m app tw.a dpi 200; m app com.duokan.reader dpi 200; m color depth 10
printf 'tw.a\npersist.sys.mogu.color_depth\n' > "$W/ro"
m reset; rc 部分失敗 1; has 回報 "$OUT" "失敗　tw.a"; has 回報 "$OUT" "失敗　深度"; has 回報 "$OUT" "成功　com.duokan.reader"
eq 只留失敗的 "$(cat "$SDD/momotune-apps.txt")" "tw.a -1 0 -1 -1 0"
rm "$W/ro"; m reset; rc 重試 0; eq 還原 "$(snap)" "$B"
m app tw.a dpi 200; grep -v '^tw.a ' "$W/table" > "$W/t2"; mv "$W/t2" "$W/table"
m reset; rc App已移除 0; has 回報 "$OUT" "略過　tw.a"
}

t7() {
fresh 不寫回刷新4與多餘欄位; mkdir -p "$SDD"; echo 4 > "$W/set/moan_eink_mode"
m health; has 警告 "$OUT" "全域刷新是 4"
echo "tw.a 280 1 4 5 1 1 0" > "$SDD/momotune-apps.txt"; echo moan_eink_mode=4 > "$SDD/momotune-backup.txt"
m reset; rc reset 0; eq 列 "$(row tw.a)" "tw.a 280 1 -1 5 1"; eq 全域 "$(ls "$W/set" | grep -c moan)" 0
fresh 沒有備份; echo 1 > "$W/prop/${P}saturation"; m reset; rc reset 0
eq 用出廠值 "$(cat "$W/prop/${P}saturation" "$W/prop/${P}luminance" "$W/prop/${P}depth" | tr '\n' ' ')" "80 60 70 "
}

t8() {
fresh 舊格式升級
cat > "$W/old/momotune-backup.txt" <<E
# momotune 0.3.0 第一次修改前的狀態
${P}saturation=77
${P}luminance=66
${P}depth=55
moan_eink_mode=0
Row: 0 package_name=tw.a, app_dpi=-1, is_dpi_setting=0, refresh_mode=-1, is_refresh_setting=0
E
echo "tw.a 280 1 -1 5 1" > "$W/old/momotune-apps.txt"; cp "$W/old/momotune-backup.txt" "$W/ref"
m health; hasnt 唯讀不搬 "$(ls "$W")" sd; has 看得到舊紀錄 "$OUT" "app tw.a"
m app com.hyread.reader.v3 dpi 250; rc 寫入 0
eq 備份原樣沿用 "$(cat "$SDD/momotune-backup.txt")" "$(cat "$W/ref")"
eq 舊原值保留 "$(head -n 1 "$SDD/momotune-apps.txt")" "tw.a 280 1 -1 5 1"
eq 舊檔改名 "$(ls "$W/old" | tr '\n' ' ')" "momotune-apps.txt.migrated momotune-backup.txt.migrated "
printf 'tw.a 1 1 1 1 1\ncom.duokan.reader 320 1 12 20 1\n' > "$W/old/momotune-apps.txt"
m app tw.a ghost 9; eq 合併時先記的優先 "$(cat "$SDD/momotune-apps.txt")" "tw.a 280 1 -1 5 1
com.hyread.reader.v3 -1 0 -1 -1 0
com.duokan.reader 320 1 12 20 1"
m reset; rc reset 0; eq 舊原值 "$(row tw.a)" "tw.a 280 1 -1 5 1"
eq 彩色用備份 "$(cat "$W/prop/${P}saturation")" 77; eq 全域用備份 "$(cat "$W/set/moan_eink_mode")" 0
}

t9() {
fresh sdcard不能寫; echo x > "$W/sd"
m app tw.a dpi 200; rc 退回 0; has 提示 "$OUT" "不能寫"; eq 紀錄 "$(cat "$W/old/momotune-apps.txt")" "tw.a -1 0 -1 -1 0"
m reset; rc reset 0; eq 還原 "$(row tw.a)" "tw.a -1 0 -1 -1 0"
}

t10() {
fresh root項目; echo 0 > "$W/uid"
m contrast 80; rc contrast 0; m fast on; rc fast 0
F=$W/fs/data/adb/service.d/momotune-fast.sh; eq 腳本 "$(head -n 1 "$F")" "#!/system/bin/sh"
echo 2000 > "$W/uid"; m reset; rc 沒有root 1; has 提示 "$OUT" "su -c"; has 提示 "$OUT" 彩色對比; has 提示 "$OUT" 翻頁加速
echo 0 > "$W/uid"; m reset; rc root還原 0
if [ -e "$F" ] || [ -e "$W/prop/persist.vendor.rkcfa.contgain" ]; then fail 沒還原; else pass; fi
eq CPU "$(cat "$W/fs/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq")" 216000
echo 96 > "$W/prop/persist.vendor.rkcfa.contgain"; rm -rf "$SDD"
m contrast 80; m reset; eq 對比回到修改前 "$(cat "$W/prop/persist.vendor.rkcfa.contgain")" 96
}

t11() {
fresh 匯出匯入; B=$(snap)
m app com.hyread.reader.v3 dpi 260; m app com.hyread.reader.v3 mode quick; m app tw.a ghost 8; m color depth 90; m mode clear; m light auto on
A=$(snap); m export "$W/my.txt"; rc export 0
m export; rc 預設位置 0; eq 預設檔名 "$(ls "$SDD" | grep -c '^settings-.*txt$')" 1
hasnt 不洩漏 "$(cat "$W/my.txt")" $SER
echo 重要 > "$W/other"; m export "$W/other"; rc 不覆蓋別的檔 1
m reset; eq 還原 "$(snap)" "$B"
sed 's/$/\r/' "$W/my.txt" > "$W/crlf.txt"
: > "$W/log"; m import "$W/crlf.txt"; rc import 0; eq 匯入後相同 "$(snap)" "$A"
hasnt 匯入不開App "$(cat "$W/log")" monkey
has 匯入前記原值 "$(cat "$SDD/momotune-apps.txt")" "com.hyread.reader.v3 -1 0 -1 -1 0"
m reset; eq 可還原 "$(snap)" "$B"
}

t12() {
fresh 匯入壞檔; B=$(snap)
echo "rm -rf /" > "$W/bad"; m import "$W/bad"; rc 不是設定檔 1; eq 沒改 "$(snap)" "$B"; eq 沒備份 "$(ls "$W" | grep -c '^sd$')" 0
printf '# momotune-settings v2\nmode quick\n' > "$W/bad"; m import "$W/bad"; rc 新版格式 1; eq 沒改 "$(snap)" "$B"
cat > "$W/bad" <<'E'
# momotune-settings v1
color saturation 500
color depth 42
refresh_type 4
reset
mode quick; reboot
app tw.a dpi 200
app tw.a dpi $(reboot)
app ../x dpi 200
app no.such dpi 200
* * *
contrast 80
E
printf 'mode clear' >> "$W/bad"
m import "$W/bad"; rc 部分套用 1; has 壞行 "$OUT" "第 2 行"; has 壞行 "$OUT" "第 4 行"; has root "$OUT" "contrast 80（需要 root）"
eq 合法的有套用 "$(cat "$W/prop/${P}depth") $(row tw.a) $(cat "$W/set/moan_eink_mode")" "42 tw.a 200 1 -1 -1 0 0"
eq 壞值沒進去 "$(cat "$W/prop/${P}saturation")" 75
has 統計 "$OUT" "套用 3 項、沒有套用 2 項、不合法 7 行"
m reset; rc reset 0; eq 還原 "$(snap)" "$B"
m import; rc 沒給檔案 1; m import "$W/none"; rc 檔案不存在 1
}

t13() {
fresh 韌體提醒; echo MOMO_EPD108_A06_T114_V06 > "$W/prop/ro.fota.version"
m mode quick; rc 不阻擋 0; has 提醒 "$OUT" 未驗證; eq 有寫入 "$(cat "$W/set/moan_eink_mode")" 2
fresh 韌體已測; m mode quick; hasnt 不提醒 "$OUT" 未驗證
}

t14() {
fresh 健康報告; m app tw.a dpi 200
echo app.olauncher/.MainActivity >> "$W/homes"; echo com.android.settings/.FallbackHome >> "$W/homes"
echo 5555 > "$W/prop/service.adb.tcp.port"; echo "x $SER" > "$W/prop/ro.product.model"
rm "$W/prop/ro.boot.slot_suffix"
B=$(snap; ls -R "$W/sd" "$W/fs" "$W/old"); : > "$W/log"
m health; rc health 0; H=$OUT; m health --json; rc json 0; J=$OUT
eq 零寫入 "$(snap; ls -R "$W/sd" "$W/fs" "$W/old")" "$B"; eq 沒有寫入指令 "$(grep -v '^content query' "$W/log")" ""
for x in $SER $MAC $IP $SSID; do hasnt 文字不洩漏 "$H" $x; hasnt JSON不洩漏 "$J" $x; done
has 槽位 "$H" "目前槽位：未知"; has 桌面 "$H" "其中第三方桌面：2"; has 桌面 "$H" "同時啟用 2 個第三方桌面"
has 需要root "$H" "狀態回報腳本屬於：未知（需要 root）"; has WebView "$H" "WebView 版本：153.0.7680.120"
has OTA "$H" "OTA（com.abupdate.fota_demo_iot）：已停用"; has OTA "$H" "OTA 還開著"; has 感測器 "$H" "  light"
has 改動 "$H" "app tw.a：-1 0 -1 -1 0 → 200 1 -1 -1 0"; has ZRAM "$H" "ZRAM 已用（MB）：500"; has Magisk "$H" "Magisk：31.1"
has json "$J" '"slot": null'; has json "$J" '"home_third_party": 2'; has json "$J" '"ha_dir_owner"'; has json "$J" '"needs_root": ["ha_dir_owner"'
PY=$(command -v python3 || command -v python)
if [ -n "$PY" ]; then if printf '%s' "$J" | "$PY" -I -c 'import json,sys; json.loads(sys.stdin.buffer.read().decode("utf-8"))'; then pass; else fail "JSON 格式錯誤"; fi; fi
echo 0 > "$W/uid"; mkdir -p "$W/fs/data/adb/momobook-ha" "$W/fs/data/adb/service.d" "$W/fs/data/system/devices/keylayout"
echo 'PKG=local.momobook.dashboard' > "$W/fs/data/adb/momobook-ha/ha-report.sh"; : > "$W/fs/data/system/devices/keylayout/gpio-keys.kl"
: > "$W/fs/data/adb/service.d/momo-keys.sh"; echo SECRET-TOKEN > "$W/fs/data/adb/momobook-ha/token"
m health; has 擁有者 "$OUT" "狀態回報腳本屬於：molauncher"; has 按鍵 "$OUT" "音量鍵對應檔屬於：molauncher"; hasnt 權杖 "$OUT" SECRET
fresh 健康報告全缺; rm -rf "$W/prop"/* "$W/set"/* "$W/fs"/*; : > "$W/content_dead"; : > "$W/pk_all"; : > "$W/homes"
m health --json; rc 全缺 0; if [ -n "$PY" ]; then printf '%s' "$OUT" | "$PY" -I -c 'import json,sys; d=json.loads(sys.stdin.buffer.read().decode("utf-8")); assert d["firmware"] is None and d["table_exists"] is False' && pass || fail JSON; fi
m health; has 未知 "$OUT" "韌體：未知"
}

for t in t1 t2 t3 t4 t5 t6 t7 t8 t9 t10 t11 t12 t13 t14; do run $t; done
wait
i=0
while [ $i -lt $K ]; do
  i=$((i + 1)); cat "$T/out.$i"
  read -r a b < "$T/res.$i" || { a=0; b=1; echo "  ✗ 案例 t$i 沒有跑完"; }
  N=$((N + a)); FAILED=$((FAILED + b))
done
echo "$N 項檢查，$FAILED 項失敗"
[ $FAILED = 0 ]
