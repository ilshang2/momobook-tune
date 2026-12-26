# ha/ha-report.sh 測試共用：載入函式、把 Android 指令換成假函式。由 tests/test_ha_*.sh 載入，不單獨執行。
# 不碰裝置與真的 HA。Git Bash 開子程序很慢，所以測試拆成幾支，並盡量少用 $( )。
export TZ=Asia/Taipei
W=$(mktemp -d) || exit 1
trap 'rm -rf "${W:?}"' EXIT
mkdir -p $W/d $W/app $W/data $W/sd/koreader $W/batt $W/mogu
MOMO_D=$W/d MOMO_APP=$W/app MOMO_DATA=$W/data MOMO_SD=$W/sd MOMO_BATT=$W/batt MOMO_WALL=$W/mogu/dash.png MOMO_UPTIME=$W/uptime
SOURCE_ONLY=1; INTERVAL=""
. ha/ha-report.sh

fail=0; count=0
is() { count=$((count + 1)); if [ "$2" != "$3" ]; then fail=$((fail + 1)); echo "✗ $1：預期「$3」，得到「$2」"; fi; }
has() { count=$((count + 1)); case "$2" in *"$3"*) ;; *) fail=$((fail + 1)); echo "✗ $1：「$2」裡沒有「$3」" ;; esac; }
hasnt() { count=$((count + 1)); case "$2" in *"$3"*) fail=$((fail + 1)); echo "✗ $1：「$2」裡不該有「$3」" ;; esac; }

# ── 假裝置 ──
WAKE=Awake; IDLE_AGO=1000; WAKE_AGO=900000; FG=com.hyread.reader.v3
sleep() { :; }
chown() { :; }
getprop() { echo $W/mogu/dash.png; }
setprop() { :; }
dumpsys() {
  echo "$1" >> $W/dumpsys.log
  case "$1" in
    power) echo "  mWakefulness=$WAKE"; echo "  mWakefulnessChanging=false"
           echo "  mLastWakeTime=4000000000 ($WAKE_AGO ms ago)"; echo "  mLastUserActivityTime=4000000001 ($IDLE_AGO ms ago)"
           echo "  mLastUserActivityTimeNoChangeLights=5 (99999999 ms ago)" ;;
    activity) echo "    mResumedActivity: ActivityRecord{abc u0 $FG/.Main t12}" ;;
  esac
}
input() { echo "$2" >> $W/input.log; [ "$2" = KEYCODE_WAKEUP ] && WAKE=$AFTER; return 0; }
PNG=0
am() { echo "$*" >> $W/am.log; [ $PNG = 0 ] || { echo "圖$PNG" > $W/app/s.tmp; mv $W/app/s.tmp $W/app/standby.png; }; }
UPT=100000; echo "$UPT.00 5.00" > $W/uptime
pass() { UPT=$((UPT + $1)); echo "$UPT.12 5.00" > $W/uptime; }
today() { rd $D/read/$1; echo "${REPLY:-0}"; }
echo 80 > $W/batt/capacity; echo Discharging > $W/batt/status; echo 253 > $W/batt/temp; echo 3900000 > $W/batt/voltage_now

finish() { echo "$1：$count 項，$fail 項失敗"; [ $fail = 0 ]; }
