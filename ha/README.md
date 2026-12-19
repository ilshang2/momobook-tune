# momoBOOK → Home Assistant

閱讀器每 5 分鐘把狀態送進 Home Assistant（需 root／Magisk）：

| 實體 | 內容 |
|---|---|
| `sensor.momobook_battery` | 電量 %，屬性：充電狀態、溫度、電壓 |
| `binary_sensor.momobook_screen` | 螢幕開／關 |
| `sensor.momobook_app` | 目前 App（HyRead、台灣雲端書庫、iLib、讀墨、momoBOOK、KOReader、桌面…），屬性：套件名 |
| `sensor.momobook_wifi` | Wi-Fi 訊號 dBm |

## 設計

- **不用裝 App、不常駐記憶體**：`HaPost.java` 編成 `hapost.dex`，由 `app_process` 執行，用 Android 內建的 HTTPS（支援 TLS 1.3；Magisk 內建的 busybox wget 連不上 HA 的 TLS 1.3）。
- **憑證釘選**：只信任設定檔裡指定指紋的那一張憑證，所以 HA 用自簽憑證也安全；指紋不符直接中斷，不會送出權杖。
- **權杖只存在閱讀器**：`/data/adb/momobook-ha/token`，權限 600、只有 root 讀得到，不進 repo。
- **不會為了回報叫醒閱讀器**：休眠時迴圈跟著暫停，醒來後下一輪補上。
- 用 HA REST API `POST /api/states/<實體>` 建立，沒有 unique_id，所以不能在 UI 改名；HA 重新啟動後要等下一次回報（最多 5 分鐘）才會出現。

## 安裝

```sh
# 1. HA 的憑證指紋（DER 的 SHA-256，小寫十六進位）
python -c "import ssl,hashlib,socket;c=ssl.create_default_context();c.check_hostname=False;c.verify_mode=ssl.CERT_NONE;print(hashlib.sha256(c.wrap_socket(socket.create_connection(('<HA 位址>',8123))).getpeercert(True)).hexdigest())"

# 2. 三個設定檔（在電腦上建立，傳完就刪）
echo https://<HA 位址>:8123 > url
echo <長期存取權杖> > token        # HA → 個人資料 → 安全性 → 長期存取權杖
echo <步驟 1 的指紋> > pin

# 3. 傳到閱讀器
for f in url token pin hapost.dex ha-report.sh; do adb push $f /data/local/tmp/; done
adb shell su -c 'D=/data/adb/momobook-ha; mkdir -p $D; cd /data/local/tmp; mv url token pin hapost.dex ha-report.sh $D/; chmod 700 $D; chmod 600 $D/url $D/token $D/pin; chmod 755 $D/ha-report.sh'
rm url token pin

# 4. 開機自動執行
adb shell su -c 'printf "%s\n" "#!/system/bin/sh" "nohup sh /data/adb/momobook-ha/ha-report.sh >/dev/null 2>&1 &" > /data/adb/service.d/momobook-ha.sh; chmod 755 /data/adb/service.d/momobook-ha.sh; sh /data/adb/service.d/momobook-ha.sh'
```

測試連線：

```sh
adb shell su -c 'CLASSPATH=/data/adb/momobook-ha/hapost.dex app_process /system/bin HaPost /data/adb/momobook-ha sensor.momobook_test "{\"state\":\"ok\"}"'
# 成功會印出 sensor.momobook_test 201（或 200）
```

## 移除

```sh
adb shell su -c 'rm -rf /data/adb/momobook-ha /data/adb/service.d/momobook-ha.sh; pkill -f ha-report.sh'
```

## 重新編譯 hapost.dex

```sh
javac --release 8 -encoding UTF-8 -d out HaPost.java
d8 --min-api 24 --output . out/*.class    # 產生 classes.dex，改名成 hapost.dex
```

## 桌面狀態卡（選用）

momotune 0.4.0 起附「HA 狀態卡」桌面小工具，可以把 HA 裡任何實體（例如畜舍溫溼度、CO₂）顯示在 molauncher 的小工具欄。App 本身不連網、不存權杖；由上面的 `ha-report.sh` 每 5 分鐘讀 HA，再用 `am broadcast` 把文字送給小工具。

1. 在 `/data/adb/momobook-ha/card` 寫要顯示的實體（只有 root 讀得到）：

   ```
   title=畜舍
   溫度|sensor.xxx_temperature|1
   濕度|sensor.xxx_humidity|0
   CO₂|sensor.xxx_co2|0
   風扇|input_boolean.xxx_fan|on=運轉;off=停止
   ```

   每行 `標籤|entity_id|格式|警示`：第 4 欄可省略，寫 `>2500`、`<10` 或 `=off`，條件成立時該項在小工具與待機圖上變紅色（彩色電子紙看得出來）。格式是數字代表小數位數（自動加上 HA 的單位），`on=…;off=…` 代表把狀態換成文字。兩個一行排成左右兩欄。
2. molauncher 小工具欄按「更換」選「HA 狀態卡」。若跳不出來，先 `adb shell appwidget grantbind --package local.momobook.dashboard`。
3. 讀取用的是同一個 `hapost.dex`：只給 entity_id、不給 JSON 時改成 GET。

> 注意：在 Windows 上編輯 `ha-report.sh` 要保持 LF 換行，CRLF 會讓閱讀器的 mksh 回報 `syntax error: unexpected 'in'`。

## 待機儀表板與閱讀時間（選用）

momoBOOK 螢幕關閉時，hwcomposer 會把 `persist.sys.mogu.wallpaper` 指到的 PNG（1264×1680）畫到電子紙上，而且**每次關螢幕都重新讀檔**（log：`hwc_set_power_mode … user_def_img = /data/mogu/dash.png`）。所以只要在關螢幕前把圖換掉，待機畫面就是即時的。

- 建立 `/data/adb/momobook-ha/dash`（或在 momotune「待機儀表板」選「開」）：每輪回報時 momotune 畫出日期、農曆、國定假日倒數、天氣（借用 molauncher 已抓的 Open-Meteo 資料）、HA 狀態卡、今日閱讀與近 7 天長條圖，腳本複製到 `/data/mogu/dash.png`。
- `dash` 的內容是「立架模式」分鐘數：大於 0 時 momotune 用 AlarmManager 每 N 分鐘叫醒閱讀器 45 秒，腳本更新資料後開關螢幕一次讓待機圖重畫；只在接著電源時重畫（`dash_always` 檔案存在則不限）。
- 閱讀時間：螢幕亮著、前景是閱讀 App（HyRead、台灣雲端書庫、iLib、讀墨、momoBOOK、KOReader）時，把兩輪之間的秒數累加到 `read/日期`，也送到 HA 的 `sensor.momobook_reading_today`（分鐘）。
- 改回原廠待機圖：`resetprop -p --delete persist.sys.mogu.wallpaper`，刪掉 `dash`。

## HA 留言（選用）

在 HA 建一個文字輔助實體 `input_text.momobook_message`（或在 card 檔加一行 `message=其他實體`），內容非空時，小工具標題旁與待機圖上方會出現紅色留言，例如「記得幫火雞換水」；清空就消失。閱讀器使用中 5 分鐘內、立架模式下 30 分鐘內更新。

## 待機圖樣式：書封

momotune「待機儀表板」下方選「書封」：螢幕關閉時顯示 HyRead 最後閱讀那本書的封面（彩色，HyRead 存在 `shared_prefs/HIBERNATE_PIC.xml` 的 `LastReadCover`，約 400×410），下方一條日期、農曆、今日閱讀與電量；HA 留言或低電量提醒會取代農曆那一格（紅字）。回報腳本每輪檢查封面有沒有換書。

也支援 momoBOOK Reader：腳本把它的書櫃資料庫（`mybook-room.db`）複本放進 momotune，App 查 `Book` 表 `lastReadTime` 最新的那本，和 HyRead 比誰最近讀過就顯示誰的封面（封面是本機檔就複製、是網址就用 Magisk busybox 下載）。用假資料測過切換邏輯；等實際買書後再確認欄位內容。

## 範例設定

`examples.yaml`：留言輔助實體、電量低推播、晚上閱讀提醒、儀表板卡片，複製需要的段落即可。

## 家裡書庫（Calibre-Web＋KOReader OPDS）

HA 的「本機媒體」只認圖片、影音：電子書不會被列出，`/media/local/…` 也下載不了（404），所以不能直接拿來放書。改用 HA 官方社群附加元件 **Calibre-Web**（`hassio-addons/app-calibre-web`）：

1. 安裝並啟動。第一次啟動會在 `/media/books` 建空書庫，上傳功能預設開啟。
2. 附加元件的「網路」設定把 `8083/tcp` 對應到 8083（KOReader 要直接連，不能走 Ingress）。
3. **馬上登入改掉預設密碼**（admin／admin123，全世界都一樣）。
4. 加書：手機或電腦瀏覽器開 `http://<HA 位址>:8083`，按上方「+」上傳 EPUB／PDF（直接把檔案丟進資料夾不會出現在書庫）。
5. KOReader：檔案瀏覽器上方選單 → 搜尋圖示 → OPDS 書目 → 新增，網址 `http://<HA 位址>:8083/opds`，帳號密碼用 Calibre-Web 的。
