# momoBOOK 彩色機電子紙系統調查

機型：momoBOOK 7 吋彩色（ME0701-C-N，A06），RK3566，Android 11，韌體 `MOMO_EPD108_A06_T111_V05`。
面板：EBC 驅動 `5.05_y8_moan`，PMIC FP9931，waveform `570_VSK061_HV2301_EC070KC1C1_SC`。
系統由墨案（Moaan）製作，套件名稱都是 `com.moan.*`，電子紙基礎設施跟墨案 InkPalm 系列相同；InkPalm 的整理見 [rn-os/inkpalm-plus docs/firmware.md](https://github.com/rn-os/inkpalm-plus/blob/main/docs/firmware.md)。本文記錄**彩色機上不一樣的地方**和實測結果。

所有測試日期 2026-12-18。驗證方式：hardware composer（`hwc-eink-compositor-worker`）的 logcat `Y4Commit epd_mode = N`，以及驅動的 `/sys/devices/platform/ebc-dev/ebc_buf_state`（每個緩衝區的 `m = N`）。原始數據在 [`data/`](../data/)。

## 1. 三條免 root 的控制路徑

測試機已 root，但以下全部用 adb shell 的一般身分（uid 2000，不經過 `su`）完成：

| 路徑 | 用途 | 寫法 |
|---|---|---|
| `eink` 服務（`android.os.IEinkManager`，binder 5 `setProperty`） | 以 system 身分寫任意系統屬性，**沒有權限檢查** | `service call eink 5 s16 <key> s16 <value>` |
| SystemUI 的設定表 `content://com.android.systemui.eink/einksettings` | 每個 App 的 DPI、刷新、全刷間隔、對比 | `content update --uri … --bind … --where "package_name='…'"` |
| `Settings.Global.moan_eink_mode` | 全域刷新（快速設定磚用的那個） | `settings put global moan_eink_mode 0|1|2` |
| `package` 服務的墨案擴充（binder 201／203） | 立即套用／讀回某個 App 的 DPI | `service call package 201 s16 <pkg> i32 <dpi>` |

> 原廠未 root 的機器只要能開 ADB（歡迎畫面依序點四個角進工程模式），理論上也能用，但**尚未在原廠機上驗證**。

## 2. 刷新：彩色機的 hardware composer 會覆蓋你指定的波形

`android.os.EinkManager$EinkMode` 的波形代碼跟 Rockchip 相同（7 PART_GC16、9 PART_GLR16、12 A2、14 DU…）。不過在彩色機上，**`sys.eink.mode` 幾乎沒有作用**：

| 條件 | 實際採用的波形 |
|---|---|
| `persist.sys.mogu.refresh_type` = 0 或 1（原廠） | 一律 **7 PART_GC16**，不管 `sys.eink.mode` 設成 7、9 或 12 |
| `refresh_type` = 2 或 3 | 一律 **14 DU** |
| `persist.sys.mogu.smart_refresh_status` = 0 | 一律 **14 DU**（不論 `refresh_type` 0–4） |
| `refresh_type` = 4 | ⚠️ 先出現一次 21，之後**畫面完全停止更新**。不要用 |
| 全螢幕刷新（`sys.eink.one_full_mode_timeline` 換新值） | 7 之後接一次 **21**（彩色全刷波形，不在 `EinkMode` 列舉裡） |

和 InkPalm（黑白）不同：InkPalm 在 `refresh_type=0` 時會照 `sys.eink.mode` 指定的波形刷新，彩色機不會。實際能選的只有兩種：**清楚（GC16）**和**快速（DU）**。

momo 的設定 App 裡有一個做好但從未接上畫面的「刷新模式」對話框（`com.moan.setting.dialog.RefreshModeDialog`，選項 A2／PART_GC16／PART_GLR16），只寫 `sys.eink.mode`。從上表可以看出，就算把它接上也沒有效果。

### 每個 App 的設定（`einksettings`）

| 欄位 | 彩色機實測 |
|---|---|
| `refresh_mode` + `is_refresh_setting=1` | 被 SystemUI 轉成 `refresh_type`：**2 → DU**；0、1、7、9、12、14 都 → GC16 |
| `refresh_frequency` | 切到這個 App 時寫進 `persist.vendor.fullmode_cnt`（每 N 次局部刷新全刷一次）；-1 → 0（系統預設） |
| `app_dpi` + `is_dpi_setting=1` | 有效，App 重開後套用（原廠 300） |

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
| **每個 App 的刷新、DPI、全刷間隔、對比、漂白** | **沒有**：`com.android.systemui.moan.eink.EinkSettingsActivity` 有程式碼，但沒有在 manifest 註冊，也沒有任何地方呼叫 |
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

結論：**`min_freq` 設成 400 MHz 就能拿到幾乎全部的效果，翻頁快約 22%**。GPU 電源策略是 `coarse_demand`（閒置會斷電），額外耗電應該有限，但還沒量測（量電流需要拔掉 USB）。需要 root，重開機會恢復；要永久套用可以放進 Magisk 的 `service.d` 腳本：

```sh
echo 400000000 > /sys/class/devfreq/fde60000.gpu/min_freq
```

其他試過但沒有用的：
- `sys.eink.waiting.time`：只會在刷新後多等（500 → 完成延到 1365 ms），不會變快，維持未設定
- `persist.sys.refresh_skip_count` 0 和原廠 2：差異在誤差內
- 讓 KOReader 用快速模式（DU）：開始刷新反而慢約 100 ms
- RKCFA 警告寬度 1264 不是 64 的倍數，所以無法零複製；但這部分只花 ~7 ms，改不了也不值得
