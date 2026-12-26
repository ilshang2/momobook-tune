# 給 AI 助理（Claude、Codex、Cursor 等）

使用者請你協助改 momoBOOK 彩色閱讀器時，先讀 [docs/GUIDE.md](docs/GUIDE.md)：從開箱到 momotune 的完整流程，包含每一步的過關條件和實際踩過的坑。電子紙與效能的細節在 [docs/FINDINGS.md](docs/FINDINGS.md)。

## 絕對不要做

- 刷**別人的** boot 映像，或寫入 bootloader／U-Boot。
- 動到非目前開機槽，或在回讀雜湊一致前重開機。
- 對 Rockusb 裝置用 `pnputil /restart-device`、移除裝置（會讓驅動卡死，只能重開電腦）。
- RKDevTool「EraseAll」、拆機短路（會清掉 waveform，沒有原廠韌體可以重刷）。
- 同時啟用兩個桌面 App（system_server 會當機重啟）。
- 寫 `pmic_vcom`、`persist.sys.mogu.refresh_type=4`、`persist.vendor.rkcfa.decolor=1`。
- 把帳號、密碼、權杖、序號、MAC、IP 寫進 repo 或文件；替使用者輸入登入密碼。
- 裝 Google 服務（2 GB RAM 不夠）；用使用者的主要 Google 帳號登入 Aurora。

## 一定要做

- 備份讀兩次、雜湊相同、大小正好 243,269,632 bytes、boot 開頭是 `ANDROID!`，才往下。
- 寫入 eMMC 前向使用者確認檔案、位址、備份位置。
- 改機後停 OTA；全部完成後提醒使用者關 USB 偵錯。`adb shell` 是 uid 2000，不是 root（2026-12-26 實測），但 `bootstrap.rc` 已讓 Magisk 授權 uid 2000，執行 `su` 就直接取得 root、不會詢問。
- 需要 root 的指令明確寫 `adb shell su -c '…'`，不要假設 `adb shell` 已經是 root；先用 `adb shell id` 和 `adb shell su -c id` 確認。
- 畫質、刷新這類主觀選擇讓使用者親眼看，不要替使用者決定。

## 修改這個 repo 時

- 測試：`bash tests/run.sh`（要 JDK 17，用 `JAVA_HOME` 指定；不需要閱讀器）。編譯：`cd android && ./gradlew assembleDebug`。
- 裝置端腳本跑在 mksh＋toybox 上，沒有 sqlite3；換行一律 LF。
- 不加第三方相依，不用 AndroidX。唯一例外：`android/hyread`（HyRead 登入助手）用 Kotlin，會多 Kotlin 標準庫；單元測試用 JUnit，不進 APK。可測的邏輯拆成不依賴 Android 的類別。
- 不複製 AGPL／GPL 或沒有標授權的程式碼。moobook-888-launcher 的桌面程式只能參考行為。
- `android/hyread` 和獨立版 [hyread-batch](https://github.com/ilshang2/hyread-batch) 共用程式，套件名稱維持 `io.github.ilshang2.hyreadbatch`；修規則或畫面辨識時兩邊都要改。單元測試：`cd android && ./gradlew :hyread:testDebugUnitTest`。
- 登入助手的紅線不可放寬：每館每輪只送出一次、任一館失敗整批停、不重試；帳密只在記憶體，不進檔案、log、剪貼簿、備份；登入助手的程式碼不使用網路 API；沒有除錯例外（發布的 APK 是 debug build type，但 `debuggable` 必須是 false）。momotune 只能透過 `Host` 使用它。
- 每個會寫入系統的功能都要有還原方法；沒有在實機驗證的效果，在介面與文件標「實驗」或「未驗證」。
- 已發布的 APK 不可替換（有其他專案鎖定雜湊值），修正一律發新版號。
