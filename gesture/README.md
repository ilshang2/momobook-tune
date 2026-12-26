# 關螢幕手勢

momoBOOK 的觸控晶片 `fts_ts`（FocalTech）原本就會辨識關螢幕時畫的字母（W E U O S L Z C V M 與上下左右滑），只是原廠沒打開 `fts_gesture_mode`。這個腳本開機時打開它，並監聽觸控裝置送出的按鍵：畫 O 開 HyRead（圓沒閉合時晶片會回報 U 或 C，對應表三個都設成 HyRead）、畫 M 開 momoBOOK、往上滑回桌面。

```sh
adb push momotune-gesture.sh /data/local/tmp/
adb push momotune-gesture.conf /data/local/tmp/
adb shell su -c 'cp /data/local/tmp/momotune-gesture.sh /data/adb/service.d/ && chmod 755 /data/adb/service.d/momotune-gesture.sh && cp /data/local/tmp/momotune-gesture.conf /data/adb/'
```

- 對應表 `/data/adb/momotune-gesture.conf`：`KEY_字母=套件名稱`，或 `home`。沒有這個檔就不啟用。
- 每次辨識到的手勢記在 `/data/adb/momotune-gesture.log`，可以用來看晶片實際送出哪個字母。
- 沒有真正觸控時可以用 `sendevent /dev/input/event2 1 46 1; sendevent /dev/input/event2 0 0 0` 模擬一個 KEY_C 測流程。
- 只會跑一份：重複啟動時，後來的那一份直接結束（鎖在 `/dev/.momotune-gesture`，重開機自動消失）。
- 在 momotune App 裡開啟時，如果 molauncher 等工具已經裝了同類腳本，會拒絕並說明原因。
- 關閉：刪掉 conf 與腳本，`echo 0 > /sys/devices/platform/fe5a0000.i2c/i2c-1/1-0038/fts_gesture_mode`。

> 狀態：流程已驗證；休眠中畫字母能不能把機器叫醒，還要實際測試。
