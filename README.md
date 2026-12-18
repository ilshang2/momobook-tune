# momotune — momoBOOK 電子紙調校

momoBOOK 7 吋**彩色**閱讀器（ME0701-C-N）的電子紙調校工具與系統調查。**不需要 root。**

- 全域或單一 App：**清楚模式**（GC16）／**快速模式**（DU）
- 單一 App 的 **DPI**（字和介面大小，讓一頁塞得下更多內容）
- 單一 App **每 N 次翻頁自動全刷**（清殘影）
- **彩色參數**：飽和度、亮度、色彩深度（彩色機獨有，即時生效）
- 一鍵**全螢幕刷新**、一鍵**還原**

這些功能 momo 系統本來就有，只是沒有做進設定畫面。完整調查與實測數據見 [docs/FINDINGS.md](docs/FINDINGS.md)。

> English: a no-root tuning script for the momoBOOK colour e-reader (Moaan-made, RK3566, Kaleido panel). Per-app refresh (GC16/DU), per-app DPI, per-app full-refresh interval, colour saturation/luminance/depth. Findings on how the colour HWC differs from the InkPalm are in docs/FINDINGS.md.

## 需要什麼

- 電腦上有 [adb](https://developer.android.com/tools/releases/platform-tools)
- 閱讀器已開 ADB：原廠機在系統重置後的歡迎畫面依序點四個角進工程模式；已照 [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open) 改機的直接可用

在已 root 的 V05 彩色機上測試（全部以非 root 的 shell 身分執行）。**原廠未 root 的機器尚未驗證**，歡迎回報。

## 使用

```sh
adb push momotune.sh /data/local/tmp/
adb shell sh /data/local/tmp/momotune.sh help
```

| 指令 | 作用 |
|---|---|
| `status` | 目前狀態 |
| `mode quick\|clear\|default` | 全域刷新（切換 App 後生效） |
| `app <套件名> mode quick\|clear\|default` | 單一 App 的刷新模式 |
| `app <套件名> dpi <160-480>\|default` | 單一 App 的 DPI（原廠 300；數字小＝字小） |
| `app <套件名> ghost <1-1000>\|default` | 單一 App 每 N 次局部刷新自動全刷一次 |
| `color saturation\|luminance\|depth <0-100>` | 彩色參數（原廠 80／60／70） |
| `color default` | 彩色參數還原 |
| `full` | 全螢幕刷新一次 |
| `reset` | 還原 momotune 改過的所有設定 |

套件名稱可以用 `adb shell pm list packages` 查。App 至少要打開過一次，系統才會替它建立設定。

### 建議設定（閱讀用）

```sh
T="adb shell sh /data/local/tmp/momotune.sh"
$T app com.hyread.reader.v3 ghost 10        # HyRead：每 10 頁全刷一次清殘影
$T app com.android.chrome mode quick         # 瀏覽器捲動用快速模式（套件名依你的瀏覽器）
$T app tw.ebookservice.voler dpi 260         # 台灣雲端書庫：介面字小一點，一頁顯示更多
```

## 安全設計

- 只寫白名單裡的屬性與數值範圍。會讓畫面停住的 `refresh_type=4`、面板電壓 `pmic_vcom` 一律不碰
- 第一次修改前，把原始設定備份到 `/data/local/tmp/momotune-backup.txt`
- 每個 App 第一次被修改前的原始值，記在 `/data/local/tmp/momotune-apps.txt`；`reset` 還原成這些值，不會清掉墨案出廠就設好的 App
- 回歸測試：修改出廠有預設值的 App 後執行 `reset`，整張設定表（37 列）與彩色屬性逐列比對，都跟修改前相同

## 致謝

- [rn-os/inkpalm-plus](https://github.com/rn-os/inkpalm-plus)：墨案 InkPalm 的 `eink` 服務、設定表與屬性整理，本專案的起點
- [LZ-cpu326/momobook-open](https://github.com/LZ-cpu326/momobook-open)：momoBOOK 彩色機改機流程
- [tbdavid2019/molauncher](https://github.com/tbdavid2019/molauncher)：momoBOOK 電子紙桌面與待機畫面

與 momo、台灣大哥大、墨案無關。使用風險自負。

## 授權

Apache-2.0
