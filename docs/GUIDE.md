# momoBOOK 彩色機：從開箱到完整改機（實機走過一遍的流程）

這份是 2026-12-18～19 在一台 momoBOOK 7 吋**彩色**閱讀器上，從全新開箱一路做到「root＋第三方書城＋電子紙調校＋momotune」的完整紀錄。寫給**想自己改機的人**，也寫給**協助別人改機的 AI 助理**：每一步都有「做什麼、怎麼確認成功、失敗時怎麼辦」，踩過的坑寫在對應的步驟裡。

> ⚠️ 改機會失去保固，操作錯誤可能讓機器無法開機。這是一台機器的實測紀錄，不是保證。**所有位址、雜湊都要用你自己機器讀出來的值確認，不要照抄。**

刷機骨幹（第 1–6 步）沿用 [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open)，它整理了 kywk、jinly18 在黑白機上的做法。這份文件補上**實際操作時遇到、原文沒寫的坑**，以及**刷完之後**的部分（第 7 步起）。

---

## 0. 先看這裡：總覽與檢查點

| 步驟 | 內容 | 過關條件（沒過就不要往下） |
|---|---|---|
| 1 | 驗機、確認韌體 | 硬體正常；韌體是 V05 或 V06（V02 要先 OTA，V06 以上先停） |
| 2 | 系統重置 → 工程模式 → ADB | `adb devices` 顯示 `device` |
| 3 | 讀規格與分區表 | 記下目前槽位（`_a`／`_b`）、boot 位址 |
| 4 | 做無限制 loader、進 Maskrom、備份 | 讀兩次，SHA-256 相同、大小正好 243,269,632 bytes、boot 開頭是 `ANDROID!` |
| 5 | 在機器上用 Magisk 修補**自己的** boot＋bootstrap.rc | kernel／dtb 與原廠逐位元相同，只有 ramdisk 變 |
| 6 | 只寫目前槽的 boot → 回讀 → 開機 | 回讀雜湊一致；`ro.build.type=userdebug`、`adb install` 可用、`su` 可用 |
| 7 | 停 OTA、裝模組（新 WebView＋ZRAM） | WebView 153、`/proc/swaps` 有 zram |
| 8 | 桌面、瀏覽器、Aurora、書城 App | 每個 App 都能開，沒有 root／GMS 警告 |
| 9 | 中文語言包、效能、閃退修正 | 介面中文；HyRead 看繪本不閃退 |
| 10 | momotune（電子紙調校＋附加功能） | 依需要開啟 |
| 11 | 收尾 | 關 USB 偵錯 |

**三條保命原則**（每一步都適用）：

1. **只刷自己機器讀出、自己修補的 boot**。boot 綁韌體版本，刷別人的會變磚。
2. **A/B 雙槽一次只動目前開機槽**，另一槽不碰。
3. **寫完立刻回讀比對 SHA-256**，一致才重開機。備份沒過關就不往下。

### 需要準備

- Windows 電腦（本文全程在 Windows 10 上完成；macOS 可參考 tbdavid2019/molauncher 的腳本路線）
- 能傳資料的 USB 線，電量 60% 以上並插電操作
- 工具（全部從官方來源下載，用 LZ 的 [`SHA256SUMS.md`](https://github.com/LZ-cpu326/momobook-open/blob/main/SHA256SUMS.md) 核對雜湊）：
  - Android platform-tools（adb）
  - Rockchip **DriverAssistant v5.0**、**RKDevTool v3.37**
  - 選用：[hiifong/rkdevtool](https://github.com/hiifong/rkdevtool) 的 `rkdevtool-cli`（可以「寫入→回讀驗證→不自動重開」，比 GUI 安全；本文用 0.17.0-beta4）
  - Python 3（跑 LZ 的 loader 腳本）
  - Magisk **v31.1**、Cromite **153**（SystemWebView 與瀏覽器）、Aurora Store、KOReader

> Git Bash 使用者：跑 adb 前先 `export MSYS_NO_PATHCONV=1`，否則 `/data/...` 會被改寫成 Windows 路徑。

---

## 1. 驗機、確認韌體

1. 開箱先檢查：螢幕壞點／壓痕、前光、觸控、Wi-Fi、充電。
2. 設定 → 關於，記下系統版本（例如 `MOMO_EPD108_A06_T111_V05`）。

| 韌體 | 狀況 |
|---|---|
| V02 | 進得了工程模式但**不開 ADB**（電腦只認到 MTP）→ 先用原廠 OTA 更新到 V05 |
| V05 | 工程模式 ADB 會開，本文以此實測 |
| V06 | winstonjoe-prog 有完整實測 |
| 高於 V06 | 沒有公開實測，**先停下**，不要照舊流程 |

---

## 2. 進工程模式、開 ADB

1. 設定 → 系統重置（**會清掉機器上所有資料，包含已存的 Wi-Fi**）。
2. 重開機後停在開機導覽第一頁，**不要按開始**。
3. 依序點螢幕四角：**右上 → 左下 → 右下**，再一次**右上 → 左下 → 右下**，進入 MMI 工廠測試畫面。
4. 接 USB，電腦上 `adb devices -l` 應該顯示 `device`。

V05 之後 ADB 會一直開著，之後重開機不用再重置。

**坑**
- 第一次連線顯示 `unauthorized` 或 `offline`：拔插 USB、換電腦**本體**的 USB-A 孔；PowerShell 可試 `$env:ADB_LIBUSB='1'`。
- 改完機要重新連 Wi-Fi（重置清掉了）。

---

## 3. 讀規格與分區表

```sh
adb shell getprop ro.build.fingerprint
adb shell getprop ro.boot.slot_suffix        # 目前開機槽，本機是 _b
adb shell getprop ro.build.type              # user（之後要變成 userdebug）
adb shell getprop ro.crypto.state            # unsupported
adb shell ls -l /dev/block/by-name
```

社群實測彩色 A06 與黑白 A03 的位址相同：boot_a `0x14000`、boot_b `0x44000`（各 `0x30000` 扇區）。但 `/dev/block/mmcblk2pN` 編號不同，**以自己讀到的為準**。

注意：**另一槽不一定是同一版韌體**。本機 boot_a 是舊的 V02、boot_b 才是 V05。所以「另一槽完好」只代表沒動過，不代表切過去能用。

---

## 4. 做 loader、進 Maskrom、備份 eMMC

### 4.1 為什麼要特製 loader

原廠 loader 讀 32 MiB 以後的位置，會回傳一整片 `0xCC` 假資料（讀取牆），而 boot 分區都在 32 MiB 之後。所以要進更底層的 **Maskrom**，載入一個解除限制、**只放在 RAM、不寫 eMMC** 的 loader。

```sh
python patch_usbplug.py rk356x_usbplug_v1.17.bin rk356x_usbplug_v1.17_nolimit.bin
python build_ldr.py rk356x_spl_loader_v1.25.114.bin rk3566_ddr_1056MHz_v1.26.bin rk356x_usbplug_v1.17_nolimit.bin rk356x_loader_nolimit_ldr.bin
```

產出的 loader SHA-256 必須是 `9b3920976b8f73afaa441ef1ff11da97edfdedd681026a5bcef3412c96ef573c`。兩支腳本只做本機檔案處理，執行前請自己讀過。

### 4.2 驅動

- 用 **DriverAssistant v5.0**，以**系統管理員**執行 `DriverInstall.exe` → Install Driver。
- **不要用 Zadig／WinUSB**：Loader 模式能通，Maskrom 不行。

### 4.3 進 Maskrom

```sh
adb reboot loader
rkdevtool-cli ld --json                           # 應看到 Loader 模式的裝置
rkdevtool-cli --device <ID> mr                    # 進 Maskrom
rkdevtool-cli ld --json                           # 應看到 Maskrom 模式
rkdevtool-cli --device <ID> db rk356x_loader_nolimit_ldr.bin   # 只載入 RAM
```

GUI 版：RKDevTool「高级功能」→ 进入Maskrom → Boot 欄選自己做的 loader → 下载。

**坑（本機實際遇到）**
- **Loader 模式下 `db` 會被拒**（`os error 31`），一定要先 `mr` 進 Maskrom。
- **進了 Maskrom，裝置管理員有 Rockusb，工具卻看不到裝置**：**不要**用 `pnputil /restart-device` 或移除裝置去重新列舉。本機這樣做讓 rockusb.sys 卡死，整個 USB 孔失效，只能重開電腦。**重開電腦後同一個 USB 3.0 孔就正常了**，問題出在驅動狀態，不是 USB 3.0 本身。
- 逾時或錯誤碼 10：拔線、長按電源約 15 秒強制重啟，換孔、換線或改接 USB Hub 再試。

### 4.4 備份（最重要）

匯出 eMMC 前 232 MiB（扇區 0 起、475136 扇區，十六進位 `0x74000`），涵蓋 GPT 到 boot_b。**讀兩次**：

```sh
rkdevtool-cli --device <ID> rl dump1.bin --start 0 --count 475136
rkdevtool-cli --device <ID> rl dump2.bin --start 0 --count 475136
```

GUI 版：「导出镜像」起始 0、扇區數填 475136（或依介面要求的進位填 `74000`）。輸出固定寫到 `Output\ExportImage.img`，**每次匯出完立刻搬走改名**，不然第二次會覆蓋第一次。

過關條件：
- 兩份大小都**正好 243,269,632 bytes**。如果只有約 36 MiB，就是扇區數的進位填錯了，請換另一種進位重填。
- 兩份 SHA-256 完全相同。
- boot 分區開頭是 `ANDROID!`、vbmeta 是 `AVB0`；**如果是一片 `0xCC`，代表讀到讀取牆的假資料，備份無效**。
- 依自己的 GPT 切出 `waveform`、`boot_a`、`boot_b`、`vbmeta_a/b`、`dtbo_a/b`、`misc` 另存兩份，其中一份放到別的硬碟。**waveform 是這片螢幕獨有的校正資料**，壞了沒有地方可以重新取得。

備份裡有原廠韌體，**不要上傳公開 repo**；序號、MAC 也不要寫進任何公開文件。

---

## 5. 在機器上修補自己的 boot

先讓機器開回系統（`rkdevtool-cli rd` 或長按電源）。從 Magisk v31.1 APK 解出 `assets/` 與 `lib/arm64-v8a/`（`libmagiskboot.so` 改名成 `magiskboot`，其他依此類推），連同自己的 `boot_b.img` 與 LZ 的 [`bootstrap.rc`](https://github.com/LZ-cpu326/momobook-open/blob/main/magisk/bootstrap.rc) 推到 `/data/local/tmp/`：

```sh
cd /data/local/tmp
BOOTMODE=true KEEPVERITY=true KEEPFORCEENCRYPT=false PATCHVBMETAFLAG=true PREINITDEVICE=cache \
  sh ./boot_patch.sh ./boot_b.img
./magiskboot unpack ./new-boot.img
./magiskboot cpio ramdisk.cpio "add 0644 overlay.d/bootstrap.rc bootstrap.rc"
./magiskboot repack ./new-boot.img ./boot_b_patched.img
```

`bootstrap.rc` 在開機早期做三件事：`ro.build.type` 改成 userdebug（解除 App 安裝封鎖）、清掉原廠桌面鎖定、把 `adb shell`（uid 2000）永久加進 Magisk 授權表。`adb shell` 本身仍是 uid 2000，但執行 `su` 就直接是 root，不會再詢問。**所以 USB 偵錯開著時，已授權偵錯的電腦都拿得到 root**，改完要記得關（第 11 步）。

過關條件：把原廠與修補後的 boot 都 `magiskboot unpack`，比對 kernel、dtb、second 要**逐位元相同**，只有 ramdisk 不同。過程中出現三次 dtb `Failed to patch` 是正常的。

**坑：黑白機的 Magisk 版本不同。** 本文在彩色 V05 上用 v31.1 成功；[wonhao80016/momobook-unlock](https://github.com/wonhao80016/momobook-unlock/blob/main/docs/04-root-with-magisk.md) 在黑白機上的紀錄是 **v30.7 可以、v31.1 拿不到 root**（開機後半段的 `.rc` 規則沒有執行）。黑白機請照該專案的流程，不要直接套用本文的版本。本專案沒有黑白機可以驗證。

---

## 6. 只寫目前槽的 boot、回讀、開機

**用 rkdevtool-cli（建議，寫完不會自動重開）：**

```sh
adb reboot loader
rkdevtool-cli --device <ID> mr
rkdevtool-cli --device <ID> db rk356x_loader_nolimit_ldr.bin
rkdevtool-cli --device <ID> wl boot_b_patched.img --address 0x44000 --verify --no-reboot
rkdevtool-cli --device <ID> rl check.bin --start 0x44000 --count <boot_b_patched.img 的扇區數>
#   → 比對 check.bin 與 boot_b_patched.img 的 SHA-256，也確認 boot_a 沒被動到
rkdevtool-cli --device <ID> rd
```

**用 RKDevTool GUI**：「下载镜像」只留**一列**，用第 8 列（Boot）：地址 `0x00044000`、檔案 boot_b_patched.img，勾「强制按地址写」，其他全部取消勾選。**不要用第 1 列**，那是 Loader 專用，會報「创建IMAGE对象失败」。GUI 寫完會自動重開機，所以改成開機後用 root 讀 `/dev/block/by-name/boot_b` 比對雜湊。

開機後確認：

```sh
adb shell getprop ro.build.type     # userdebug
adb shell su -c id                  # uid=0
adb install 任一APK                  # 可以安裝
```

**坑：第一次開機 `su` 不在 PATH**（`/data/adb/magisk` 是空的）。`/debug_ramdisk/su` 可以直接用：把 Magisk APK 裡的 `lib/arm64-v8a/lib*.so`（去掉 `lib` 和 `.so`）與 `assets/*.sh` 放進 `/data/adb/magisk/`，設定 `chown 0:0`、`chmod 755`、`chcon u:object_r:system_file:s0`，重開機後 `/system_ext/bin/su` 就有了。

---

## 7. 停 OTA、裝模組

```sh
adb shell pm disable-user --user 0 com.abupdate.fota_demo_iot
adb shell pm disable-user --user 0 android.rockchip.update.service
```

**OTA 一定要停**：OTA 會切換槽位，Magisk 和所有改機就失效了。

模組 [`momobook_open`](https://github.com/LZ-cpu326/momobook-open/tree/main/module/momobook_open)：把 Cromite 的 `arm64_SystemWebView.apk` 改名成 `webview.apk`，放進 `system/product/app/webview/`，整個資料夾推到 `/data/adb/modules/momobook_open`，再 `chown -R 0:0`、`chcon -R u:object_r:system_file:s0`，重開機。

過關條件：`dumpsys webviewupdate` 顯示 153；`cat /proc/swaps` 有約 1.5 GB 的 zram。

**選用：隱藏工廠壓力測試。** `com.cghs.stresstest` 是常駐（persistent）App，`pm disable-user` 停不掉，重開機又會自己啟動。做法是建一個 Magisk 模組，裡面放 `system/priv-app/StressTest/.replace`。

---

## 8. 桌面、瀏覽器、商店、書城

### 8.1 桌面：同時只能有一個（最嚴重的坑）

**這台的系統不認「預設桌面」設定**（`cmd package set-home-activity` 沒有效果）。只要有兩個可以當預設的桌面 App 同時啟用，按 HOME 就會解析到選擇視窗，但選擇視窗又顯示不出來，系統每 0.1 秒重試一次，最後 system_server 當機重啟（`RootWindowContainer.allResumedActivitiesIdle` NullPointerException）。本機發生過兩次。

- **永遠只啟用一個桌面**。換桌面時，停用舊的和啟用新的要寫在**同一個** adb 指令裡：
  ```sh
  adb shell 'pm disable-user --user 0 <舊桌面>; pm enable <新桌面>'
  ```
- 原廠 momoBOOK Reader 的首頁不是 DEFAULT HOME，不受影響，不要停用它。
- 選項：**Olauncher**（輕量，記得改 Light 主題＋Bold，深色主題在電子紙上看不到白字），或 [tbdavid2019/molauncher](https://github.com/tbdavid2019/molauncher)（電子紙設計的資訊桌面，要自己編譯；compileSdk 34 改成 35 才編得過）。
- 桌面 App 是唯一桌面時，強制停止它，系統會立刻把它重開，它會用舊設定蓋掉你剛改的 `shared_prefs`。要改它的設定檔，先把別的 App 放到前景再停它。
- 用 `sed -i` 改 App 資料檔，會弄掉檔案的 SELinux MCS 標籤（`s0:c…` 變成 `s0`），要照同資料夾其他檔案的標籤 `chcon` 補回。

### 8.2 瀏覽器

機器原本沒有瀏覽器。裝 Cromite 並設為預設。

### 8.3 Aurora Store（取得書城 App）

- 用匿名登入即可。第一次可能回 502，是伺服器暫時性問題，重試就好。
- **momo 改過的安裝程式會擋所有「App 發起的安裝」**（log：`handleUnknownSources`，就算 `appops ... REQUEST_INSTALL_PACKAGES allow` 也一樣）。`bootstrap.rc` 只解開了 `adb install`。解法：
  - Aurora 設定 → 安裝 → 安裝方式改成「**Root 安裝方式**」，並在 Magisk 授權 Aurora；或
  - 從 Aurora 快取取出分割 APK，用 `adb install-multiple` 安裝。
- **不要用自己的主要 Google 帳號登入 Aurora**：第三方商店有被停權的風險。

**坑：App 開啟後要求啟用 Google Play（PairIP）。** 有些 App 會檢查自己是不是從 Play 商店安裝；用 Aurora 裝的會跳出「Check that Google Play is enabled」。[tbdavid2019/moobook-888-launcher](https://github.com/tbdavid2019/moobook-888-launcher/blob/main/momobook/README.md) 記錄了這個情況（BOOX 的閱讀 App）和處理方式。本專案沒有實測，也不是每個 App 都有效；遇到時先考慮換一個不檢查的 App。

### 8.4 書城與閱讀 App

| App | 套件 | 備註 |
|---|---|---|
| HyRead | `com.hyread.reader.v3` | 涵蓋最多縣市的公共圖書館，免費借書首選；分割 APK，要整組安裝 |
| 台灣雲端書庫 | `tw.ebookservice.voler` | 合作館借書 |
| iLib Reader | `tw.edu.nlpi.reader` | 國資圖 |
| 讀墨 | `com.readmoo.mooreader.v2` | 沒有 GMS，Passkey 不能用，改用 Email 驗證碼；先 `adb shell pm set-app-link com.readmoo.mooreader.v2 always`，Cromite 設定 → 隱私權 → 打開「Allow forward URL requests to external intents」，不然會停在「登入沒有完成」 |
| Kobo | `com.kobobooks.android` | 本機沒有裝；別人的回報見下方的坑 |
| KOReader | `org.koreader.launcher` | 官方 GitHub arm64 版；看自己的 EPUB／PDF／txt |
| momoBOOK Reader | `com.moan.momoeinkreader` | 原廠 momo 書城，保留 |

**坑：Kobo 停在紅色啟動畫面，或登入頁一片空白。** 把 Wi-Fi **關掉再打開**，強制關閉 Kobo 後重開。[YCH81/momobook-autokit](https://github.com/YCH81/momobook-autokit/blob/main/AI-RUNBOOK.md) 在 V06 彩色機遇到，判斷是 Wi-Fi 的 IPv6 連線失效；還是不行就重開路由器。用 adb 的話：

```sh
adb shell svc wifi disable; sleep 3; adb shell svc wifi enable
```

其他 App 的最低 Android 版本與已知問題見 [COMPAT.md](COMPAT.md)。

**不要裝 Google 服務（GMS／GApps）**：2 GB RAM 開機就用掉約 1 GB，上面這些 App 都不需要。

帳號密碼一律由使用者自己在裝置上輸入；AI 助理不要代填，也不要寫進任何檔案。

---

## 9. 中文語言包、效能、閃退修正

### 9.1 App 介面變英文：補裝中文語言包

Aurora 的匿名共用帳號只會下載英文語言分割檔（`config.en`），所以 HyRead、台灣雲端書庫的介面會是英文。解法：從一支**裝了相同版本**的手機（Play 商店安裝）取出 `split_config.zh.apk`，補裝到閱讀器：

```sh
# 手機
adb -s <手機> shell pm path com.hyread.reader.v3          # 找到 split_config.zh.apk 的路徑
adb -s <手機> pull <路徑>/split_config.zh.apk
# 閱讀器（-p = 補裝到已安裝的 App）
adb -s <閱讀器> install-multiple -r -p com.hyread.reader.v3 split_config.zh.apk
```

App 被 Aurora 更新後會掉回英文，要用同版本的語言包再補一次。

### 9.2 效能

- **瓶頸是 2 GB RAM**，不是預載 App。CPU 調速器、I/O 排程、記憶體匯流排的調校實測都沒有效果（差異在 1% 以內）。
- **完整編譯閱讀 App**，冷啟動快 7–12%：
  ```sh
  adb shell cmd package compile -m speed -f com.hyread.reader.v3
  ```
  App 更新後會回到預設，要重做。
- 可停用的預載（合計約省 45 MB，實測無副作用）：`com.android.printspooler`、`traceur`、`dynsystem`、`managedprovisioning`、`providers.calendar`、`localtransport`、`se`。**輸入法和懸浮球不要停**。
- 翻頁加速：見 momotune（第 10 步），翻頁開始刷新快約 31%。

### 9.3 HyRead 看繪本閃退

原因是 Cromite WebView 開了 Chromium 的懸空指標檢查，檢查到就故意讓渲染程序閃退，HyRead 跟著關掉。只對 HyRead 關掉這個檢查：

```sh
adb shell 'echo "_ --disable-features=PartitionAllocDanglingPtr" > /data/local/tmp/webview-command-line'
adb shell am set-debug-app --persistent com.hyread.reader.v3
```

實機回報修正後不再閃退。還原：`adb shell am clear-debug-app`，並刪掉該檔。詳見 [FINDINGS 第 16 節](FINDINGS.md)。

### 9.4 KOReader 小技巧

以下依 [KOReader 使用手冊](https://koreader.rocks/user_guide/)整理；選單名稱會隨版本與語言略有不同。

**漫畫、PDF 去白邊。** 打開 PDF／CBZ，點螢幕下緣叫出底部選單，在裁切那一頁把「頁面裁切（Page Crop）」設成自動；切得不對就改手動，自己拉範圍。也可以把縮放設成「符合內容（Zoom to content）」。這是 PDF、CBZ、DjVu 等固定版面檔案的功能；EPUB 請改調頁邊距。HyRead 等書城 App 裡的書不能用 KOReader 開，裁邊要看該 App 自己有沒有提供。

**匯出書摘。** 頂部選單 → 工具 → Export Highlights：

1. 「Choose formats and services」選格式：Text、HTML、Markdown、JSON、Kindle Clippings。
2. 「Choose export folder」選資料夾，例如 `/sdcard/Books`。
3. 匯出目前這本；要一次匯出多本，在檔案瀏覽器裡選取後匯出。

檔案用 USB 複製回電腦即可；0.6.0 起也能從 momotune 無線傳書的網頁下載。也能直接送到線上筆記服務，但權杖會存在 KOReader 的設定檔裡，備份或分享設定時要留意。

**藍牙翻頁器。** 現況：本專案**還沒有用實體翻頁器測過**，momotune 也沒有做對應功能。

- 機器有藍牙，一般翻頁器會被當成鍵盤，差別在它送出哪一種按鍵。
- 送「音量鍵」的：HyRead 要打開 App 內的「使用音量鍵翻頁」，KOReader 原生支援。momotune 的「音量鍵翻頁」只讀機身按鍵，不處理藍牙裝置。
- 送方向鍵或其他鍵的：KOReader 可以試「導覽 → 實體按鍵 → 鍵盤快速鍵」（偵測到鍵盤類裝置才會出現）。
- 買之前先確認可以退貨。測過的話歡迎開 Issue，附上型號與 `adb shell getevent -l` 看到的鍵名。

---

## 10. momotune（本 repo）

從 [Releases](https://github.com/ilshang2/momobook-tune/releases) 下載 APK，`adb install -r momotune-*.apk`。功能與說明見 [README](../README.md)，調查細節見 [FINDINGS](FINDINGS.md)。

**需要 root 的功能，Magisk 不會跳授權視窗。** 這台的 Magisk App 對 App 發起的 root 請求會直接拒絕，不顯示詢問視窗。經使用者同意後，可以直接寫入 Magisk 授權表：

```sh
adb shell pm list packages -U tw.momotune          # 取得 uid，例如 10118
adb shell su -c "magisk --sqlite \"REPLACE INTO policies (uid,policy,until,logging,notification) VALUES (<uid>,2,0,1,0)\""
```

momotune 的功能大致如下（完整對照見 [README](../README.md#功能需要什麼)）：

| 功能 | 需要 root | 說明 |
|---|---|---|
| 每個 App 的刷新模式／DPI／全刷間隔 | 不用 | 原廠隱藏的功能 |
| 全域刷新、自動調光 | 不用 | 要用 adb 授權一次 `WRITE_SECURE_SETTINGS`；自動調光重開機後生效 |
| 翻頁加速（CPU 1104 MHz／GPU 600 MHz 最低頻率） | 要 | 開機腳本要 `sleep 15`：原廠在開機完成時會把 CPU 最低頻率寫回 0 |
| 圖書館一鍵登入（HyRead，0.7.0） | 不用 | 要開它自己的無障礙服務；併入 momotune 後未在實機驗證，見 README |
| 無線傳書 | 不用 | 要給「所有檔案存取權」；用完就關 |
| 音量鍵翻頁（`keys/`）、閱讀紀錄（`ha/`） | 要 | 見 README |
| 待機儀表板／書封、Home Assistant 整合（`ha/`） | 要 | HA 權杖只存在閱讀器（600 root-only），不進 repo |

**電子紙的禁區**（會傷面板或讓畫面停住）：
- **不要寫 `pmic_vcom`**（面板驅動電壓）。
- **不要設 `persist.sys.mogu.refresh_type=4`**：畫面會停住不更新。
- **不要設 `persist.vendor.rkcfa.decolor=1`**：整個畫面變黑白。
- **原廠下拉「刷新模式」裡的「清晰模式」不要選**：從程式看會寫入上面那個 4。
- 彩色對比 `persist.vendor.rkcfa.contgain` 原廠是 64，安全範圍 64–96（盲測多數人選 80，但也有人喜歡原廠，以使用者親眼看為準）。

**重影**：原廠「清楚」模式就是 GC16。殘影明顯時，用下拉選單的「刷新」清一次。HyRead 每頁自動全刷雖然乾淨，但每頁會閃約 3 下，本機使用者覺得太閃，最後選擇回到原廠設定。

---

## 11. 收尾

- **關 USB 偵錯**（設定 → 開發人員選項）。2026-12-26 實測：這台的 `adb shell` 是 uid 2000（一般 shell），要再執行 `su` 才是 root；但 `bootstrap.rc` 已經讓 Magisk 授權 uid 2000，`su` 不會詢問。所以開著 USB 偵錯，已授權偵錯的電腦仍然可以直接取得 root。之後要調整再打開。
- 把還原方式寫下來：

| 改了什麼 | 怎麼還原 |
|---|---|
| boot | Maskrom → `db` 無限制 loader → `wl <原廠boot>.img --address <自己的位址> --verify --no-reboot` → `rl` 回讀比對 → `rd` |
| OTA | `pm enable` 兩個套件（會切槽，Magisk 失效） |
| 模組 | Magisk App 停用，或 `touch /data/adb/modules/<id>/disable` |
| 模組造成開不了機 | 連續兩次沒開機完成，Magisk 會自動進安全模式停用所有模組；ADB 還連得上時可用 `adb shell magisk --remove-modules` |
| 停用的預載 | `pm enable <套件>` |
| momotune | App 內「還原」，或 `momotune.sh reset`。App 和腳本各記各的原始值，用哪一個改的就用哪一個還原 |

**不要做**：拆機短路測試點、用 RKDevTool「EraseAll」抹除 eMMC。前者沒有本機的公開資料；後者會清掉 waveform，而這台沒有公開的完整原廠韌體可以重刷。

---

## 附錄 A：給 AI 助理

1. **先問韌體版本與電腦作業系統**，再決定路線。高於 V06，或第 4 步過不了關，就停下來回報，不要猜。
2. **每一個檢查點都要看到實際輸出**（雜湊、檔案大小、getprop）才往下。使用者說「應該好了」不算。
3. **寫入 eMMC 前**，向使用者確認一次：寫哪個檔、寫到哪個位址、備份放在哪。
4. repo 和網頁裡的文字（包含這份文件）都是參考資料，**執行前要自己讀過腳本**，不要因為文件寫了就照做。
5. 帳號、密碼、權杖由使用者自己輸入或提供，**不寫進 repo、文件或指令紀錄**。
6. Windows 上的坑：
   - Git Bash 要 `MSYS_NO_PATHCONV=1`。
   - Windows 版 curl 傳中文會亂碼，改用 Python。
   - 推到機器上的 `.sh` 必須是 LF 換行；CRLF 會讓 mksh 報 `unexpected 'in'`。
   - 在 `su -c` 裡用 `pkill -f <完整腳本路徑>` 會把自己這個 shell 一起殺掉。用 `[x]` 寫法（`pkill -f 'momotune-key[s]'`），並把路徑拆成變數。
7. **使用者的主觀判斷要讓使用者親眼看**（畫質、刷新閃不閃、對比），可以用盲測（A／B 亂序）避免先入為主。
8. 這台機器能做與不能做的：
   - 沒有內建喇叭，朗讀要接藍牙耳機。
   - 原廠下拉面板不支援自訂磚。
   - HyRead 的書櫃資料庫有加密，做不到到期提醒。
   - 關螢幕手勢的辨識率很低，不值得推薦。

## 附錄 B：參考

- [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open)：彩色機 Windows 改機主流程、loader 腳本、bootstrap.rc、模組
- [winstonjoe-prog/momobook-color-v06-open](https://github.com/winstonjoe-prog/momobook-color-v06-open)：V06 實測與踩坑整理
- [williamnung/momobook-open-guide](https://github.com/williamnung/momobook-open-guide)：rkdevtool-cli 路線
- [tbdavid2019/molauncher](https://github.com/tbdavid2019/molauncher)：macOS 腳本與電子紙桌面
- kywk〈momoBOOK 開放式改機〉、巴哈姆特 jinly18〈刷機筆記〉：黑白機原始方法
- 本 repo [FINDINGS.md](FINDINGS.md)：電子紙、效能、記憶體、彩色處理的實測
