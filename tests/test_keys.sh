#!/usr/bin/env bash
# 音量鍵翻頁：方向、auto 判斷、長按切換、實驗的觸控事件、assets 副本一致
cd "$(dirname "$0")/.." || exit 1
. tests/lib_keys.sh

for n in keys/momotune-keys.sh keys/momotune-keys.conf keys/gpio-keys.kl gesture/momotune-gesture.sh gesture/momotune-gesture.conf; do
  cmp "$n" "android/app/src/main/assets/${n##*/}" || fail "assets 副本跟 $n 不一致"
done
grep -l $'\r' keys/* gesture/* android/app/src/main/assets/*.sh && fail "有 CRLF"

# 裝置上 App 啟動時是 mksh、開機時是 busybox ash；有 mksh 時用 TEST_SHELLS="dash mksh" 一起測
for SH in ${TEST_SHELLS:-dash}; do
command -v "$SH" >/dev/null || SH=sh
rm -f "$CONF"; rm -rf "$R/data/data"
boot
play VOLUMEDOWN 90 com.readmoo.mooreader.v2; expect "input tap 1180 840" "下一頁"
play VOLUMEUP 90 com.readmoo.mooreader.v2; expect "input tap 84 840" "上一頁"

printf 'com.readmoo.mooreader.v2=reverse\r\n' > "$CONF"
play VOLUMEDOWN 90 com.readmoo.mooreader.v2; expect "input tap 84 840" "reverse（CRLF 設定檔）"

play VOLUMEDOWN 90 com.android.settings; expect "input keyevent KEYCODE_VOLUME_DOWN" "其他 App 調音量"
echo com.kobobooks.android=reverse >> "$CONF"
play VOLUMEUP 90 com.kobobooks.android; expect "input tap 1180 840" "conf 自己加的 App"

echo org.koreader.launcher=reverse >> "$CONF"
play VOLUMEDOWN 2000 org.koreader.launcher; expect "input keyevent KEYCODE_PAGE_DOWN" "KOReader 不反轉、長按不切換"

# 長按：不翻頁、改設定、全刷一次；其他行與註解保留
cp keys/momotune-keys.conf "$CONF"
play VOLUMEDOWN 900 tw.ebookservice.voler
grep -q '^service call eink 5 s16 sys.eink.one_full_mode_timeline s16 [0-9]*$' "$T/calls" && [ "$(wc -l < "$T/calls")" = 1 ] || fail "長按應該只全刷一次"
grep -qx tw.ebookservice.voler=reverse "$CONF" && ! grep -qx tw.ebookservice.voler=normal "$CONF" && grep -qx fast_tap=0 "$CONF" && grep -q '^# 音量鍵' "$CONF" || fail "長按後設定檔不對"
play VOLUMEDOWN 90 tw.ebookservice.voler; expect "input tap 84 840" "長按後方向反轉"

# auto：HyRead 的 OPF
H=$R/data/data/com.hyread.reader.v3; B=$H/files/HyReader3/lib/acct
mkbook() { mkdir -p "$B/$1_EPUB/META-INF" "$B/$1_EPUB/OPS"; printf '<container>\n<rootfile\n full-path="OPS/a.opf" media-type="x"/>' > "$B/$1_EPUB/META-INF/container.xml"; echo "<spine toc=\"n\" $2>" > "$B/$1_EPUB/OPS/a.opf"; }
mkbook 11 'page-progression-direction="rtl"'; mkbook 22 'page-progression-direction="ltr"'
mkdir -p "$H/shared_prefs"
echo "<string name=\"LastReadCover\">$B/11_EPUB/HYWEB/Cover/sleepCover.jpg</string>" > "$H/shared_prefs/HIBERNATE_PIC.xml"
play VOLUMEDOWN 90 com.hyread.reader.v3; expect "input tap 84 840" "auto 直排書"
touch -d '+5 seconds' "$H/shared_prefs/EPUB_SETTING_22.xml"
play VOLUMEDOWN 90 com.hyread.reader.v3; expect "input tap 1180 840" "auto 較新的那本是橫排"
mv "$H/shared_prefs/EPUB_SETTING_22.xml" "$H/shared_prefs/EPUB_SETTING_99.xml"
play VOLUMEDOWN 90 com.hyread.reader.v3; expect "input tap 1180 840" "auto 找不到書當 normal"

# 實驗 fast_tap：裝置資訊符合才寫觸控事件，否則退回 input tap
echo fast_tap=1 >> "$CONF"; echo com.readmoo.mooreader.v2=normal >> "$CONF"
cat > "$T/axes" <<'X'
    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0
                ABS_MT_TOUCH_MAJOR    : value 0, min 0, max 255, fuzz 0, flat 0, resolution 0
                ABS_MT_POSITION_X     : value 0, min 0, max 1263, fuzz 0, flat 0, resolution 0
                ABS_MT_POSITION_Y     : value 0, min 0, max 1679, fuzz 0, flat 0, resolution 0
                ABS_MT_TRACKING_ID    : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
X
play VOLUMEDOWN 90 com.readmoo.mooreader.v2
expect $'send 3 47 9\nsend 3 57 60000\nsend 3 53 1180\nsend 3 54 840\nsend 3 48 6\nsend 1 330 1\nsend 0 0 0\nsend 3 47 9\nsend 3 57 4294967295\nsend 1 330 0\nsend 0 0 0' "fast_tap"
echo 1 > "$T/rot"; play VOLUMEDOWN 90 com.readmoo.mooreader.v2; expect "input tap 1180 840" "旋轉時退回 input tap"; echo 0 > "$T/rot"
touch "$T/sendfail"; play VOLUMEDOWN 90 com.readmoo.mooreader.v2; expect $'send 3 47 9\ninput tap 1180 840' "寫入失敗退回 input tap"; rm "$T/sendfail"
halt; : > "$T/axes"; boot; play VOLUMEDOWN 90 com.readmoo.mooreader.v2; expect "input tap 1180 840" "查不到裝置資訊退回 input tap"
halt
done
pid=
echo OK
