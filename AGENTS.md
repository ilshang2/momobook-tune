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
- 改機後停 OTA；全部完成後提醒使用者關 USB 偵錯（bootstrap.rc 讓 adb shell 永遠是 root）。
- 畫質、刷新這類主觀選擇讓使用者親眼看，不要替使用者決定。
