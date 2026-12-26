# 閱讀 App 相容表

<!-- 由 tools/compat_md.py 從 android/app/src/main/assets/compat.json 產生，請改 json，不要直接改這份。 -->

對象：momoBOOK 7 吋（Android 11，API 30）。最後查證：2026-12-26。App 的「系統健康」頁用同一份資料比對已安裝的版本。
momotune 只提醒，不下載、也不降版。

狀態：**實測**＝本專案在實機用過；**他人回報**＝其他改機者的公開紀錄；**僅文件**＝只查過官方或商店頁，不代表能用。「未知」就是沒查到，不要當成沒問題。

| App | 套件名 | 最低 Android | 商店版本 | 已知可用版本 | 狀態 |
|---|---|---|---|---|---|
| HyRead 3 | `com.hyread.reader.v3` | 7.0 | 3.2.5 | 未知 | 實測 |
| 台灣雲端書庫 | `tw.ebookservice.voler` | 8.0 | 5.4.1 | 未知 | 實測 |
| iLib Reader（國資圖） | `tw.edu.nlpi.reader` | 7.0 | 2.0.20 | 未知 | 實測 |
| 讀墨 Readmoo | `com.readmoo.mooreader.v2` | 8.0 | 2.45.5 | 未知 | 實測 |
| Rakuten Kobo | `com.kobobooks.android` | 10 | 未知 | 未知 | 他人回報 |
| 博客來電子書 | `tw.com.books.android.ebook` | 10 | 2.7.18 | 未知 | 他人回報 |
| BOOK☆WALKER 台灣漫讀 | `tw.com.bookwalker` | 10 | 2.9.6 | 未知 | 僅文件 |
| Hami Book（Hami 書城） | `com.she.eReader` | 10 | 6.2.3.202611250929 | 未知 | 僅文件 |
| Amazon Kindle | `com.amazon.kindle` | 10 | 未知 | 未知 | 他人回報 |
| Libby | `com.overdrive.mobile.android.libby` | 7.1 | 9.6.0 | 未知 | 僅文件 |
| Pubu 飽讀電子書 | `com.nuazure.bookbuffet` | 5.0 | 6.9.02.261110_PRO_P | 未知 | 僅文件 |
| KOReader | `org.koreader.launcher` | 4.3 | 2026.07.1 | 2026.07.1 | 實測 |
| Readest | `com.bilingify.readest` | 8.0 | 0.12.26 | 0.12.26 | 他人回報 |
| Mihon | `app.mihon` | 8.0 | 0.21.3 | 未知 | 僅文件 |
| EinkBro 瀏覽器 | `info.plateaukao.einkbro` | 7.0 | 16.8.0 | 未知 | 他人回報 |
| Cromite 瀏覽器 | `org.cromite.cromite` | 10 | 153.0.8010.37 | 153 | 實測 |

## 已知問題、備註與來源

### HyRead 3

- **問題**：用 Cromite 153 WebView 看繪本會閃退（懸空指標檢查）。**解法**：只對 HyRead 關掉該檢查，見 FINDINGS 第 16 節；另有人回報改用 LineageOS 的 Chromium WebView 159。
- **問題**：用 Aurora 安裝或更新後介面變英文。**解法**：補裝同版本的 split_config.zh.apk，見 FINDINGS 第 9 節。
- 備註：內建音量鍵翻頁。閃退修正前後的 App 版本沒有記錄，所以已知可用版本留空。
- 來源：<https://play.google.com/store/apps/details?id=com.hyread.reader.v3>（2026-12-26）、<https://github.com/ilshang2/momobook-tune/blob/main/docs/FINDINGS.md>（2026-12-26）、<https://github.com/YCH81/momobook-autokit/blob/main/docs/%E9%80%90%E6%AD%A5%E8%AA%AA%E6%98%8E.md>（2026-12-26）

### 台灣雲端書庫

- **問題**：用 Aurora 安裝後介面是英文。**解法**：補裝同版本的中文語言包，見 FINDINGS 第 9 節。
- 來源：<https://play.google.com/store/apps/details?id=tw.ebookservice.voler>（2026-12-26）、<https://github.com/ilshang2/momobook-tune/blob/main/docs/FINDINGS.md>（2026-12-26）

### iLib Reader（國資圖）

- 已知問題：沒有查到（未知）。
- 備註：沒有發現內建的音量鍵翻頁。
- 來源：<https://play.google.com/store/apps/details?id=tw.edu.nlpi.reader>（2026-12-26）、<https://github.com/ilshang2/momobook-tune/blob/main/docs/FINDINGS.md>（2026-12-26）

### 讀墨 Readmoo

- **問題**：沒有 Google 服務時 Passkey 不能用，登入停在「登入沒有完成」。**解法**：改用 Email 驗證碼；先執行 pm set-app-link com.readmoo.mooreader.v2 always，再到 Cromite 隱私權設定允許把網址交給外部 App，見 GUIDE 8.4。
- 來源：<https://play.google.com/store/apps/details?id=com.readmoo.mooreader.v2>（2026-12-26）、<https://github.com/ilshang2/momobook-tune/blob/main/docs/GUIDE.md>（2026-12-26）

### Rakuten Kobo

- **問題**：卡在紅色啟動畫面，或登入頁空白。**解法**：回報者判斷是 Wi-Fi 的 IPv6 失效：Wi-Fi 關掉再開，強制關閉 Kobo 後重開。
- **問題**：有人回報會檢查 Google Play 服務。**解法**：該回報者改裝 microG；本專案沒有測過。
- 備註：商店頁不顯示單一版本號（因裝置而異）。
- 來源：<https://play.google.com/store/apps/details?id=com.kobobooks.android>（2026-12-26）、<https://help.kobo.com/hc/en-us/articles/360017707914-Get-the-Kobo-Books-app>（2026-12-26）、<https://github.com/YCH81/momobook-autokit/blob/main/docs/%E9%80%90%E6%AD%A5%E8%AA%AA%E6%98%8E.md>（2026-12-26）

### 博客來電子書

- **問題**：已 root 的裝置顯示「作業系統保護不當或被破解」而不能使用。**解法**：這是博客來的內容保護政策，沒有解法；請在沒改機的裝置看。官方說明也建議刷過機的裝置改用別台。
- 來源：<https://play.google.com/store/apps/details?id=tw.com.books.android.ebook>（2026-12-26）、<https://www.books.com.tw/web/sys_qalist/qa_1_80>（2026-12-26）、<https://github.com/bjo4/momobook-open-system-skill>（2026-12-26）

### BOOK☆WALKER 台灣漫讀

- 已知問題：沒有查到（未知）。
- 備註：沒有找到 momoBOOK 的使用回報。
- 來源：<https://play.google.com/store/apps/details?id=tw.com.bookwalker>（2026-12-26）

### Hami Book（Hami 書城）

- 已知問題：沒有查到（未知）。
- 備註：第三方改機腳本把它列為建議安裝，但沒有寫實際使用結果。
- 來源：<https://play.google.com/store/apps/details?id=com.she.eReader>（2026-12-26）、<https://support.hamibook.com.tw/hamibookapp>（2026-12-26）、<https://github.com/q0821/momobook-v05-open>（2026-12-26）

### Amazon Kindle

- 已知問題：沒有查到（未知）。
- 備註：最低版本依 Amazon 說明頁；商店頁不顯示單一版本號（因裝置而異）。有人在 momoBOOK 安裝並替換繁中字型，沒有寫 App 版本。
- 來源：<https://play.google.com/store/apps/details?id=com.amazon.kindle>（2026-12-26）、<https://digprjsurvey.amazon.com/csad/help/node/G4EK5XQ6BCSPSV44>（2026-12-26）、<https://github.com/tbdavid2019/molauncher/blob/main/momobook/README.md>（2026-12-26）

### Libby

- 已知問題：沒有查到（未知）。
- 備註：沒有找到 momoBOOK 的使用回報。
- 來源：<https://play.google.com/store/apps/details?id=com.overdrive.mobile.android.libby>（2026-12-26）、<https://help.libbyapp.com/6105.htm>（2026-12-26）

### Pubu 飽讀電子書

- 已知問題：沒有查到（未知）。
- 備註：沒有找到 momoBOOK 的使用回報。
- 來源：<https://play.google.com/store/apps/details?id=com.nuazure.bookbuffet>（2026-12-26）

### KOReader

- **問題**：中文字形偏簡體，或 .txt 沒有依段落排版。**解法**：改用思源宋體 TC 並調整 txt_preformatted，見 FINDINGS 第 20 節。
- **問題**：系統和 KOReader 都自動全刷時會重複閃。**解法**：兩邊只留一邊：KOReader 自己管全刷時，把本 App 的全刷間隔設回原廠。
- 備註：用 arm64 版。內建音量鍵翻頁。
- 來源：<https://github.com/koreader/koreader/releases/tag/v2026.07.1>（2026-12-26）、<https://github.com/koreader/android-luajit-launcher/blob/dc24a50aae4f69dd3a9708e8eb8e141b5e1c1c03/build.gradle>（2026-12-26）、<https://github.com/ilshang2/momobook-tune/blob/main/docs/FINDINGS.md>（2026-12-26）

### Readest

- **問題**：系統 WebView 太舊時白屏。**解法**：先換新的 WebView；回報者用 Cromite WebView 153 正常（V06 彩色機）。
- 來源：<https://github.com/readest/readest/releases/tag/v0.12.26>（2026-12-26）、<https://github.com/readest/readest/blob/v0.12.26/apps/readest-app/src-tauri/tauri.conf.json>（2026-12-26）、<https://github.com/winstonjoe-prog/momobook-color-v06-open>（2026-12-26）

### Mihon

- 已知問題：沒有查到（未知）。
- 備註：改機指南列為建議安裝，但沒有寫實際使用結果。
- 來源：<https://github.com/mihonapp/mihon/releases/tag/v0.21.3>（2026-12-26）、<https://github.com/williamnung/momobook-open-guide>（2026-12-26）

### EinkBro 瀏覽器

- 已知問題：沒有查到（未知）。
- 備註：有人在 momoBOOK 安裝使用，沒有寫 App 版本。
- 來源：<https://github.com/plateaukao/einkbro/releases/tag/v16.8.0>（2026-12-26）、<https://github.com/YCH81/momobook-autokit/blob/main/docs/%E9%80%90%E6%AD%A5%E8%AA%AA%E6%98%8E.md>（2026-12-26）

### Cromite 瀏覽器

- 已知問題：沒有查到（未知）。
- 備註：用作系統 WebView 時的閃退問題見 HyRead 那一列。
- 來源：<https://github.com/uazo/cromite>（2026-12-26）、<https://github.com/uazo/cromite/releases>（2026-12-26）、<https://github.com/ilshang2/momobook-tune/blob/main/docs/GUIDE.md>（2026-12-26）
