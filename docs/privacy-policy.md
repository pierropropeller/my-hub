# MollyHub 私隱政策 / Privacy Policy

最後更新：2026-12-08

MollyHub 是一個個人記錄 App：把你自己手機上的通知、App 使用時間、位置軌跡、步數、截圖和你記下的帳目整理成一條長時間線，讓你自己（或你授權的 AI 助手）查詢。

## 收集甚麼

| 資料 | 來源 | 用途 |
|---|---|---|
| 通知內容（App、標題、文字、時間） | 通知存取權 | 通知記錄、通知託管、記帳、未回覆提醒 |
| App 使用與螢幕開關時間 | 使用情況存取權 | 時間線、使用統計 |
| 螢幕截圖與畫面文字 | 無障礙服務（依你設定的規則） | 截圖記錄、文字搜尋、輔助記帳 |
| 位置軌跡（含背景） | 位置權限（你開啟「位置軌跡」才會用） | 每日軌跡與停留地點 |
| 步數 | 體能活動權限、Health Connect | 每日步數 |
| 帳目、飲食記錄、設定 | 你自己輸入或從通知整理 | 流水賬、飲食記錄 |
| 已安裝 App 清單 | 套件查詢 | 分類 App、選擇截圖規則 |

## 存在哪裡

全部資料預設**只存在你的手機上**，MollyHub 沒有自己的伺服器，開發者也收不到任何資料。

只有在你**自己開啟**以下功能時，資料才會離開手機：

- **Notion 同步**：寫到你自己的 Notion（用你提供的 Notion token）。
- **MCP 連線**：透過你自己設定的 Cloudflare Tunnel，讓你授權的 AI 助手（例如 Claude）用你的密碼讀取。
- **匯出備份**：存成 .mhub 檔到你選的位置。
- **X / 淘寶 登入**：只用來讀取你分享給 MollyHub 的連結內容，登入資料存在手機的 WebView 裡。
- **行情**：向 Yahoo Finance 讀取你設定的股票報價（只送出股票代號）。
- **地圖**：向 OpenStreetMap 圖磚伺服器下載地圖（會送出地圖範圍，不會送出你的軌跡）。

MollyHub 不賣資料、不放廣告、不用作追蹤，也不分享給任何第三方。

## 無障礙服務

MollyHub 的無障礙服務只用來：判斷前景 App、讀取畫面文字、依你的規則截圖，以及輔助截圖時捲動畫面和顯示浮窗。開啟前 App 會先說明並徵求你的同意，隨時可以在系統設定關掉。

## 刪除

在 App 內可設定定時清除；解除安裝 App 會刪除手機上全部資料。同步到你自己 Notion 的資料由你在 Notion 管理。

## 聯絡

有問題請在 Google Play 商店頁面的開發者聯絡方式聯絡。

---

**English summary.** MollyHub is a personal logging app. Notifications, app usage, screenshots and on-screen text (via an accessibility service, only by rules you set), location tracks, steps and your own ledger entries are stored only on your device. Data leaves the device only through features you turn on yourself: Notion sync to your own workspace, an MCP connection through your own Cloudflare tunnel, backup export, and the logins you add. The developer runs no server and receives no data. Nothing is sold, used for ads, or shared with third parties. Uninstalling deletes all on-device data.
