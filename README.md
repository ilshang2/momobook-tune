# momotune — momoBOOK 電子紙調校

momoBOOK 7 吋**彩色**閱讀器（ME0701-C-N）的電子紙調校工具與系統調查。有兩種用法：閱讀器上的 **App**，或電腦用 adb 執行的**腳本**。

momo 系統內建「每個 App 各自的電子紙設定」，原廠卻沒有做出入口。momotune 把它打開，另外加上翻頁加速、待機儀表板、無線傳書、圖書館一鍵登入等功能。

[English](README.en.md)｜[改機指南](docs/GUIDE.md)｜[技術調查](docs/FINDINGS.md)｜[閱讀 App 相容表](docs/COMPAT.md)｜[版本紀錄](CHANGELOG.md)

> **要不要 root？看功能。** 刷新、DPI、全刷間隔在一般身分下就能改，但這是在**已改機**的機器上用非 root 身分測的。**原廠未改機的機器沒有驗證過**，而且多份改機紀錄指出原廠會擋下 `adb install`，App 可能裝不進去。詳見[需要什麼](#需要什麼)。

## 功能需要什麼

| 功能 | 直接可用 | adb 授權一次 | root | `ha/` 腳本 | 無障礙 | 重開機 |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| 單一 App：清楚／快速、DPI、全刷間隔 | ✅ | | | | | |
| 情境組（0.6.0，實驗） | ✅ | | | | | |
| 全機黑白顯示（0.6.0） | ✅ | | | | | |
| 全螢幕刷新一次 | ✅ | | | | | |
| 全域清楚／快速 | | ✅ | | | | |
| 自動調光＋自動色溫（原廠隱藏功能） | | ✅ | | | | ✅ |
| 無線傳書 | ✅ | | | | | |
| 圖書館到期登記與提醒（0.6.0） | ✅ | | | | | |
| 系統健康頁、匯出／匯入設定（0.6.0） | ✅ ※ | | | | | |
| 圖書館一鍵登入（HyRead，0.7.0，併入後未在實機驗證） | | | | | ✅ | |
| 側邊面板、自動全刷（0.6.0，自動全刷為實驗） | | | | | ✅ | |
| 彩色對比（全機） | | | ✅ | | | |
| 翻頁加速 | | | ✅ | | | |
| 音量鍵翻頁 | | | ✅ | | | |
| 關螢幕手勢（實驗，辨識率低） | | | ✅ | | | |
| 待機儀表板／書封、閱讀紀錄 | | | ✅ | ✅ | | |
| HA 狀態卡、警報、留言、到期推播 | | | ✅ | ✅ | | |

- **adb 授權一次**：`adb shell pm grant tw.momotune android.permission.WRITE_SECURE_SETTINGS`。用腳本操作就不用授權。
- **`ha/` 腳本**：[`ha/`](ha/README.md) 裡的背景腳本，要 root。待機儀表板、書封、閱讀紀錄從 0.6.0 起**不需要 Home Assistant**；狀態卡、警報、留言、推播才需要。
- **直接可用**：不用 root，也不用 adb 授權。傳書與匯出設定第一次使用時，要在系統畫面允許「所有檔案存取權」。
- ※ 沒有 root 也能用，但看不到或還原不了需要 root 的項目，畫面會標「未知」。
- 標「實驗」的功能還沒在實機確認效果。

## 相容狀態

| 機型 | 韌體 | 狀態 |
|---|---|---|
| 彩色 ME0701-C-N | V05（`MOMO_EPD108_A06_T111_V05`） | ✅ 0.5.2 以前的功能都在這台測過（已 root） |
| 彩色 | V06 | ⚠️ 本專案沒有測。[YCH81/momobook-autokit](https://github.com/YCH81/momobook-autokit/blob/main/AI-RUNBOOK.md) 的紀錄是在已 root 的 V06 上用 momotune 0.5.2：翻頁加速、彩色對比 80、自動調光、待機書封。其他功能沒有提到 |
| 黑白 ME0701-B-N | — | ❓ 沒有驗證。面板與韌體不同，彩色相關功能沒有意義 |
| 原廠未改機 | 任何版本 | ❓ 沒有驗證 |

用過其他韌體或機型的話，歡迎開 [Issue](https://github.com/ilshang2/momobook-tune/issues) 回報，成功或失敗都有幫助。

## 圖書館一鍵登入（HyRead，0.7.0）

輸入一次帳號密碼、勾選圖書館，momotune 就自動操作官方 HyRead App，逐館「新增圖書館＋登入」。已登入的館會跳過。支援 25 間：22 縣市的公共圖書館、國家圖書館、國立臺灣圖書館、國資圖電子書服務平台。

> 這個功能來自獨立版 [hyread-batch](https://github.com/ilshang2/hyread-batch) 0.2.0。獨立版在實機跑過，**併入 momotune 後未在實機驗證**。非官方工具，與 HyRead、各圖書館無關。

1. 先安裝官方 HyRead 3，並打開過一次。
2. momotune 主畫面 →「圖書館一鍵登入（HyRead）」→「開啟無障礙設定」，打開「momotune 圖書館一鍵登入（HyRead）」。它和「momotune 側邊面板」是兩個開關，不用都開。
3. 回到這一頁，輸入帳號、密碼，按「存入」。**各館要用同一組帳號密碼**，不同組就分次登入。
4. 按「檢查登入狀態」→「勾選未登入」→「開始」。
5. **第一次只能試 1 館**：會停在登入頁讓你看過，按「繼續」才填入帳密送出。成功後才開放一次勾多間。

使用前要知道：

- **沒有借書證的館不要勾。** 每館每輪只送出一次；任一館失敗就整批停止、不重試，避免各館連續輸錯而鎖住帳號。
- **每館最多 3 台裝置。** 不要為了重來而移除、重裝 HyRead，重裝後可能被當成新裝置而占掉名額。
- **驗證碼要自己輸入**（例如國家圖書館）：助手會暫停，你登入後回「我的」頁按「繼續」。
- 執行中不要操作螢幕；側邊面板會暫時收起來。隨時可以按左上角的「停止」。
- 已經裝了獨立版的話，兩個無障礙服務只開一個。

**帳號密碼怎麼處理**：只放在記憶體，不寫檔、不進 log、剪貼簿、備份，也不在匯出設定與健康報告裡。按「清除」、重新開機、更新 momotune、按原廠「清除記憶體」，或到中午 12:00 就消失。momotune 因無線傳書有網路權限；登入助手的程式碼本身不連網、不傳送帳密（`tests/test_hyread.sh` 會檢查）。**想要完全沒有網路權限，請用[獨立版](https://github.com/ilshang2/hyread-batch)。**

## 0.6.0 新功能（併入 0.7.0）

- **系統健康頁**：韌體、root、儲存空間、已裝的閱讀 App 版本一頁看完，也會檢查和其他改機工具的衝突。報告可以匯出，序號、MAC、IP、權杖會先遮掉。
- **情境組**（實驗）：小說、漫畫、繪本、網頁、PDF，一次設好單一 App 的刷新與全刷間隔，也能存成自訂組。數值是起始建議，還沒逐一比較過。
- **全機黑白顯示**：使用原廠自己的開關，隨時可以切回彩色。
- **DPI 重開機後仍有效**：系統只把 DPI 記在記憶體，0.6.0 的 App 會在開機後重新套用。
- **書封待機支援更多來源**：HyRead 之外，加上 KOReader、讀墨、Kobo（未在實機驗證）；momoBOOK 的書櫃讀法也更新了，同樣待驗證。
- **HA 連線更省**：每輪合併成一次連線，用電池時拉長間隔，間隔可以自己設。從舊版更新要把 `ha/` 的三個檔一起換掉再重開機，見 [ha/README](ha/README.md)。
- **圖書館到期提醒**：手動登記書名、圖書館、到期日，前 3 天、前 1 天、當天提醒；待機畫面和 HA 也看得到。
- **音量鍵方向可以逐 App 設定**：給直排書用；看書時長按音量鍵也能反轉。「自動」判斷方向還沒在實機驗證。
- **側邊面板**：從螢幕邊緣展開，不離開書就能全刷、切換情境組、改字的大小、換到最近的 App。它是無障礙服務，只接收「換到哪個 App」，不讀畫面內容。
- **自動全刷**（實驗）：換 App 後、螢幕點亮後各閃一次清殘影，可以分別開關，要先開側邊面板。
- **傳書更安全**：驗證碼改 6 位數、連錯 5 次鎖定、傳到一半斷線不會留下壞檔；顯示網址 QR，也可以把書和 KOReader 匯出的書摘下載回電腦。
- **匯出／匯入設定**（存到 `/sdcard/momotune`，不含到期清單與 HA 權杖），還原也更可靠：寫入確認成功才會刪掉記住的原始值。

修正項目見 [CHANGELOG](CHANGELOG.md)。

## 需要什麼

- 電腦有 [adb](https://developer.android.com/tools/releases/platform-tools)，閱讀器已開 USB 偵錯（開法見[改機指南第 2 節](docs/GUIDE.md#2-進工程模式開-adb)）。
- **建議使用已改機的閱讀器。** 原廠系統會檢查系統類型並擋下 APK 安裝，`adb install` 也一樣（[bjo4](https://github.com/bjo4/momobook-open-system-skill/blob/main/skills/momobook-open-system/references/services-jar-patch.md)、[wonhao80016](https://github.com/wonhao80016/momobook-unlock/blob/main/docs/08-troubleshooting.md)、[q0821](https://github.com/q0821/momobook-v05-open) 的紀錄一致）。腳本不用安裝，理論上能在開了 adb 的原廠機執行，但沒有人回報過。

還沒改機？[docs/GUIDE.md](docs/GUIDE.md) 是從開箱到完成的完整流程，每一步都有過關條件。改機會失去保固，也可能弄壞機器。請 AI 助理協助的話，讓它先讀 [AGENTS.md](AGENTS.md)。

## 安裝 App

1. 從 [Releases](https://github.com/ilshang2/momobook-tune/releases) 下載 APK，執行 `adb install -r momotune-*.apk`。
2. 打開 momotune，點要調整的 App（至少要開過一次，系統才有它的設定）。
3. 需要全域刷新或自動調光時，用 adb 授權一次（指令見上表下方）。
4. 需要 root 的功能，Magisk 在這台**不會跳出授權視窗**，做法見[改機指南第 10 節](docs/GUIDE.md#10-momotune本-repo)。

自己編譯（JDK 17、Android SDK 35，除了登入助手用的 Kotlin 標準庫，沒有第三方相依）：

```sh
cd android && ./gradlew assembleDebug
./gradlew :hyread:testDebugUnitTest   # 登入助手的單元測試
cd .. && bash tests/run.sh      # 在 repo 根目錄執行，不需要閱讀器
```

### 連線與權限

App 沒有廣告、分析或自動更新，**不會主動連到外部網路**。會用到網路的只有：

- **無線傳書**：你按「開」時，App 在區網開一個網頁（`http://閱讀器IP:8080`），閒置 30 分鐘自動關閉。連線是**沒有加密的 HTTP**，同一個網路的人有機會看到內容與驗證碼，所以只在可信任的家用網路使用，不要在公共 Wi-Fi 開。
- **`ha/` 腳本**（選用，不經過 App）：連你自己的 Home Assistant；用書封待機時，如果封面是網址，會向該書店的圖片伺服器下載一次。沒有安裝就不會連線。

| 權限 | 用途 |
|---|---|
| `INTERNET`、`ACCESS_WIFI_STATE` | 無線傳書；登入助手不使用 |
| `FOREGROUND_SERVICE` | 無線傳書、登入助手的「帳號密碼卡」通知 |
| `FOREGROUND_SERVICE_SPECIAL_USE` | 「帳號密碼卡」通知（Android 14 以上才需要） |
| `MANAGE_EXTERNAL_STORAGE`（所有檔案存取權） | 收到的書存到 `/sdcard/Books`；設定匯出到 `/sdcard/momotune` |
| `KILL_BACKGROUND_PROCESSES` | 改 DPI 後讓 App 重新載入 |
| `WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` | 立架模式與到期提醒的鬧鐘 |
| `WRITE_SECURE_SETTINGS` | 全域刷新、自動調光；沒有用 adb 授權就不會生效 |
| 無障礙服務（兩個，分開開關） | 側邊面板：只接收換到哪個 App；圖書館一鍵登入：只讀取與操作 HyRead 的畫面 |

## 腳本（adb）

```sh
adb push momotune.sh /data/local/tmp/
adb shell sh /data/local/tmp/momotune.sh help
```

| 指令 | 作用 |
|---|---|
| `status` | 目前狀態 |
| `health [--json]` | 健康報告，只讀不寫 |
| `mode quick\|clear\|default` | 全域刷新（切換 App 後生效） |
| `app <套件名> mode quick\|clear\|default` | 單一 App 的刷新模式 |
| `app <套件名> dpi <160-480>\|default` | 單一 App 的 DPI（原廠 300；數字小＝字小） |
| `app <套件名> ghost <1-1000>\|default` | 單一 App 每 N 次局部刷新自動全刷一次 |
| `color saturation\|luminance\|depth <0-100>`、`color default` | 彩色參數（原廠 80／60／70；原廠「彩色模式」磚也能調） |
| `full` | 全螢幕刷新一次 |
| `light auto on\|off` | 自動調光＋自動色溫（重開機後生效） |
| `contrast <32-128>\|default` | 彩色對比，要 root：原廠 64，盲測選 80 |
| `fast on\|off` | 翻頁加速，要 root |
| `export [檔案]`、`import <檔案>` | 匯出、匯入設定 |
| `reset` | 還原腳本改過的設定，逐項回報 |

用腳本改的 `dpi` **重開機後會失效**，要重新執行一次；用 App 改的會自動重新套用。

要 root 的指令用 `adb shell su -c 'sh /data/local/tmp/momotune.sh fast on'`。套件名稱用 `adb shell pm list packages` 查。

`ghost` 數的是**面板刷新的次數**，不是頁數：一頁可能刷新不只一次，所以設 10 通常不到 10 頁就會全刷。

```sh
T="adb shell sh /data/local/tmp/momotune.sh"
$T app com.hyread.reader.v3 ghost 10     # HyRead：每 10 次刷新全刷一次清殘影
$T app org.cromite.cromite mode quick    # 瀏覽器捲動用快速模式
$T app tw.ebookservice.voler dpi 260     # 台灣雲端書庫：字小一點，一頁顯示更多
```

## 各功能說明

- **翻頁加速**：把 CPU、GPU 的最低頻率拉到「最低電壓檔」的上限（1104／600 MHz），不升壓。KOReader 實測從觸控到開始刷新由 383 ms 降到 263 ms，約快 31%。耗電影響還沒量。（[FINDINGS 第 8 節](docs/FINDINGS.md)）
- **彩色對比**：Rockchip 彩色處理的隱藏參數，原廠 64；一位使用者盲測選 80。（第 12 節）
- **音量鍵翻頁**：只在閱讀 App 裡變成上下頁，其他地方照常調音量。（[`keys/`](keys/README.md)）
- **待機儀表板**：關螢幕時顯示日期、農曆、天氣、HA 狀態卡、今日閱讀時間；也可以改成正在讀的書的封面。（[`ha/`](ha/README.md)）
- **狀態卡警報**：任何一項超過你設的門檻時，待機畫面加紅框與紅條。警報在**下一次連上 HA** 才會更新：預設接電 5 分鐘、電池 15 分鐘、電池夜間（23–06 時）30 分鐘一次；閱讀器休眠時腳本會停住，要等有人打開，或立架模式把它叫醒。**不要當成安全警報使用**，重要通知請用 HA 推播。
- **閱讀紀錄**：閱讀 App 在前景、最後操作 5 分鐘內才算。
- **KOReader 繁中**：字型、排版、[萌典字典](tools/moedict2stardict.py)的做法在 FINDINGS 第 20、22 節；裁白邊、匯出書摘在[改機指南 9.4](docs/GUIDE.md#94-koreader-小技巧)。

原廠下拉選單已有的「刷新」「刷新模式」「彩色模式」不重做。CPU、I/O、記憶體匯流排的其他調校實測沒有效果，不用改。

## 和 moobook-888-launcher 一起用

[moobook-888-launcher](https://github.com/tbdavid2019/moobook-888-launcher)（原 molauncher）是電子紙桌面，也內建了翻頁加速、音量鍵、待機圖等功能。兩個 App 可以同時安裝，但**下面這些功能只在其中一邊打開**：

| 功能 | 同時打開會怎樣 |
|---|---|
| 待機圖 | 兩邊寫同一個檔案，後寫的蓋掉前面的，畫面會變來變去 |
| 音量鍵翻頁 | 共用同一個按鍵設定檔、各有一支監聽程式，可能按一下翻兩頁；關掉一邊，另一邊也會失效 |
| 翻頁加速 | 共用同一個開機腳本，效果相同；一邊關掉，另一邊的畫面仍可能顯示「開」 |
| 關螢幕手勢 | 控制同一顆觸控晶片，關掉一邊會影響另一邊 |
| 無線傳書 | 都用 8080 連接埠、存到 `/sdcard/Books`，一次開一邊就好 |

建議：待機圖和按鍵選定一邊，另一邊**先在 App 裡關閉**再切換。kichhalauncher 的待機書封腳本也放在 momotune 用的 `/data/adb/momobook-ha/`，不要再安裝本專案的 `ha/` 蓋過去。

## 安全設計

- 只寫白名單裡的項目與數值範圍。會讓畫面停住的 `refresh_type=4`、面板電壓 `pmic_vcom` 一律不碰。
- ⚠️ 原廠下拉「刷新模式」裡的**「清晰模式」不要選**：從程式看，它會寫入 `refresh_type=4`，就是實測會讓畫面停止更新的值。
- 原廠的「清除記憶體」會強制停止 momotune，立架模式與到期提醒會跟著停住，再打開一次 App 就恢復。
- 對比、漂白在這台是全機設定，沒辦法只改一個 App，所以沒有做成單一 App 選項。
- 每個 App 第一次修改前會記下原始值，「還原」寫回這些值，不會清掉出廠就設好的 App。
- 腳本的備份放在 `/sdcard/momotune/`（不能寫時退回 `/data/local/tmp`）。App 和腳本各記各的原始值：用哪一個改的，就用哪一個還原。
- 不註冊桌面（HOME）：這台同時有兩個桌面 App 會讓系統反覆重啟。
- 移除 App **不會**自動還原設定，也不會刪掉 `/data/adb/service.d/` 的腳本。請先在 App 裡按「還原」再移除。
- 目前的 APK 用 debug 金鑰簽章，更換計畫見 [docs/SIGNING.md](docs/SIGNING.md)。

## 致謝

- [rn-os/inkpalm-plus](https://github.com/rn-os/inkpalm-plus)：墨案 InkPalm 的 `eink` 服務、設定表與屬性整理，本專案的起點
- [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open)：momoBOOK 彩色機改機流程
- [tbdavid2019/moobook-888-launcher](https://github.com/tbdavid2019/moobook-888-launcher)：momoBOOK 電子紙桌面與待機畫面
- [YCH81/momobook-autokit](https://github.com/YCH81/momobook-autokit)：V06 彩色機的實跑紀錄

與 momo、台灣大哥大、墨案無關。使用風險自負。

## 授權

Apache-2.0
