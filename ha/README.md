# momoBOOK → Home Assistant

閱讀器的背景腳本（需 root／Magisk），做兩件事：

- **本機**：統計閱讀時間、更新待機儀表板與書封。不設定 Home Assistant 也能用。
- **Home Assistant（選用）**：定時把下面的狀態送進 HA，並讀幾個實體顯示在桌面小工具與待機圖上。

> **不能當安全警報用。** 閱讀器休眠時腳本完全停住，HA 那邊就算出事，也要等閱讀器下次醒來、連上 Wi-Fi 才會顯示。畜舍斷電、高溫這類警報請用 HA 直接推播到手機。

| 實體 | 內容 |
|---|---|
| `sensor.momobook_battery` | 電量 %，屬性：充電狀態、溫度、電壓 |
| `binary_sensor.momobook_screen` | 螢幕開／關 |
| `sensor.momobook_app` | 目前 App（HyRead、台灣雲端書庫、iLib、讀墨、momoBOOK、KOReader、桌面…），屬性：套件名 |
| `sensor.momobook_wifi` | Wi-Fi 訊號 dBm |
| `sensor.momobook_reading_today` | 今日閱讀分鐘，屬性：本週、上週、近 30 天、連續天數 |
| `sensor.momobook_due` | 借書最近一本剩幾天（沒有就是 unknown），屬性：`items` 清單、`overdue` 過期幾本。在 momotune 用過「借書到期」才有 |

## 設計

- **不用裝 App、不常駐記憶體**：`HaPost.java` 編成 `hapost.dex`，由 `app_process` 執行，用 Android 內建的 HTTPS（支援 TLS 1.3；Magisk 內建的 busybox wget 連不上 HA 的 TLS 1.3）。
- **憑證釘選**：只信任設定檔裡指定指紋的那一張憑證，所以 HA 用自簽憑證也安全；指紋不符直接中斷，不會送出權杖。
- **權杖只存在閱讀器**：`/data/adb/momobook-ha/token`，權限 600、只有 root 讀得到，不進 repo。
- **一輪只開一個程序、一條連線**：所有寫入與讀取排成一批送出，總共最多 25 秒；第一筆就連不上、權杖被拒或 HA 還沒起來，後面的就不送了。
- **不會為了回報叫醒閱讀器**：休眠時迴圈跟著暫停，醒來約 20 秒後（等 Wi-Fi 接上）補上。
- **連不上 HA 時**：狀態卡保留上次的資料與警示，標成「資料停在 HH:MM」，不會把斷線當成警報解除。1 分鐘後再試，之後間隔加倍，最長 30 分鐘。
- 只會有一份在跑：重複啟動時，後來的那份自己結束。
- 用 HA REST API `POST /api/states/<實體>` 建立，沒有 unique_id，所以不能在 UI 改名；HA 重新啟動後要等下一次回報才會出現。

## 多久回報一次

| 情況 | 預設 |
|---|---|
| 接著電源 | 5 分鐘 |
| 使用電池 | 15 分鐘 |
| 使用電池，23:00–06:00 | 30 分鐘 |

要改就建立 `/data/adb/momobook-ha/interval`，一行三個數字（分鐘，1–1440），依序是「電源 電池 電池夜間」，例如 `5 15 30`；只寫一個數字就三種情況都用它。改完下一輪生效，不用重開。環境變數 `INTERVAL`（秒）仍可用，而且優先。

這只影響跟 HA 連線的頻率。閱讀時間另外每 60 秒在本機記一次，待機圖的內容在螢幕亮著時每 5 分鐘更新一次，離開閱讀 App 時也會更新。

## 安裝

不用 HA 的話，跳過步驟 1、2，步驟 3 也不用傳 `url token pin hapost.dex`。

```sh
# 1. HA 的憑證指紋（DER 的 SHA-256，小寫十六進位）
python -c "import ssl,hashlib,socket;c=ssl.create_default_context();c.check_hostname=False;c.verify_mode=ssl.CERT_NONE;print(hashlib.sha256(c.wrap_socket(socket.create_connection(('<HA 位址>',8123))).getpeercert(True)).hexdigest())"

# 2. 三個設定檔（在電腦上建立，傳完就刪）
echo https://<HA 位址>:8123 > url
echo <長期存取權杖> > token        # HA → 個人資料 → 安全性 → 長期存取權杖
echo <步驟 1 的指紋> > pin

# 3. 傳到閱讀器
for f in url token pin hapost.dex lastread.dex ha-report.sh; do adb push $f /data/local/tmp/; done
adb shell su -c 'D=/data/adb/momobook-ha; mkdir -p $D; cd /data/local/tmp; mv url token pin hapost.dex lastread.dex ha-report.sh $D/; chmod 700 $D; chmod 600 $D/url $D/token $D/pin; chmod 755 $D/ha-report.sh'
rm url token pin

# 4. 開機自動執行
adb shell su -c 'printf "%s\n" "#!/system/bin/sh" "nohup sh /data/adb/momobook-ha/ha-report.sh >/dev/null 2>&1 &" > /data/adb/service.d/momobook-ha.sh; chmod 755 /data/adb/service.d/momobook-ha.sh; sh /data/adb/service.d/momobook-ha.sh'
```

從舊版更新：傳新的 `ha-report.sh`、`hapost.dex`、`lastread.dex` 過去（三個要一起換），再重開機。

測試連線：

```sh
adb shell su -c 'CLASSPATH=/data/adb/momobook-ha/hapost.dex app_process /system/bin HaPost /data/adb/momobook-ha sensor.momobook_test "{\"state\":\"ok\"}"'
# 成功會印出 sensor.momobook_test 201（或 200）
```

出問題時看 `/data/adb/momobook-ha/tmp/ha.err`（上一次連線的錯誤，不含權杖與位址）。

## 權杖風險與權限較小的作法（選用）

`POST /api/states/…` 只有管理員能用（[HA REST API 文件](https://contributors.home-assistant.io/core/internals/rest-api/)標為 Admin），所以上面的作法要放**管理員**的長期權杖。權杖檔只有 root 讀得到，但閱讀器遺失、或裝了別的 root 程式時，拿到權杖的人可以完全控制 HA。

- 權杖取名「momoBOOK」，單獨給閱讀器用；遺失時到 HA 個人資料 → 安全性把它刪掉，立刻失效。
- **只讀不寫**：在 HA 另外建一個不是管理員的使用者，用它的權杖，並在閱讀器建立空檔 `/data/adb/momobook-ha/readonly`。狀態卡、留言、待機圖照常，只是 HA 看不到閱讀器的電量與閱讀時間。注意：不是管理員的帳號仍可能操作家電，只是不能改系統設定。沒建立 `readonly` 就用一般帳號，HA 會回 401，腳本會當作連不上。
- **用 webhook 寫入（未在實機驗證）**：一般使用者的權杖負責讀，狀態改送到 webhook。在 HA 照 `examples.yaml` 第 4 段設定，再把同一個 webhook ID 寫進 `/data/adb/momobook-ha/webhook`（權限 600）。ID 等於密碼，`local_only: true` 只接受區網連線。ID 打錯時 HA 不一定會報錯，設好後請到 HA 確認數值有更新。

## 移除

```sh
adb shell su -c 'rm -rf /data/adb/momobook-ha /data/adb/service.d/momobook-ha.sh; pkill -f ha-report.sh'
```

## 重新編譯 dex

需要 JDK 17 與 Android SDK（platform 35、build-tools 35.0.0）。在 `ha/` 執行，輸出資料夾要先建好：

```sh
AJ=$ANDROID_HOME/platforms/android-35/android.jar
D8="java -cp $ANDROID_HOME/build-tools/35.0.0/lib/d8.jar com.android.tools.r8.D8 --release --min-api 30 --lib $AJ"
mkdir -p out/h out/l
javac --release 8 -encoding UTF-8 -d out/h HaPost.java
$D8 --output out/h out/h/*.class && mv out/h/classes.dex hapost.dex
javac -source 8 -target 8 -bootclasspath $AJ -encoding UTF-8 -d out/l LastRead.java
$D8 --output out/l out/l/*.class && mv out/l/classes.dex lastread.dex
```

`HaPost --batch` 的輸入與輸出格式寫在 `HaPost.java` 檔頭。測試：`bash tests/run.sh ha`（腳本）、`bash tests/run.sh HaPost`。

## 桌面狀態卡（選用）

momotune 0.4.0 起附「HA 狀態卡」桌面小工具，可以把 HA 裡任何實體（例如畜舍溫溼度、CO₂）顯示在 molauncher 的小工具欄。App 本身不連網、不存權杖；由上面的 `ha-report.sh` 讀 HA，再用 `am broadcast` 把文字送給小工具。

1. 在 `/data/adb/momobook-ha/card` 寫要顯示的實體（只有 root 讀得到）：

   ```
   title=畜舍
   溫度|sensor.xxx_temperature|1
   濕度|sensor.xxx_humidity|0
   CO₂|sensor.xxx_co2|0
   風扇|input_boolean.xxx_fan|on=運轉;off=停止
   ```

   每行 `標籤|entity_id|格式|警示`：第 4 欄可省略，寫 `>2500`、`<10` 或 `=off`，條件成立時該項在小工具與待機圖上變紅色（彩色電子紙看得出來）。格式是數字代表小數位數（自動加上 HA 的單位），`on=…;off=…` 代表把狀態換成文字。兩個一行排成左右兩欄。

   感測器是 `unavailable`、`unknown`、空值或不存在時，該項標「離線」，不拿來判斷警示；原本就在警示中的，離線後仍維持警示，直到讀到正常的值。
2. molauncher 小工具欄按「更換」選「HA 狀態卡」。若跳不出來，先 `adb shell appwidget grantbind --package local.momobook.dashboard`。
3. 讀取用的是同一個 `hapost.dex`，跟回報排在同一批。

> 注意：在 Windows 上編輯 `ha-report.sh` 要保持 LF 換行，CRLF 會讓閱讀器的 mksh 回報 `syntax error: unexpected 'in'`。

## 待機儀表板與閱讀時間（選用）

momoBOOK 螢幕關閉時，hwcomposer 會把 `persist.sys.mogu.wallpaper` 指到的 PNG（1264×1680）畫到電子紙上，而且**每次關螢幕都重新讀檔**（log：`hwc_set_power_mode … user_def_img = /data/mogu/dash.png`）。所以只要在關螢幕前把圖換掉，待機畫面就是即時的。

- 建立 `/data/adb/momobook-ha/dash`（或在 momotune「待機儀表板」選「開」）：momotune 畫出日期、農曆、國定假日倒數、天氣（借用 molauncher 已抓的 Open-Meteo 資料）、HA 狀態卡、今日閱讀與近 7 天長條圖，腳本等新圖真的寫完才複製到 `/data/mogu/dash.png`。內容沒變就不重畫，最多隔一小時更新一次時間。
- `dash` 的內容是「立架模式」分鐘數：大於 0 時 momotune 用 AlarmManager 每 N 分鐘叫醒閱讀器 45 秒，腳本更新資料，內容有變才開關螢幕一次讓待機圖重畫。只在接著電源時做（`dash_always` 檔案存在則不限）；沒接電源時不會為了這個醒來。
- 警示項目有變化時，不管有沒有接電源都會重畫，**但要腳本正在執行才行**。沒接電源又休眠時腳本不會跑，要等下次有人打開閱讀器、或立架模式把它叫醒。
- 重畫前會先確認螢幕是關的；開著的 2 秒內如果有人操作，就讓螢幕留著，不關掉。
- 閱讀時間：螢幕亮著、前景是閱讀 App（HyRead、台灣雲端書庫、iLib、讀墨、momoBOOK、KOReader、Kobo）時，累加到 `read/日期`（秒），也送到 HA 的 `sensor.momobook_reading_today`（分鐘）。休眠的時間不算，跨午夜分兩天記，超過 5 分鐘沒翻頁就停止計時。
- 改回原廠待機圖：`resetprop -p --delete persist.sys.mogu.wallpaper`，刪掉 `dash`。

## HA 留言（選用）

在 HA 建一個文字輔助實體 `input_text.momobook_message`（或在 card 檔加一行 `message=其他實體`），內容非空時，小工具標題旁與待機圖上方會出現紅色留言，例如「記得澆花」；清空就消失。下一次跟 HA 連線時更新（見「多久回報一次」）。

## 待機圖樣式：書封

momotune「待機儀表板」下方選「書封」：螢幕關閉時顯示最後閱讀那本書的封面，下方一條日期、農曆、今日閱讀與電量；HA 留言或低電量提醒會取代農曆那一格（紅字）。腳本把各 App 最後閱讀的封面放進 momotune（`cover_<來源>.jpg`，檔案時間＝最後閱讀時間），App 挑最新的那張。

| 來源 | 怎麼找 | 狀態 |
|---|---|---|
| HyRead | `HIBERNATE_PIC.xml` 的 `LastReadCover`（約 400×410） | 實機可用 |
| momoBOOK Reader | `m_database` 的 `m_books`（`openTime`、`cover`），加上 `mybook-room.db` 的 `Book` | 欄位來自其他專案，未在本機驗證 |
| KOReader | `koreader/history.lua` 第一筆，取 EPUB 內的封面或 PDF 第 1 頁；其他格式沒有封面 | 用自製 EPUB 測過，未在實機驗證 |
| 讀墨 | `mooReaderDBv1.db` 的 `USER_READING`、`USER_BOOKS` | 欄位來自其他專案，未在本機驗證 |
| Kobo | `Kobo` 資料庫，或 Kobo 11 以後結尾是 `_database` 的資料庫 | 欄位來自其他專案，未在本機驗證 |

- 資料庫由 `lastread.dex` 查詢（裝置上沒有 sqlite3）；沒有這個檔時，只有 HyRead、momoBOOK 與 KOReader 的 EPUB 有封面。
- 封面是網址時，會向該書店的圖片伺服器下載一次。書名與封面只留在閱讀器，不送到 HA。
- 讀墨、Kobo 的查詢與 PDF 縮圖改自 [YCH81/kichhalauncher](https://github.com/YCH81/kichhalauncher) 的 `standby/`（Apache-2.0）。

## 範例設定

`examples.yaml`：留言輔助實體、電量低推播、晚上閱讀提醒、每週報告、借書到期提醒、儀表板卡片、webhook 接收，複製需要的段落即可。

## 家裡書庫（Calibre-Web＋KOReader OPDS）

HA 的「本機媒體」只認圖片、影音：電子書不會被列出，`/media/local/…` 也下載不了（404），所以不能直接拿來放書。改用 HA 官方社群附加元件 **Calibre-Web**（`hassio-addons/app-calibre-web`）：

1. 安裝並啟動。第一次啟動會在 `/media/books` 建空書庫，上傳功能預設開啟。
2. 附加元件的「網路」設定把 `8083/tcp` 對應到 8083（KOReader 要直接連，不能走 Ingress）。
3. **馬上登入改掉預設密碼**（admin／admin123，全世界都一樣）。
4. 加書：手機或電腦瀏覽器開 `http://<HA 位址>:8083`，按上方「+」上傳 EPUB／PDF（直接把檔案丟進資料夾不會出現在書庫）。
5. KOReader：檔案瀏覽器上方選單 → 搜尋圖示 → OPDS 書目 → 新增，網址 `http://<HA 位址>:8083/opds`，帳號密碼用 Calibre-Web 的。
