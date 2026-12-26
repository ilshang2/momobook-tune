#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# 登入助手（android/hyread）併入後要守住的事：不連網、不寫 log、沒有除錯行為、不多一個桌面圖示。
cd "$(dirname "$0")/.." || exit 1
SRC=android/hyread/src/main
APP=android/app/src/main
bad=0
fail() { echo "失敗：$1"; bad=1; }

# 網路 API（字串裡的 "WebView" 是 HyRead 畫面的節點類別名稱，不算；android.net 只准用 Uri）
NET='java\.net|javax\.net|java\.nio\.channels|android\.webkit|android\.net\.[A-TV-Za-z]|okhttp|HttpURLConnection|HttpsURLConnection|URLConnection|(Server|Datagram|SSL|Local)?Socket(Channel|Factory)?[^A-Za-z]|[^A-Za-z]URL\(|WebView\(|loadUrl|DownloadManager|openConnection'
# 繞道：開外部程式、動態載入、反射
DYN='ProcessBuilder|getRuntime|DexClassLoader|PathClassLoader|Class\.forName'
# 會外洩或只該出現在開發版的東西
DBG='BuildConfig|[^A-Za-z]Log\.|android\.util\.Log|println|printStackTrace|DevCommandReceiver|DevProbe|RemoteCard|nosecure|ClipboardManager'
scan() { grep -rnE "$1" "$2"; }

[ -d "$SRC" ] && [ -n "$(find "$SRC" -name '*.kt')" ] || { echo "找不到登入助手的原始碼"; exit 1; }
scan "$NET" "$SRC/java" && fail "用到網路 API"
scan "$DYN" "$SRC/java" && fail "用到外部程式或動態載入"
scan "$DBG" "$SRC/java" && fail "有 log、剪貼簿或除錯行為"
[ -d android/hyread/src/debug ] && fail "不該有 debug 專用程式"
scan 'permission\.(INTERNET|ACCESS_|CHANGE_)' "$SRC/AndroidManifest.xml" && fail "模組宣告了網路權限"
grep -q 'category.LAUNCHER' "$SRC/AndroidManifest.xml" && fail "登入助手不該有桌面圖示"
[ "$(grep -v testImplementation android/hyread/build.gradle | grep -cE 'mplementation|[^A-Za-z]api ')" = 0 ] || fail "登入助手多了相依套件"

# momotune 只能經過 Host，碰不到帳密卡與紀錄
grep -rnE 'hyreadbatch\.' "$APP/java" | grep -vE 'hyreadbatch\.app\.Host|"io\.github\.ilshang2\.hyreadbatch\."' && fail "momotune 直接用到登入助手內部"
grep -q 'debuggable false' android/app/build.gradle || fail "發布的 APK 不可以是 debuggable"
grep -q 'hyread_batch.xml' "$APP/res/xml/backup_rules.xml" || fail "登入助手的紀錄沒有排除在系統備份外"

# 確認檢查本身抓得到
T=$(mktemp -d) || exit 1
trap 'rm -rf "$T"' EXIT
for s in 'import java.net.URL' 'val s = Socket("a", 1)' 'import android.net.ConnectivityManager' 'WebView(ctx)'; do
  echo "$s" > "$T/x.kt"
  scan "$NET" "$T" >/dev/null || fail "檢查抓不到：$s"
done
echo 'import android.net.Uri' > "$T/x.kt"
scan "$NET" "$T" >/dev/null && fail "誤判 android.net.Uri"

[ $bad = 0 ] && echo OK
exit $bad
