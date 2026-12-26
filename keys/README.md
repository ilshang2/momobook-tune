# 音量鍵翻頁

momoBOOK 只有電源鍵和兩個音量鍵。這裡把音量鍵變成實體翻頁鍵：在閱讀 App（HyRead、台灣雲端書庫、iLib、讀墨、momoBOOK）裡音量下＝下一頁、音量上＝上一頁；KOReader 送 PAGE_DOWN／PAGE_UP；其他地方照常調音量。

最簡單的方式是在 momotune App 開啟「音量鍵翻頁」（需 root）。安裝腳本每一步都檢查，失敗會回復原狀；如果 molauncher／moobook-888-launcher 已經裝了同類腳本，或系統已有內容不同的 `gpio-keys.kl`，會拒絕並說明原因。

## 直排書（由右往左翻）

設定檔 `/data/adb/momotune-keys.conf`，每個 App 一行，改完立即生效：

| 值 | 音量下 |
|---|---|
| `normal` | 點右緣 |
| `reverse` | 點左緣（直排書） |
| `auto` | 看書檔標示的方向，看不出來就當 `normal`。只有 HyRead、iLib 支援 |

- **看書時長按音量鍵約 0.8 秒後放開**：把目前 App 的方向反過來並寫回設定檔，畫面全刷一次當作回饋。原本是 `auto` 的 App 會變成固定方向，要改回自動請到 momotune「側邊面板與按鍵」。
- `auto` 的判斷：從 App 記錄的最後閱讀封面（或更新的單本設定檔）找到書的資料夾，讀 OPF 的 `page-progression-direction`。**還沒在實機驗證**，判斷錯時長按切換即可。
- 其他閱讀 App 想用音量鍵翻頁，加一行 `套件名稱=normal` 就好。KOReader 自己會處理方向，不會重複反轉。
- 閱讀 App 裡是放開按鍵時才翻頁（要分辨長按）；查前景 App 在按下時就先做。

## 做法（不用重開機、不改 system 分割區）

1. `gpio-keys.kl` 放到 `/data/system/devices/keylayout/`（Android 會在 system／vendor 都沒有同名檔時讀這裡），把 114／115 改成系統不處理的 F11／F12，系統就不會調音量、不跳音量面板。
2. 重新綁定驅動讓 InputReader 重讀對應檔：`echo gpio-keys > /sys/bus/platform/drivers/gpio-keys/unbind`，再 `> bind`。`dumpsys input` 會顯示 `KeyLayoutFile: /data/system/devices/keylayout/gpio-keys.kl`。
3. `momotune-keys.sh`（放 `/data/adb/service.d/`）用 `getevent` 讀原始按鍵，看前景 App 決定點左右邊緣翻頁或送音量鍵。

只會跑一份（鎖在 `/dev/.momotune-keys`）。驅動重新綁定後，舊的 `getevent` 可能不會自己結束而一直空轉，所以腳本每 30 秒檢查裝置節點有沒有換新，換了就重新接上；讀不到裝置時等待時間逐次加倍，最多 60 秒。

## 實驗：fast_tap

`input tap` 每次要約 1 秒（啟動 Java 程式）。設定檔 `fast_tap=1` 改成直接寫觸控事件（`sendevent`），預設關閉，**沒有在實機驗證**。風險：可能點不到、或干擾同時進行的手指觸控。只有觸控晶片回報的座標範圍是 1264×1680、螢幕沒旋轉時才會用，其他情況自動改回 `input tap`。

## 還原

在 momotune 關閉；或刪掉 kl 檔與腳本，再重新綁定一次驅動（或重開機）。設定檔會保留。
