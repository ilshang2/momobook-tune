# momotune — momoBOOK 電子紙調校

momoBOOK 7 吋**彩色**閱讀器（ME0701-C-N）的電子紙調校工具與系統調查。**不需要 root。**

momo 系統其實內建「每個 App 各自的電子紙設定」，原廠卻沒有做出入口（設定畫面 `EinkSettingsActivity` 寫好了但沒註冊）。momotune 把它打開：

- 單一 App：**清楚模式**（GC16）／**快速模式**（DU），例如閱讀 App 用清楚、瀏覽器用快速
- 單一 App 的 **DPI**（字和介面大小，讓一頁塞得下更多內容）
- 單一 App **每 N 次翻頁自動全刷**（清殘影）
- **自動調光＋自動色溫**：原廠做好但藏起來的功能（依光感測器），一個開關打開
- 一鍵**還原**，回到出廠值（包括墨案出廠就替某些 App 設好的值）

有兩種用法：閱讀器上的 **App**，或電腦上用 adb 執行的**腳本**。

原廠已經有的功能不重做：下拉選單的「刷新」（全螢幕刷新）、「刷新模式」（全域快速／清楚）、「彩色模式」（飽和度、亮度、深度、對比）。完整調查與實測數據見 [docs/FINDINGS.md](docs/FINDINGS.md)。

> English: a no-root app and adb script for the momoBOOK colour e-reader (Moaan firmware, RK3566, colour e-paper). It exposes Moaan's hidden per-app e-ink settings: refresh (GC16/DU), DPI and full-refresh interval, with exact restore. docs/FINDINGS.md covers how the colour HWC differs from the InkPalm (sys.eink.mode is overridden; only GC16 and DU are reachable; refresh_type 4 freezes the panel).

## 從開箱開始改機

還沒改機？[docs/GUIDE.md](docs/GUIDE.md) 是從全新開箱到 root、第三方書城、中文語言包、效能與 momotune 的完整流程，每一步都有過關條件和實際踩過的坑。用 AI 助理協助改機的話，讓它先讀 [AGENTS.md](AGENTS.md)。

## 重點發現

- **翻頁加速快 31%**：翻頁時 GPU 要合成畫面再做彩色轉換（RKCFA），CPU 也要排版，但調速器來不及升頻。把 CPU 最低頻率拉到 1104 MHz、GPU 拉到 600 MHz——這兩個頻率仍在最低電壓檔，不用升壓——翻頁開始刷新從 383 降到 263 ms。`momotune.sh fast on`（需 root，見 `docs/FINDINGS.md` 第 8 節）
- **無線傳書**：momotune 開一個區網網頁（http://閱讀器IP:8080，4 位數驗證碼），手機或電腦選 EPUB／PDF 直接傳到 `/sdcard/Books`，也能貼一段文字自動做成 EPUB 電子書、刪除已傳的檔案；閒置 30 分鐘自動關閉
- **KOReader 繁中字型**：從 HyRead 內附的 OFL 開源字型複製思源宋體 TC、粉圓、芫荽，預設改思源宋體；.txt 小說改成依段落重排、繁中排版規則，不用另外下載（`docs/FINDINGS.md` 第 20 節）
- **閱讀紀錄**：閱讀 App 在前景、最後操作 5 分鐘內才算；momotune 顯示近 30 天、本週與最長連續天數，HA 有 `sensor.momobook_reading_today`（屬性含本週、30 天、連續天數）
- **待機儀表板**：關螢幕時顯示日期、農曆、假日倒數、天氣、HA 狀態卡、今日閱讀時間與近 7 天長條圖（需 root＋`ha/`）；也可改成「書封」樣式，顯示 HyRead 正在讀的那本書封面
- **狀態卡警報**：HA 狀態卡任何一項超過警示值（card 檔第 4 欄，例如 `>2500`、`=off`），待機畫面整圈加紅框、最下方紅條寫出哪一項超標；警示出現或解除時，就算沒接電源也會馬上重畫
- **KOReader 繁中字典**：萌典（教育部國語辭典）轉 StarDict 的腳本，長按查字（`tools/moedict2stardict.py`，FINDINGS 第 22 節）
- **每週閱讀報告**：HA 屬性 `prev_week_min`（上週合計）＋範例自動化，週日晚上推播本週閱讀、與上週比較、連續天數（`ha/examples.yaml`）
- **音量鍵翻頁**：閱讀 App 裡音量鍵變成上下頁，其他地方照常調音量；不用重開機（`keys/`）
- **關螢幕手勢**（實驗性，辨識率低，見 FINDINGS 第 21 節）：打開觸控晶片原本就有的手勢模式，畫 O 開 HyRead、畫 M 開 momoBOOK（`gesture/`）
- **Home Assistant 整合**：閱讀器每 5 分鐘把電量、螢幕、目前 App、Wi-Fi 訊號送進 HA；不用裝 App、HTTPS 憑證釘選、權杖只存在閱讀器（需 root，見 `ha/README.md`）
- **彩色對比**：Rockchip 彩色處理藏有對比參數 `persist.vendor.rkcfa.contgain`（原廠 64、原廠設定畫面沒有），盲測選 80。`momotune.sh contrast 96`（需 root，見第 12 節）
- CPU、I/O、記憶體匯流排的調校都沒有用（實測差異在 1% 內）
- 原廠藏了每個 App 各自的刷新／DPI／殘影設定，以及自動調光，momotune 把它們打開

## 需要什麼

- 電腦上有 [adb](https://developer.android.com/tools/releases/platform-tools)
- 閱讀器已開 ADB：原廠機在系統重置後的歡迎畫面依序點四個角進工程模式；已照 [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open) 改機的直接可用

在已 root 的 V05 彩色機上測試（全部以非 root 的 shell 身分執行）。**原廠未 root 的機器尚未驗證**，歡迎回報。

## App

1. 從 Releases 下載 `momotune.apk` 安裝（或自己編譯：`cd android && gradle assembleDebug`，純 Java、沒有第三方相依）
2. 打開 momotune，點要調整的 App，選刷新、字的大小或全刷間隔
3. 選用：要在 App 裡切全域模式或自動調光，用電腦授權一次 `adb shell pm grant tw.momotune android.permission.WRITE_SECURE_SETTINGS`（也可以直接用原廠的「刷新模式」磚）

App 不連網路。權限只有：結束背景 App（讓新 DPI 在下次開啟時生效），以及選用的 `WRITE_SECURE_SETTINGS`（全域模式，要用 adb 授權）。

## 腳本（adb）

```sh
adb push momotune.sh /data/local/tmp/
adb shell sh /data/local/tmp/momotune.sh help
```

| 指令 | 作用 |
|---|---|
| `status` | 目前狀態 |
| `mode quick\|clear\|default` | 全域刷新（切換 App 後生效） |
| `app <套件名> mode quick\|clear\|default` | 單一 App 的刷新模式 |
| `app <套件名> dpi <160-480>\|default` | 單一 App 的 DPI（原廠 300；數字小＝字小） |
| `app <套件名> ghost <1-1000>\|default` | 單一 App 每 N 次局部刷新自動全刷一次 |
| `color saturation\|luminance\|depth <0-100>` | 彩色參數（原廠 80／60／70；原廠「彩色模式」磚也能調） |
| `color default` | 彩色參數還原 |
| `full` | 全螢幕刷新一次 |
| `contrast <32-128>\|default` | 彩色對比（需 root）：原廠 64，盲測 80 最好 |
| `fast on\|off` | 翻頁加速（需 root）：CPU／GPU 最低頻率拉到同電壓上限，開機自動套用 |
| `light auto on\|off` | 原廠隱藏的自動調光＋自動色溫（重開機後生效） |
| `reset` | 還原 momotune 改過的所有設定 |

套件名稱可以用 `adb shell pm list packages` 查。App 至少要打開過一次，系統才會替它建立設定。

### 建議設定（閱讀用）

```sh
T="adb shell sh /data/local/tmp/momotune.sh"
$T app com.hyread.reader.v3 ghost 10        # HyRead：每 10 頁全刷一次清殘影
$T app com.android.chrome mode quick         # 瀏覽器捲動用快速模式（套件名依你的瀏覽器）
$T app tw.ebookservice.voler dpi 260         # 台灣雲端書庫：介面字小一點，一頁顯示更多
```

## 安全設計

- 只寫白名單裡的屬性與數值範圍。會讓畫面停住的 `refresh_type=4`、面板電壓 `pmic_vcom` 一律不碰
- 第一次修改前，把原始設定備份到 `/data/local/tmp/momotune-backup.txt`
- 每個 App 第一次被修改前的原始值，記在 `/data/local/tmp/momotune-apps.txt`；`reset` 還原成這些值，不會清掉墨案出廠就設好的 App
- 回歸測試：腳本與 App 各自修改出廠有預設值的 App 後還原，整張設定表（37 列）、彩色屬性、DPI 對照表逐列比對，都跟修改前相同
- 不註冊桌面（HOME）：這台系統同時有兩個桌面 App 會讓 system_server 當機

## 致謝

- [rn-os/inkpalm-plus](https://github.com/rn-os/inkpalm-plus)：墨案 InkPalm 的 `eink` 服務、設定表與屬性整理，本專案的起點
- [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open)：momoBOOK 彩色機改機流程
- [tbdavid2019/molauncher](https://github.com/tbdavid2019/molauncher)：momoBOOK 電子紙桌面與待機畫面

與 momo、台灣大哥大、墨案無關。使用風險自負。

## 授權

Apache-2.0
