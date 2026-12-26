# momoBOOK 彩色機電子紙系統調查

機型：momoBOOK 7 吋彩色（ME0701-C-N，A06），RK3566，Android 11，韌體 `MOMO_EPD108_A06_T111_V05`。
面板：EBC 驅動 `5.05_y8_moan`，PMIC FP9931，waveform `570_VSK061_HV2301_EC070KC1C1_SC`。
系統由墨案（Moaan）製作，套件名稱都是 `com.moan.*`，電子紙基礎設施跟墨案 InkPalm 系列相同；InkPalm 的整理見 [rn-os/inkpalm-plus docs/firmware.md](https://github.com/rn-os/inkpalm-plus/blob/main/docs/firmware.md)。本文記錄**彩色機上不一樣的地方**和實測結果。

第 1–11 節的測試日期是 2026-12-18，之後各節標題自帶日期。驗證方式：hardware composer（`hwc-eink-compositor-worker`）的 logcat `Y4Commit epd_mode = N`，以及驅動的 `/sys/devices/platform/ebc-dev/ebc_buf_state`（每個緩衝區的 `m = N`）。原始數據在 [`data/`](../data/)。

## 1. 三條免 root 的控制路徑

測試機已 root，但以下全部用 adb shell 的一般身分（uid 2000，不經過 `su`）完成：

| 路徑 | 用途 | 寫法 |
|---|---|---|
| `eink` 服務（`android.os.IEinkManager`，binder 5 `setProperty`） | 以 system 身分寫任意系統屬性，**沒有權限檢查** | `service call eink 5 s16 <key> s16 <value>` |
| SystemUI 的設定表 `content://com.android.systemui.eink/einksettings` | 每個 App 的 DPI、刷新、全刷間隔（對比、漂白欄位沒有作用，見第 23 節） | `content update --uri … --bind … --where "package_name='…'"` |
| `Settings.Global.moan_eink_mode` | 全域刷新（快速設定磚用的那個） | `settings put global moan_eink_mode 0|1|2` |
| `package` 服務的墨案擴充（binder 201／203） | 立即套用／讀回某個 App 的 DPI | `service call package 201 s16 <pkg> i32 <dpi>` |

> 原廠未 root 的機器只要能開 ADB（歡迎畫面依序點四個角進工程模式），腳本理論上也能用，但**尚未在原廠機上驗證**。App 則要先裝得進去：多份改機紀錄指出原廠機會擋下 `adb install`（見 README「需要什麼」）。

## 2. 刷新：彩色機的 hardware composer 會覆蓋你指定的波形

`android.os.EinkManager$EinkMode` 的波形代碼跟 Rockchip 相同（7 PART_GC16、9 PART_GLR16、12 A2、14 DU…）。不過在彩色機上，**`sys.eink.mode` 幾乎沒有作用**：

| 條件 | 實際採用的波形 |
|---|---|
| `persist.sys.mogu.refresh_type` = 0 或 1（原廠） | 一律 **7 PART_GC16**，不管 `sys.eink.mode` 設成 7、9 或 12 |
| `refresh_type` = 2 或 3 | 一律 **14 DU** |
| `persist.sys.mogu.smart_refresh_status` = 0 | 一律 **14 DU**（不論 `refresh_type` 0–4） |
| `refresh_type` = 4 | ⚠️ 先出現一次 21，之後**畫面完全停止更新**。不要用 |
| 全螢幕刷新（`sys.eink.one_full_mode_timeline` 換新值） | 7 之後接一次 **21**（`EPD_FORCE_FULL`，強制全刷；見下方更正） |

> **更正（2026-12-26）**：這裡原本把 21 寫成「彩色全刷波形」，是錯的。21 是 Rockchip 的模式代碼 `EPD_FORCE_FULL`＝**強制全刷**，用的還是一般的 GC16 波形，和彩色無關。依據：Rockchip [RK3566 EBOOK Display Mode](https://github.com/iocodev/rkdocs/blob/main/RKDocs11/common/Ebook/Rockchip_RK3566_Introduction_EBOOK_Display_Mode_CN.pdf) 的模式表（21，等同 `EPD_FULL_GC16`，波形 GC16），以及 PineNote 社群逆向的 [ebc_dev 2.26](https://github.com/DorianRudolph/pinenotes/blob/main/rev/ebc_dev_2.26.c) 的列舉。Rockchip 的 [Android 14 Ebook SDK 文件](https://github.com/iocodev/rkdocs/blob/main/RKDocs14/android/Rockchip_Developer_Guide_Android14_Ebook_SDK_CN.pdf)另外註明 21 是內部傳遞用，不能當成一般模式設定。

和 InkPalm（黑白）不同：InkPalm 在 `refresh_type=0` 時會照 `sys.eink.mode` 指定的波形刷新，彩色機不會。實際能選的只有兩種：**清楚（GC16）**和**快速（DU）**。

momo 的設定 App 裡有一個做好但從未接上畫面的「刷新模式」對話框（`com.moan.setting.dialog.RefreshModeDialog`，選項 A2／PART_GC16／PART_GLR16），只寫 `sys.eink.mode`。從上表可以看出，就算把它接上也沒有效果。

### 每個 App 的設定（`einksettings`）

| 欄位 | 彩色機實測 |
|---|---|
| `refresh_mode` + `is_refresh_setting=1` | 被 SystemUI 轉成 `refresh_type`：**2 → DU**；0、1、7、9、12、14 都 → GC16 |
| `refresh_frequency` | 切到這個 App 時寫進 `persist.vendor.fullmode_cnt`（每 N 次局部刷新全刷一次）；-1 → 0，也就是**關閉自動全刷**（見下方更正） |
| `app_dpi` + `is_dpi_setting=1` | 有效，App 重開後套用（原廠 300）。只寫設定表不夠，還要呼叫 `package` 服務 201；而且重開機後要再呼叫一次（第 23 節） |

> **更正（2026-12-26）**：`fullmode_cnt` 的 0 原本寫成「系統預設」，不正確，是**不自動全刷**。hardware composer 把這個值直接交給 EBC 驅動（同平台公開原始碼見 [einkhwc](https://github.com/TinkerBoard-Android/rockchip-android-hardware-rk35-einkhwc) 的 `update_fullmode_num`）；驅動只有在值大於 0 時才計數，數到就把那一次改成 `EPD_FULL_GC16` 並歸零（[ebc_dev 2.26](https://github.com/DorianRudolph/pinenotes/blob/main/rev/ebc_dev_2.26.c)）。以上是同平台的程式，不是這台 5.05 版驅動本身。
>
> 另外，計數的單位是**驅動實際刷新的次數**，不是翻頁數；Rockchip 的文件也說會和使用者的感覺有落差。一次翻頁可能刷新不只一次，所以「每 10 次」可能不到 10 頁就全刷。

全域的 `persist.vendor.fullmode_cnt` 每次切換 App 都會被該 App 的 `refresh_frequency` 覆蓋，所以只能逐 App 設定。

設定表預設 37 列，其中 14 列是墨案出廠內建的中國閱讀 App（多看、掌閱、微信讀書…），另有幾列（KOReader、WPS、計算機等）出廠就有自訂 DPI。**還原時不能一律清空**，要回到原本的值。

### 面板忙碌時間（每 10 ms 讀一次 `ebc_state`）

| 模式 | 一次捲動的面板忙碌時間 |
|---|---|
| GC16（清楚） | 約 1.16 秒 |
| DU（快速） | 約 1.95 秒 |

DU 每一格都比較快，所以捲動途中會畫出更多中間畫面，總忙碌時間反而比較長；GC16 比較像捲完才一次刷清楚。實際感受仍要用眼睛判斷，這個數字只說明兩者行為不同。

## 3. 彩色參數（彩色機獨有）

| 屬性 | 原廠值 | 說明 |
|---|---|---|
| `persist.sys.mogu.color_saturation` | 80 | 飽和度 |
| `persist.sys.mogu.color_luminance` | 60 | 亮度 |
| `persist.sys.mogu.color_depth` | 70 | 色彩深度 |

hardware composer 每一格都重新讀取（log：`ReassessmentEpdMode depth = 70 ,saturation = 80, luminance =60`），**改了下一格就生效**，不用重開機。彩色處理由 Rockchip CFA 函式庫（`rkcfaProcess`）完成。有效範圍與視覺效果還沒做系統性比較（截圖抓不到面板上的實際顏色）。

## 4. 原廠已有、但沒有入口的功能

| 功能 | 原廠入口 |
|---|---|
| 全螢幕刷新 | 下拉選單「刷新」磚（`refresh`） |
| 全域 快速／清楚 | 下拉選單「刷新模式」磚（`refreshmode` → `moan_eink_mode`） |
| 彩色 飽和度／深度／亮度／對比 | 下拉選單「彩色模式」磚（`colormode` → `com.android.systemui.moan.color.MoanColorModifyDialog`） |
| **每個 App 的刷新、DPI、全刷間隔、對比、漂白** | **看不到入口**：`com.android.systemui.moan.eink.EinkSettingsActivity` 有程式碼，但沒有找到呼叫它的地方。更正（2026-12-26）：先前寫「沒有在 manifest 註冊」不正確，它有註冊而且可由外部啟動；還沒在實機開過。它的「還原」會寫成墨案的預設值，不是修改前的值，所以不建議使用 |
| 全機黑白顯示 | 下拉選單「刷新模式」磚 → 黑白模式（見第 23 節） |
| 刷新模式對話框（A2／GC16／GLR16） | **沒有**：`com.moan.setting.dialog.RefreshModeDialog` 沒有被建立，而且只寫無效的 `sys.eink.mode` |

## 5. 其他觀察

- hardware composer 會查 `persist.ebook.use_rk_regal`、`test.vendor.rkcfa.regal_type`（Rockchip Regal 去殘影），但 SELinux 不讓它讀，所以這兩個參數目前無法使用。
- 待機／關機畫面：`/data/misc/standby.png`、`standby_charge.png`、`standby_lowpower.png`、`poweroff.png`、`poweroff_nopower.png`。換圖可以參考 [molauncher](https://github.com/tbdavid2019/molauncher) 的做法。
- 驅動還開放 `/sys/devices/platform/ebc-dev/pmic_vcom`（可寫）。**不要動它**：這是面板的驅動電壓，設錯可能傷害面板。
- `com.cghs.stresstest`（工廠壓力測試）是 persistent，`pm disable-user` 擋不住。
- 記憶體：開著 HyRead 再連續開 6 個 App（含瀏覽器），HyRead 都沒被關掉；可用記憶體維持 430 MB 以上（1.5 GB ZRAM，見 momobook-open 模組）。
- KOReader（v2026.07.1 arm64）可以直接安裝使用，會自動偵測彩色螢幕；墨案設定表出廠就替它設了 DPI 300。
- 系統不認「預設桌面」設定：同時有兩個 HOME App 時，system_server 會當機重啟（細節見 [LZ-cpu326/momobook-open#1](https://github.com/LZ-cpu326/momobook-open/issues/1)）。

## 6. 其他硬體

| 項目 | 觀察 |
|---|---|
| 前光 | 冷光／暖光兩組 LED（`aw99703`、`aw99703_sec`，0–2047）。`/proc/aw99703{,_sec}/led_brightness` 寫入立即生效；檔案權限 777，但 SELinux 只允許 shell，一般 App 寫不進去（以 `run-as` 驗證）。`Settings.Global mogu_cold_led_value`／`mogu_warm_led_value` 只是 SystemUI 滑桿的記錄，改它不會帶動前光 |
| 自動調光 | **原廠隱藏功能，可用**。SystemUI 的 `moan.light.LightService` 依光感測器調整亮度與色溫，下拉選單沒有開關。`settings put global mogu_auto_light_status 1`、`mogu_auto_warm_status 1` 後 SystemUI 重啟（或重開機）生效：log `LightService start` → `beginSampling autoLight ->true`，前光以 0.6 秒一級平滑變化（實測 1511 → 750）。光感測器實際讀值是否隨環境變化還沒驗證（測試時一直是等級 0） |
| 按鍵 | 音量鍵（`gpio-keys`）、霍爾感測器（保護套，`hall wake key`）、觸控手勢喚醒鍵（`fts_ts`） |
| 感測器 | 光感測器、距離感測器、重力感測器 |
| 電池 | 設計容量 2270 mAh |

### 音量鍵翻頁（各 App 內建支援）

| App | 支援 |
|---|---|
| HyRead | ✅ 設定「Use the volume keys to turn pages」 |
| KOReader | ✅ 原生支援 |
| 讀墨 | 程式內有 `volume_key`，設定畫面未找到對應選項，待實機確認 |
| iLib、台灣雲端書庫 | ❌ 未發現 |

## 7. 效能：哪些有用、哪些沒用

量測方法：HyRead、讀墨、台灣雲端書庫、KOReader 各 3 次**真冷啟動**（每次 `drop_caches` 清掉檔案快取），`am start -W` 的 TotalTime 取平均。原始數據在 `data/coldstart-tuning-20261218.txt`。

| 調整 | 平均冷啟動 | 與基準相比 |
|---|---|---|
| 基準（interactive、預讀 128 KB） | 2599 ms（複測 2590） | — |
| CPU 鎖最高頻 1.8 GHz（理論上限） | 2576 ms | −0.9% |
| `io_is_busy=1` | 2581 ms | −0.7% |
| `go_hispeed_load` 99→85、`hispeed_freq` →1.416 GHz | 2579 ms | −0.8% |
| 預讀 512 KB | 2621 ms | +0.8% |
| 記憶體匯流排（dmc）全速 | 2581 ms | −0.7% |
| 關閉 Wi-Fi（排除等網路） | 2641 ms | +1.6% |
| 全域快速模式（DU） | 2816 ms | **+8.7%** |
| `cmd package compile -m speed`（暖啟動量測） | — | **−7～12%** |

結論：
- **CPU、I/O、記憶體匯流排的核心調校都沒有用**，連 CPU 鎖最高頻都只差 1%（在誤差內），不建議改。
- App 啟動時間主要花在 App 自己的初始化。simpleperf 取樣 HyRead 冷啟動：核心 34%、ART 11%、HyRead 排版引擎 `libhywebcore.so` 6%、hardware composer 7%。
- **電子紙驅動吃 CPU**：Rockchip EBC 的 direct mode 由 CPU 逐格計算波形（核心函式 `direct_mode_data_change*` 佔核心時間約 8%）。DU 模式畫面更新次數更多，所以開 App 反而比較慢；閱讀與開 App 都以原廠 GC16 最好。
- 真正有效的是：把閱讀 App 完整編譯（`speed`），以及讓 App 留在記憶體（1.5 GB ZRAM，壓縮率約 3.4 倍）。

## 8. 翻頁延遲：時間花在哪、GPU 是關鍵

量測方法：直接把觸控事件寫進 `/dev/input/event2`（`input tap` 指令本身就要約 1 秒，不能拿來量），以 10 ms 間隔輪詢 `ebc_state`，在 KOReader 文字書連續翻 10 頁取平均。

一次翻頁（清楚模式 GC16）：

| 階段 | 時間 |
|---|---|
| 觸控 → hardware composer 收到新畫面（輸入、App 排版、SurfaceFlinger） | ~262 ms |
| RKCFA 彩色濾光片轉換（Mali-G52 上的 OpenCL，log tag `RKCFA`） | ~80 ms |
| 送進 EBC 驅動 → 面板開始刷新 | ~1 ms |
| 面板 GC16 刷新 | ~450 ms |

GPU 調速器 `simple_ondemand` 每 100 ms 才取樣一次，RKCFA 一次只跑約 70 ms，大多在 100 MHz 就跑完了：

| GPU 設定（`/sys/class/devfreq/fde60000.gpu`） | RKCFA | 觸控→開始刷新 | 觸控→刷新完成 |
|---|---|---|---|
| 原廠（ondemand、polling 100、min 100 MHz） | 81 ms | 389 ms | 841 ms |
| polling_interval 20 ms | 45 ms | 349 ms | 798 ms |
| **min_freq 400 MHz** | 33 ms | **303 ms** | **753 ms** |
| min_freq 600 MHz | 27 ms | 303 ms | 753 ms |
| governor performance（800 MHz） | 27 ms | 298 ms | 748 ms |

GPU 在翻頁時要做兩件事：`dumpsys SurfaceFlinger` 顯示 App 圖層是 **CLIENT** 合成（SurfaceFlinger 用 GPU 把畫面合成到 framebuffer，HWC 是透過 HWC2On1Adapter 接的 1.4 版），接著 RKCFA 再用 GPU 做彩色轉換。兩段都被 100 MHz 的低頻拖慢。

以手指離開螢幕為起點的時間軸（`dumpsys SurfaceFlinger --latency` 對照 HWC log）：KOReader 排版約 150 ms → SurfaceFlinger 收下到 HWC 開始約 57 ms（GPU 合成）→ 畫面內容分析約 25 ms → RKCFA 約 80 ms → 面板刷新。

### CPU 也有影響（跟冷啟動不同）

翻頁是很短的突發負載，CPU 調速器（interactive，`go_hispeed_load` 99、`hispeed_freq` 1008 MHz）來不及升頻。在 GPU 已加速的前提下：

| 設定 | 觸控→開始刷新 | 觸控→刷新完成 |
|---|---|---|
| 原廠 | 381–389 ms | 832–841 ms |
| GPU 最低 400 MHz | 306 ms | 757 ms |
| GPU 400＋CPU 全速 | 258 ms | 712 ms |
| GPU 400＋記憶體匯流排全速 | 307 ms | 757 ms（沒幫助） |
| GPU 400＋`go_hispeed_load` 60／`hispeed_freq` 1.416–1.8 GHz | 287–292 ms | ~745 ms |
| GPU 400＋觸控事件觸發 `boostpulse`（常駐 getevent） | 295 ms | 744 ms |
| GPU 400＋CPU 最低 816 MHz | 280 ms | 730 ms |
| **CPU 最低 1104 MHz＋GPU 最低 600 MHz** | **263 ms** | **715 ms** |
| 全部全速（CPU、GPU、記憶體匯流排） | 242 ms | 694 ms |

關鍵在**觸控前 CPU 停在哪個頻率**，事後再升頻（boostpulse）來不及。

### 不用升壓的頻率上限

device tree 的 OPP 表（`/proc/device-tree/cpu0-opp-table`、`opp-table2`）：

| | 825 mV（最低電壓）| 更高電壓 |
|---|---|---|
| CPU | 216、312、408、600、816、**1104** MHz | 1416（925 mV）、1608（1000 mV）、1800（1050 mV） |
| GPU | 100、150、200、300、400、**600** MHz | 700（900 mV）、800（950 mV） |

CPU 1104 MHz、GPU 600 MHz 跟最低頻同一個電壓，所以把**最低頻率**拉到這裡不用升壓。閒置時核心仍會進 WFI／GPU 會斷電（`coarse_demand`），額外耗電應該很小；忙的時候反而更快做完回到閒置。實測翻頁開始刷新**快 31%**（383 → 263 ms），和全速幾乎一樣。耗電還沒量測（要拔掉 USB）。

翻頁加速對 App 冷啟動沒有影響（4 個閱讀 App 平均 2600 → 2588 ms，在誤差內），冷啟動卡在 App 自己的初始化。

`momotune.sh fast on`（需 root）會寫入 `/data/adb/service.d/momotune-fast.sh`，開機自動套用；`fast off` 刪除並還原原廠值。

其他試過但沒有用的：
- `sys.eink.waiting.time`：只會在刷新後多等（500 → 完成延到 1365 ms），不會變快，維持未設定
- `persist.sys.refresh_skip_count` 0 和原廠 2：差異在誤差內
- 讓 KOReader 用快速模式（DU）：開始刷新反而慢約 100 ms
- `sys.hwc.fps`（10／60）：沒有影響
- RKCFA 警告寬度 1264 不是 64 的倍數，所以無法零複製；但這部分只花 ~7 ms，改不了也不值得

## 9. 背景小問題

- **HyRead 與台灣雲端書庫在前景或背景時，每秒都嘗試連線相機服務**（log `CameraManagerGlobal: Connecting to camera service` → `Camera service is unavailable`，20 秒各 46 次）。momo 韌體拿掉了 `cameraserver`，兩個 App 的排程執行緒（`pool-1-thread-1`）就一直重試。它不會阻止系統深度休眠，但螢幕亮著時會多喚醒 CPU。沒有好的修法，只能讓 App 不用時被關掉。
- **Aurora 匿名帳號只拿得到英文語言包**：HyRead、台灣雲端書庫的中文字串在 `config.zh` 分割包裡，但 Aurora 的匿名共用帳號登記的語言清單沒有中文，裝起來介面是英文；偽裝成別的裝置會得到「Server busy」。**已實測可修**（2026-12-19）：從 Play 商店裝了同版本的手機抓 `split_config.zh.apk`，用部分安裝補上去，介面立刻變中文，資料不會清掉：

```sh
adb -s <手機> shell pm path com.hyread.reader.v3 | grep split_config.zh   # 找路徑
adb -s <手機> pull <路徑> hyread.zh.apk
adb -s <閱讀器> install-multiple -r -p com.hyread.reader.v3 hyread.zh.apk
```

- 兩邊的 versionCode 要一樣，簽章也要一樣（不同就裝不上，不會弄壞）。
- 之後用 Aurora 更新 App，會換回只有英文的分割包，要再補一次。
- **HyRead「MY」頁偶發閃退**：WebView（Cromite 153）的繪圖程序以 SIGTRAP 結束，HyRead 跟著閃退；重開 HyRead 通常就好。第一批 10 次閃 3 次，之後 33 次都沒有。閃退時可用記憶體只剩約 200 MB；Chromium 配置記憶體失敗時會用 `IMMEDIATE_CRASH`（arm64 上就是 SIGTRAP）結束程序，所以最可能是記憶體不足，而不是 WebView 版本問題。

## 10. 其他量測

**開機**：從 `adb reboot` 到 `sys.boot_completed` 約 35 秒；核心開始後約 23 秒完成（`boot_progress_start` 5.0 s、zygote 預載 6.2→9.5 s、PMS 掃描 11.1→13.2 s、`ams_ready` 16.3 s、開機動畫結束 22.1 s）。以 RK3566 來說正常，沒有明顯卡住的階段。

**hardware composer 的畫質相關屬性**（還沒實機目視比較）：

| 屬性 | 推測用途 |
|---|---|
| `sys.eink.graydither.enable` | 灰階抖色 |
| `persist.sys.mogu.256gray` | 256 階灰（Y8）路徑 |
| `sys.gray.gammalevel`、`persist.sys.mogu.wallpaper_gamma` | 灰階／桌布 gamma 表 |
| `persist.sys.mogu.factorgain` | 溫度補償（log：`FactorTemp`） |
| `sys.diff.percent` | 前後畫面差異達到這個百分比就改用全刷。同平台公開原始碼的預設是 0；這台還沒實驗（見第 24 節） |
| `sys.eink.rgba2y4_by_rga` | 用 RGA 硬體做 RGBA→Y4 轉換（原廠 1） |

HWC 在 EBC 忙碌時會丟掉排隊中的畫面（log `composite_queue_ not empty and ebc busy, drop`），所以快速捲動時會跳格。

**root App 授權**：Magisk App 從沒打開過時，`su` 請求會直接被拒（log `su: request rejected`），不會跳出授權視窗。要先開一次 Magisk App。

## 11. 記憶體

`dumpsys meminfo`（PSS）：HyRead 本身約 204 MB，**另外開了 3～4 個 WebView 繪圖程序（`com.android.webview:sandboxed_process0:...`），每個 52–59 MB，合計約 220 MB**。一開到書櫃就有 3 個（各分頁的網頁先載好），進 MY 頁變 4 個，回到桌面也不會關。整台 1.9 GB，HyRead 一開，可用記憶體從約 820 MB 掉到約 600 MB；如果再開讀墨等其他 App，就會逼近 HyRead 閃退時的約 200 MB。

WebView 開發者工具的 `site-per-process` 是預設（沒開），所以多個繪圖程序是 HyRead 自己的設計，從外面改不了。可以做的是減少其他常駐程式：

| 可考慮停用的預載（PSS） | 用途 |
|---|---|
| `com.android.printspooler`（6.9 MB） | 列印 |
| `com.android.traceur`（6.5 MB） | 系統追蹤 |
| `com.android.dynsystem`（6.3 MB） | 動態系統更新（DSU） |
| `com.android.managedprovisioning`（6.5 MB） | 企業裝置佈建 |
| `com.android.providers.calendar`（7.9 MB） | 行事曆儲存（沒有行事曆 App） |
| `com.android.localtransport`（6.4 MB） | 本機備份傳輸 |
| `com.android.se`（6.5 MB） | 安全元件（沒有 NFC） |

合計約 45 MB。輸入法（搜狗，45 MB）、懸浮球（17.5 MB，工程模式要用）不要停。停用用 `pm disable-user --user 0`，可以完整還原（`pm enable <套件>`）。2026-12-19 在測試機上實際停用這 7 個：分兩批各觀察 1–2 分鐘、重開機，system_server 沒有重啟、沒有閃退，HyRead／讀墨／台灣雲端書庫／iLib／momotune 都能正常開啟。備份功能原廠就是關的（`bmgr enabled` → disabled），所以停用 `localtransport` 沒有影響。

## 12. Rockchip CFA 彩色處理的隱藏參數（2026-12-19）

`/vendor/lib64/librkcfa.so` 每一格都會讀 `persist.vendor.rkcfa.*`（log 前綴 `RKCFA`）。原廠全部沒設定，用內建預設。實測（由使用者看實機面板評分）：

| 屬性 | 預設 | 結果 |
|---|---|---|
| `persist.vendor.rkcfa.contgain` | 64 | **對比**，每格生效、重開機保留。第一輪依序看數字：80 比原廠好、96 更好、112 太硬；**第二輪盲測（64／80／96 以 A／B／C 亂序呈現）選了 80**；第三輪 64 對 80 盲測兩次、順序對調，兩次都選 80。建議值 80，可依個人喜好在 64–96 之間調。原廠「彩色模式」磚沒有這一項 |
| `persist.vendor.rkcfa.dither` | 0 | 誤差擴散（Floyd–Steinberg 7/5/3/1）輸出；log 會顯示 `bDitherOutput: ON`，但肉眼看不出差別 |
| `persist.vendor.rkcfa.decolor` | 0 | ⚠️ **設成 1 會把整個畫面變黑白**（延遲幾格才生效）。不要用 |
| `persist.vendor.rkcfa.type` | 0 | 演算法：0 DefaultType、1 Regal（未測） |
| 其他 | | `satugain`／`lumagain`／`colordep`（被 momo 的滑桿 `bSlideControl` 蓋過）、`rgain`／`ggain`／`bgain`、`method`、`forcecpu`、`loglevel`、`roi`、`watermark` |

`sys.eink.graydither.enable`（HWC 的灰階抖色）對彩色路徑沒有作用。

寫入要 root：eink 服務是 system_server，SELinux 擋它寫 `vendor_default_prop`（`avc: denied { set } for property=persist.vendor.rkcfa.contgain`）。momotune 0.3.0 起有「彩色對比」設定（App 按鈕與 `su -c sh momotune.sh contrast 96`）。

**刷新模式目視比較**：使用者在台灣雲端書庫捲動、點書比較後，選了原廠的「清楚」（GC16）當平常設定；「快速」（DU）的顏色和灰階損失太多。

## 13. 開機後 CPU 最低頻率被改回原廠

`/vendor/etc/init/hw/init.rk30board.rc` 有 `on property:sys.boot_completed=1` → `write .../scaling_min_freq 0`。開機腳本如果一看到 `boot_completed` 就寫入，會跟它搶先後，有時被蓋回 216 MHz（GPU 不受影響）。0.3.0 起腳本在 `boot_completed` 之後再等 15 秒；連續重開兩次都正確套用。0.2.0 寫入的腳本請用 App 或 `momotune.sh fast on` 重寫一次。

## 14. root App 授權（Magisk 不跳視窗）

這台的 Magisk 31.1，打開過 Magisk App 後，一般 App 要求 root 仍然直接被拒（`su: request rejected`），不會跳出授權視窗，設定裡也沒有「自動回應」選項。經使用者同意，可以用 root shell 直接把 App 加進授權表：

```sh
su -c "magisk --sqlite \"INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES(<App 的 uid>,2,0,1,1)\""
# uid：adb shell dumpsys package tw.momotune | grep userId
```

## 15. 待機圖每次關螢幕都重新讀檔（2026-12-19）

`android.os.MoanWallPaper` 把路徑寫進 `persist.sys.mogu.wallpaper`；hwcomposer 在 `hwc_set_power_mode` 關螢幕時讀這個路徑畫出待機圖（`drawLogoPic`），充電中也一樣。檔案放在 `/data/mogu/`（system_data_file，hwcomposer 讀得到）。每次關螢幕都重新讀，所以可以做成即時的待機儀表板（見 `ha/README.md`）。

## 16. HyRead 看繪本閃退：Cromite WebView 的懸空指標檢查（2026-12-19）

閃退紀錄是 WebView 渲染程序 `SIGTRAP`，前面有 `[DanglingPtr](1/3) A raw_ptr/raw_ref is dangling.`（`partition_alloc_support.cc`），渲染程序死掉後 HyRead 沒處理就整個關掉。不是記憶體不足。Cromite 開了 Chromium 的懸空指標偵測，偵測到就故意閃退。

只對 HyRead 關掉這個檢查（不需要 debuggable 裝置：把 App 設成 debug app，WebView 就會讀命令列檔）：

```sh
adb shell 'echo "_ --disable-features=PartitionAllocDanglingPtr" > /data/local/tmp/webview-command-line'
adb shell am set-debug-app --persistent com.hyread.reader.v3
```

log 會出現 `cr_CommandLine: COMMAND-LINE FLAGS: [_, --disable-features=PartitionAllocDanglingPtr]`。還原：`adb shell am clear-debug-app`、刪掉該檔。

## 17. 觸控晶片支援關螢幕手勢（未啟用）

觸控 `fts_ts`（FocalTech，i2c 1-0038）的 input 裝置宣告了 `KEY_W/E/U/O/S/L/Z/C/V/M` 與上下左右，sysfs 有 `fts_gesture_mode`（預設 Off）、`fts_gesture_buf`。理論上可以在螢幕關閉時畫字母喚醒或開指定 App。

## 18. 沒有內建喇叭；原廠下拉面板不支援自訂磚（2026-12-19）

- 原廠控制面板的音量列寫「需要連接外部設備收聽哦」：雖然 `pm list features` 有 `audio.output`、`dumpsys audio` 也列 speaker，實際沒有喇叭，朗讀要接藍牙耳機。
- 原廠 SystemUI 下拉面板是自己畫的，`sysui_qs_tiles` 加 `custom(套件/.TileService)` 不會顯示（只認內建的 wifi、bt、refresh、refreshmode、rotation、savebattery、clearmem、colormode、settings）。
- 螢幕預設 30 分鐘才自動關（`screen_off_timeout=1800000`），所以閱讀時間統計只算到最後一次觸控／翻頁後 5 分鐘（`dumpsys power` 的 `mLastUserActivityTime … ms ago`）。
- 前光是兩顆 aw99703 背光晶片（`/sys/class/backlight/aw99703`、`aw99703_sec`，0–2047，冷光／暖光各一），原廠滑桿值存在 `settings global mogu_cold_led_value`、`mogu_warm_led_value`（0–？）。直接寫 sysfs 會跟 SystemUI 的滑桿不同步，所以沒有做「晚上自動暖光」。

## 19. 閱讀 App 的「最後閱讀」資料（2026-12-19）

- **HyRead**：`shared_prefs/HIBERNATE_PIC.xml` 的 `LastReadCover` 是最後閱讀那本書的封面檔（`files/HyReader3/<圖書館>/<帳號雜湊>/<書號>_EPUB/HYWEB/Cover/sleepCover.jpg`，約 400×410）。HyRead 自己用它當休眠封面，momotune 的「書封」待機樣式也拿它來用。
- **momoBOOK Reader**：`databases/mybook-room.db` 的 `Book` 表有 `title`、`coverPath`、`lastReadTime`、`readPercent`，已接進書封模式（裝置上沒有 sqlite3，由 App 用 SQLiteDatabase 讀腳本複製的複本）；目前書櫃是空的，只用假資料驗證過。
- **momoBOOK Reader 的另一個資料庫**（2026-12-26 補）：同一資料夾還有 `m_database`，裡面的 `m_books` 表有 `title`、`cover`、`openTime`、`readPercent` 等欄位（V05 實機確認）。0.6.0 兩個資料庫都會讀。
- 這些資料夾裡同時有圖書館帳號檔名，回報腳本只讀封面路徑那一行，不讀其他檔案、也不上傳。

## 20. KOReader 繁中字型不用另外下載（2026-12-19）

- HyRead 的 `files/` 內附三個 **SIL OFL 1.1** 開源字型（字型檔 name 表 ID 13 已確認）：`source_han_regular.otf`（思源宋體 TC，24 MB）、`jf-openhuninn-2.1.ttf`（粉圓）、`Iansui-Regular.ttf`（芫荽）。同資料夾的華康（DF*）字型是商業授權，不要複製。
- KOReader（Android）掃描 `/sdcard/fonts` 與 `/sdcard/koreader/fonts`。複製後在 `settings.reader.lua` 加 `["cre_font"] = "Source Han Serif TC",`（KOReader 沒在執行時改，否則離開時會被覆寫）。
- 預設中文後備字型是 Noto Sans CJK **SC**，「骨、直、角、令」等字是簡體字形；換成思源宋體 TC 後是台灣標準字形。
- .txt 也是用 CRE 引擎（日誌會載入 `libkoreader-cr`），但 KOReader 預設 `txt_preformatted = 1`，把整份當 `<pre>` 排：等寬字型（沒有中文字，退回 Noto Sans CJK SC）、保留原本換行。改 `["txt_preformatted"] = 0`（選單「自動判斷 TXT 版面」）才會依段落重排、用 `cre_font`，「第一章」這類短行會變成章節標題與目錄。
- `["text_lang_fallback"] = "zh-TW"`：沒標語言的檔案（.txt、很多 EPUB）改用繁中排版規則，標點置中、避頭尾；預設 en-US。

```sh
su -c 'mkdir -p /sdcard/koreader/fonts; cd /data/data/com.hyread.reader.v3/files; cp source_han_regular.otf jf-openhuninn-2.1.ttf Iansui-Regular.ttf /sdcard/koreader/fonts/'
```

## 21. 關螢幕手勢實測不可靠（2026-12-19）

- 晶片端確實會進入手勢休眠（`fts_gesture_suspend ... successfully`），也偶爾回報字母，但實機畫 O 多次只辨識到一次（還被認成 U），之後完全沒有 `get gesture data` 中斷。判定辨識率太低，不建議使用；momotune 預設關閉。
- 修正：App 的關閉指令原本含完整的 `service.d/momotune-gesture` 字串，`pkill -f` 會把執行指令的 shell 自己殺掉，導致開機腳本沒刪、晶片手勢模式沒關。音量鍵的關閉同樣問題，一併修正。

## 22. KOReader 繁中字典：萌典轉 StarDict（2026-12-19）

網路上找不到現成給 KOReader 的教育部國語辭典 StarDict 檔。做法：下載 [g0v/moedict-data](https://github.com/g0v/moedict-data) 的 `dict-revised.json.xz`（14.7 MB，教育部《重編國語辭典修訂本》），用 `tools/moedict2stardict.py` 轉成 StarDict（約 16 萬詞條、50 MB，含注音、拼音、詞性、例句），放到 `/sdcard/koreader/data/dict/moedict/`。

```sh
python -I tools/moedict2stardict.py dict-revised.json.xz out
adb shell mkdir -p /sdcard/koreader/data/dict/moedict
adb push out/moedict.ifo out/moedict.idx out/moedict.dict /sdcard/koreader/data/dict/moedict/
```

- 資料授權是 CC BY-ND 3.0 TW（禁止改作），所以 repo 只放轉檔腳本，**不放轉好的字典**，請自己轉、自己用。
- KOReader 內建的 sdcv 在 `/data/app/.../org.koreader.launcher-.../lib/arm64/libsdcv.so`（就是執行檔），可用 `LD_LIBRARY_PATH=<同資料夾> libsdcv.so -n --data-dir /sdcard/koreader/data/dict 詞` 在電腦上驗證。
- 中文長按只會選到一個字；要查詞，長按後拖曳選取整個詞。

## 23. 唯讀檢查（2026-12-26）

在測試機（彩色、V05、已 root）上只讀不寫，加上分析系統 App 的結果。「程式裡有」不等於「在面板上有效」，要看下一節的實驗。

### 顯示與系統

| 項目 | 觀察 |
|---|---|
| `einksettings` 的其他欄位 | 除了 DPI、刷新、全刷間隔，每個 App 還有**對比、漂白、動畫過濾**欄位，但切換 App 時系統不會套用（見下） |
| 動畫比例 | `window_animation_scale`、`transition_animation_scale`、`animator_duration_scale` 原廠就是 **0**，不需要再做「關閉動畫」功能 |
| 休眠模式 | `/sys/power/mem_sleep` 列出 `s2idle`、`deep`、`lite`、`ultra` 四種。平台支援哪些不代表可以隨意切換，momotune 不改它 |
| 除錯日誌 | 四個除錯日誌屬性出廠就是 `true`（logcat、kernel log、logpersist、墨案自己的 log）。關掉能不能省電還沒量 |
| `adb shell` 的身分 | 這台是 **uid 2000**，要再執行 `su` 才是 root。但 `bootstrap.rc` 已經把 uid 2000 加進 Magisk 授權表，`su` 不會再詢問，所以改完機仍然要關 USB 偵錯 |

### 顯示設定實際怎麼生效（靜態分析）

以下是讀 V05 的 SystemUI、framework、services 與 hardware composer 得到的行為，**除非另外註明，都還沒在實機目視確認**。

**每個 App 的設定，只有三種真的會在切換 App 時起作用：**

| 欄位 | 切換 App 時 |
|---|---|
| `refresh_mode` | 有作用。-1 跟隨全域；**4 會讓畫面停住，絕不可寫** |
| `refresh_frequency` | 有作用，但 `is_refresh_setting=0` 時一律當成 0。只想設全刷間隔也要把它設成 1（`refresh_mode` 留 -1 就跟隨全域） |
| `app_dpi` | 由 `package` 服務記在記憶體，App 建立畫面時套用 |
| `is_contrast_setting`、`app_contrast` | **沒有作用**：讀出來之後沒有套用 |
| `app_bleach_*` | **沒有作用**：切換時不讀 |
| `app_anim_filter` | **沒有作用**：讀出後丟棄 |

- 系統在 App 進入前景並閒置時才套用，所以改完要切到別的 App 再切回來。
- **DPI 重開機後會消失**：`package` 服務 201 只改記憶體，開機後系統不會依設定表重新套用。要在開機後再呼叫一次 201。交易碼 200 會寫進系統的 XML，但從程式看可能蓋壞別的項目，不要用。
- **對比、漂白、文字加粗其實都是全機設定**，做不成單一 App。
  - 對比：原廠滑桿寫的是全域屬性 `debug.sf.gamma.gamma`（0.3–1.7，預設 0.8）。
  - 漂白：全域設定 `Settings.System.app_bleach_filter`，只對圖示與有背景的元件加亮，自己畫頁面的閱讀引擎和 WebView 不受影響。
  - 文字加粗：Android 的「高對比文字」。

**黑白顯示是原廠就有的開關**：下拉「刷新模式」磚裡的「黑白顯示模式」，屬性 `persist.sys.mogu.eink_type`（1 黑白、0 彩色）。設成 1 後，hardware composer 改走灰階路徑，不做 RKCFA 彩色處理。它是全機設定、重開機保留、不需要 root，比 `persist.vendor.rkcfa.decolor` 合理；效果與殘影還沒目視確認。飽和度設 0 仍會走彩色處理，不能當成等於黑白。

> ⚠️ **原廠「刷新模式」視窗裡的「清晰模式」不要選。** 從程式看，它會把 `refresh_type` 寫成 4，就是第 2 節實測畫面停止更新的值；沒有自訂刷新的 App，每次切換還會再寫一次。

**「清除記憶體」會關掉 momotune**：原廠的清除記憶體會強制停止白名單以外的 App。名單寫死在系統裡，HyRead、KOReader、momotune 都不在其中。momotune 被強制停止後，鬧鐘與背景功能會停住，要再打開一次才恢復。

### KOReader 要辨識這台機器可用的欄位

KOReader 用 Android 的 `Build` 欄位辨認機型（[DeviceInfo.kt](https://github.com/koreader/android-luajit-launcher/blob/master/app/src/main/java/org/koreader/launcher/device/DeviceInfo.kt)），裡面已經有 InkPalm Plus 和 Moaan Mix7，還沒有 momoBOOK。這台的值：

| 欄位 | 值 |
|---|---|
| `MANUFACTURER` | `rockchip` |
| `BRAND` | `rockchip` |
| `MODEL` | `momoBOOK` |
| `DEVICE` | `rk3566_eink` |
| `HARDWARE` | `rk30board` |

`DEVICE` 和 `HARDWARE` 是 Rockchip 的通用名稱，其他機器也會有，判斷時要一起比對 `MODEL`。黑白機的值還沒有人提供。

### 和墨案（Moaan）的關係

系統裡看得到的證據：

- 系統 App 與類別的命名是 `com.moan.*`、`android.os.MoanWallPaper`，屬性是 `persist.sys.mogu.*`，全域刷新的設定叫 `moan_eink_mode`。
- EBC 驅動版本字串是 `5.05_y8_moan`；韌體名稱含 `EPD108`，社群改機紀錄也記載主機板標示 `Moaan EPD108`（[例](https://github.com/winstonjoe-prog/momobook-color-v06-open)）。
- `eink` 服務、`einksettings` 設定表、待機圖機制和墨案 InkPalm Plus 相同（[inkpalm-plus 的韌體筆記](https://github.com/rn-os/inkpalm-plus/blob/main/docs/firmware.md)）。

可以確定的是**軟體出自同一套系統**。momo 與墨案是否為代工關係，**沒有找到官方證實**，所以請不要把它當成已公布的事實；也不代表兩邊的韌體可以互刷。

## 24. 尚未做的實驗

以下都有程式或文件上的依據，但還沒在彩色 V05 上量測或目視確認，所以沒有放進建議值。要做的話：一次改一項、先記原值、測完還原。

| 實驗 | 想知道什麼 | 怎麼判斷 | 依據 |
|---|---|---|---|
| `sys.diff.percent` 設 30／50／70 | 畫面變動大時才全刷，能不能少一點殘影又不會一直閃 | 用眼睛看翻頁、開選單、捲動 | Rockchip Android 14 SDK 的對應屬性預設是 50；這台是 Android 11，屬性名稱不同，數值的意思由驅動決定，不一定相同 |
| 全機黑白 `persist.sys.mogu.eink_type=1` | 文字書是否更銳利、殘影如何 | 用眼睛比較，測完寫回 0 | 第 23 節 |
| 關閉四個除錯日誌屬性 | 省不省電 | 整晚掉電量，前後各量幾次 | 第 23 節 |
| 關螢幕時關閉 Wi-Fi 休眠連線 | 夜間掉電能少多少 | 整晚掉電量；同時確認保護套仍能喚醒、醒來能重新連線 | 尚無本機數據 |
| 彩色「飽和 90／亮度 45」對原廠 80／60 | 顏色是否比較好 | 盲測，亂序比較 | 同一份 SDK 說樣機以飽和 90、亮度 45 最佳；但那是 Rockchip 自己的參數（範圍 0–128、中間值 64），和墨案 0–100 的滑桿**刻度不同**，數字不能直接套用 |
