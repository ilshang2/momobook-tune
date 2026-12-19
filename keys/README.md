# 音量鍵翻頁

momoBOOK 只有電源鍵和兩個音量鍵。這裡把音量鍵變成實體翻頁鍵：在閱讀 App（HyRead、台灣雲端書庫、iLib、讀墨、momoBOOK）裡音量下＝下一頁、音量上＝上一頁；KOReader 送 PAGE_DOWN／PAGE_UP；其他地方照常調音量。

做法（不用重開機、不改 system 分割區）：

1. `gpio-keys.kl` 放到 `/data/system/devices/keylayout/`（Android 會在 system／vendor 都沒有同名檔時讀這裡），把 114／115 改成系統不處理的 F11／F12，系統就不會調音量、不跳音量面板。
2. 重新綁定驅動讓 InputReader 重讀對應檔：`echo gpio-keys > /sys/bus/platform/drivers/gpio-keys/unbind`，再 `> bind`。`dumpsys input` 會顯示 `KeyLayoutFile: /data/system/devices/keylayout/gpio-keys.kl`。
3. `momotune-keys.sh`（放 `/data/adb/service.d/`）用 `getevent` 讀原始按鍵，看前景 App 決定點左右邊緣翻頁或送音量鍵。

還原：刪掉 kl 檔與腳本，再重新綁定一次驅動（或重開機）。
