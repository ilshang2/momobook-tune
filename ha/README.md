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
