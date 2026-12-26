#!/usr/bin/env bash
# 安裝腳本 momotune-feature.sh：開關、衝突時拒絕、失敗時回復原狀、待機儀表板的管理者判斷
cd "$(dirname "$0")/.." || exit 1
T=$(mktemp -d) || exit 1
export T MOMOTUNE_ROOT=$T/r
R=$MOMOTUNE_ROOT A=$PWD/android/app/src/main/assets
trap 'rm -rf "${T:?}"' EXIT
fail() { echo "失敗：$*（輸出：$out）"; exit 1; }
SD=$R/data/adb/service.d KL=$R/data/system/devices/keylayout/gpio-keys.kl DRV=$R/sys/bus/platform/drivers/gpio-keys
GM=$R/sys/devices/platform/fe5a0000.i2c/i2c-1/1-0038/fts_gesture_mode HA=$R/data/adb/momobook-ha
mkdir -p "$T/bin" "$SD" "$DRV" "${GM%/*}" "$R/dev" "$HA"
touch "$DRV/gpio-keys" "$DRV/bind" "$DRV/unbind"; echo 0 > "$GM"; echo none > "$T/bad"
fake() { cat > "$T/bin/$1"; chmod +x "$T/bin/$1"; }
for c in chown pkill sleep; do printf '#!/bin/sh\nexit 0\n' | fake $c; done
# $T/bad 的內容決定哪一步要失敗
printf '#!/bin/sh\nread -r b < $T/bad; [ $b != restorecon ]\n' | fake restorecon
printf '#!/bin/sh\nread -r b < $T/bad; [ $b = kl ] || echo "KeyLayoutFile: /data/system/devices/keylayout/gpio-keys.kl"\n' | fake dumpsys
printf '#!/bin/sh\nread -r p < $T/prop; echo $p\n' | fake getprop
printf '#!/bin/sh\necho > $T/prop\n' | fake resetprop
echo > "$T/prop"
# 代替真的常駐腳本：只留下編號（借用測試自己的，一定活著）
cat <<'X' | sed "s/PID/$$/" | fake nohup
#!/bin/sh
read -r b < $T/bad; [ $b = start ] && exit
n=${2##*/}; n=${n%.sh}
mkdir -p "$MOMOTUNE_ROOT/dev/.$n"; echo PID > "$MOMOTUNE_ROOT/dev/.$n/pid"
X
# start 裡的「sleep 2」要真的等一下，讓假的 nohup 寫完
printf '#!/bin/sh\n[ "$1" = 2 ] && exec /usr/bin/sleep ${START_WAIT:-1}\nexit 0\n' | fake sleep
export PATH=$T/bin:$PATH
run() { out=$(sh "$A/momotune-feature.sh" "$@" 2>&1); }
clean() { [ ! -e "$SD/momotune-keys.sh" ] && [ ! -e "$KL" ] && [ ! -e "$R/dev/.momotune-bak" ] || fail "$1：沒有回復原狀"; }

for f in restorecon kl start; do
  echo $f > "$T/bad"; run keys on && fail "$f 應該失敗"
  case "$out" in *已回復原狀*) ;; *) fail "$f 沒有說明原因" ;; esac
  clean $f
done
echo none > "$T/bad"
mv "$DRV/gpio-keys" "$T/k"; run keys on && fail "綁定失敗應該回報"; clean 綁定; mv "$T/k" "$DRV/gpio-keys"

run keys on || fail "開啟"
cmp "$SD/momotune-keys.sh" "$A/momotune-keys.sh" && cmp "$KL" "$A/gpio-keys.kl" && [ -f "$R/data/adb/momotune-keys.conf" ] || fail "檔案沒有裝好"
echo mine=normal > "$R/data/adb/momotune-keys.conf"
run keys on || fail "重複開啟"
grep -q mine "$R/data/adb/momotune-keys.conf" || fail "設定檔被蓋掉"
# 自己的舊版升級失敗時，放回舊版
echo '# MOMOTUNE-KEYS 1' > "$SD/momotune-keys.sh"; echo kl > "$T/bad"; run keys on && fail "應該失敗"; echo none > "$T/bad"
grep -qx '# MOMOTUNE-KEYS 1' "$SD/momotune-keys.sh" && [ -f "$KL" ] || fail "舊版沒有放回去"
run keys off || fail "關閉"; clean 關閉
run keys off || fail "重複關閉"

echo 'getevent gpio-keys' > "$SD/momo-keys.sh"; run keys on && fail "有 molauncher 的腳本應該拒絕"
case "$out" in *molauncher*) ;; *) fail "沒有說是誰" ;; esac
clean 衝突; mv "$SD/momo-keys.sh" "$T/done1"
echo 'key 114 F5' > "$KL"; run keys on && fail "對應檔不同應該拒絕"; run keys off || fail "關閉不該碰別人的對應檔"
grep -q F5 "$KL" || fail "別人的對應檔被動到"; mv "$KL" "$T/done2"
echo '# 別人改過的' > "$SD/momotune-keys.sh"; run keys on && fail "同名但不是自己的應該拒絕"; run keys off && fail "同名但不是自己的不該移除"
[ -f "$SD/momotune-keys.sh" ] || fail "別人的腳本被刪"; mv "$SD/momotune-keys.sh" "$T/done3"

run gesture on || fail "手勢開啟"; [ -f "$SD/momotune-gesture.sh" ] || fail "手勢沒裝"
echo 1 > "$GM"; run gesture off || fail "手勢關閉"; [ "$(cat "$GM")" = 0 ] && [ ! -e "$SD/momotune-gesture.sh" ] || fail "手勢沒關乾淨"
echo 'echo 1 > fts_gesture_mode' > "$SD/momo-gesture.sh"; run gesture on && fail "手勢衝突應該拒絕"; mv "$SD/momo-gesture.sh" "$T/done4"

run dash 30 && fail "沒裝回報腳本應該失敗"; run dash -1 || fail "沒裝也能關"
cp ha/ha-report.sh "$HA/ha-report.sh"; run dash 30 || fail "dash 開"; [ "$(cat "$HA/dash")" = 30 ] || fail "dash 內容"
echo x > "$T/prop"; run dash -1 || fail "dash 關"; [ ! -e "$HA/dash" ] && [ -z "$(cat "$T/prop")" ] || fail "dash 沒關乾淨"
echo 'am broadcast -n "$PKG/com.saranomy.nolauncher.HaCardWidget"' > "$HA/ha-report.sh"; run dash 5 && fail "別人的應該拒絕"
case "$out" in *molauncher*由它管理*) ;; *) fail "沒有說由誰管理" ;; esac
[ ! -e "$HA/dash" ] || fail "不該寫入"
run dash 'x;y' && fail "分鐘數要檢查"
echo OK
