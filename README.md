# MollyHub

一個原生 Android app，把手機上發生的事情記成一份長期的本機記錄：通知、截圖、App 使用時間線。
內建 MCP 伺服器開放給 claude.ai 查詢，並可同步一份到 Notion。

> 舊版 Termux + Node 的 `hub_ping` spike 已移除，程式碼留在 git 歷史中；當時的規格見
> [docs/legacy-termux-spike-spec.md](docs/legacy-termux-spike-spec.md)。

設計稿：MollyHub UI mockup（黑底粉色，五個分頁：Hub／通知／截圖／時間線／設定）。
里程碑見 [docs/roadmap.md](docs/roadmap.md)。

## 安裝

1. 到 GitHub 的 **Releases**（最新一版）下載 `mollyhub-版本-release.apk`（每次合併到預設分支會自動重建）。
   PR 的建置可以在 Actions 頁面的 artifact 下載。
2. 在手機上安裝。之後的新版本直接覆蓋安裝即可，資料會保留。
3. 打開 app → 設定 → 通知存取 → 允許「MollyHub 通知記錄」。

側載的 App 在 Android 13 以上開啟通知存取或無障礙服務時，可能會被擋下。
這時到 系統設定 → 應用程式 → MollyHub → 右上角選單 → **允許受限制的設定**，再回來開啟。

## 目前做好的（M1）

- **通知記錄**：`NotificationListenerService` 記錄所有 App 的通知。聊天 App（MessagingStyle）只存新增的訊息，
  不會因為重複推送而重複記錄；群組摘要、音樂播放這類常駐通知預設略過。
  安裝之前的通知無法補回；Android 15 以上系統會遮蔽一次性驗證碼。
- **分類**：手動指定的 App → 通知本身的系統分類 → App 的商店分類 → 未分類。
  可以重新命名、新增、刪除分類，把 App 移到別的分類（過去的通知一起移動），
  也可以選擇不記錄未分類的通知。
- **通知頁**：週曆切換日期、分類篩選、點開看完整訊息。長按進入多選，可一次選同一 App 或同一分類，刪除後可復原。

## 第二階段（M2）

- **App 時間線**：開啟使用情況存取後，記錄每個 App 的前景時段與時長、解鎖／鎖屏、開關機。
  桌面與系統 UI 不算在內。系統會保留約數天的使用事件，所以 MollyHub 沒在跑的時段會在下次同步時補回；
  第一次開啟會補最近 7 天。
- **空檔記錄**：MollyHub 被系統關閉、當機或通知監聽中斷時，會記下從停止到恢復的時段與原因，
  顯示在時間線上。這段時間的通知無法補回。
- **月曆**：右上角切換，顏色深淺是當天螢幕使用時間，橘點是當天有空檔。

## 第三到第五階段（0.3.0）

- **MCP 伺服器（Hub 頁）**：app 內建，取代舊的 Termux 版。前景服務常駐在 `127.0.0.1:8787`，開機與更新後自動啟動。
  Cloudflare 通道照舊指到這個埠。支援 claude.ai 自訂連接器的 OAuth（Client ID／Secret＋連線密碼），
  也接受直接用存取金鑰當 Bearer。工具全部唯讀：`hub_status`、`notifications_search`、`notification_categories`、
  `timeline_day`、`usage_stats_system`、`usage_events_raw`、`screenshots_list`、`screenshot_get`（含圖片與 OCR）。
  其他自架 MCP 可以記在 Hub 頁並測試連線（不轉接工具）。
- **截圖**：開啟「MollyHub 自動截圖」無障礙服務後，依規則截圖：開啟指定 App 時、指定 App 在前景時每 N 分鐘、每天固定時間。
  標記為安全畫面的 App 無法截圖。長按多選刪除，可選「只刪手機」或「兩邊都刪」（連 Notion 的圖片一起）。
- **OCR**：ML Kit 中文＋英文，在手機上辨識，不上傳。
- **Notion 同步**：設定頁填 Internal Integration Token 與兩個資料庫連結。通知一則一列（缺的欄位自動補上），
  截圖每天一頁、一張一個圖片區塊。約每 15 分鐘，以及有新資料後一分鐘同步；分類可以設定不同步。

## 推特與分享（0.7.0）

- MCP 工具 `x_tweet_fetch`：Claude 丟推文連結（x.com／twitter.com／fxtwitter／t.co 或含連結的分享文字），
  手機即時抓作者（名稱、頭像、banner）、內文、時間、互動數、圖片／影片、引用推文、投票，並存進 MollyHub。
  走跟 Drawer 一樣的免登入公開 API（api.fxtwitter.com，掛了改用 api.vxtwitter.com）；上鎖帳號、需登入的內容抓不到。
  抓不到時（例如推文已刪），有存過的話回傳存檔並標 `stale`。
- 影片（0.7.1）：抓最高畫質 mp4 原片。分享進來的推文、或 `x_tweet_fetch` 加 `save_media=true`，會把原片和封面存到手機；
  `x_video_frames` 從原片平均截幾張畫面給 Claude 看（沒有聲音）。分享選單也收影片檔。
- 留言（0.9.0）：設定 → X 帳號 登入一次（建議小號），`x_replies_fetch` 在手機上跑 X 自己的網頁、一路捲到底、
  打開「顯示更多回覆／可能是垃圾訊息」，把登入用戶看得到的全部留言存起來；`x_replies_list` 依讚數／時間／X 排序讀。
  開「顯示在其他應用程式上層」權限就能在背景跑（看不到畫面）；沒開的話會發通知請你點一下。
- `x_profile_fetch`（帳號資料＋頭像／banner）、`x_tweets_search`（搜尋存過的推文）。
- Android 分享選單「存入 MollyHub」：分享推文連結、任何文字或圖片進來，直接存檔（不開畫面）；
  推文連結會自動抓內容並把圖片存到手機。Claude 用 `shares_list`、`share_image_get` 讀。

### 網頁資料（0.10.0）

- `web_capture_fetch`：Claude 丟任何網址（例如點餐 QR code 的原始連結：pinme、fnbees…），手機用隱形瀏覽器開，
  讓網頁自己的 JS 跑、自動往下捲，把它載入的所有 JSON／文字回應（fetch、XHR、WebSocket）＋最後的頁面文字＋內嵌 JSON 全部記下。
  不寫任何網站專用解析，原始資料直接給 Claude 消化（預設會去掉空值、圖片網址、base64、分析／追蹤請求）。
- `web_capture_read` 分頁讀某一個回應（`trim=false` 看原始 JSON），`web_captures_list` 看最近抓過的頁面（保留最新 40 個）。
- 分享選單分享非 X 的網址進來，也會在背景抓一次，抓好會跳提示。
- 要點一下才進入的封面頁、要登入的頁面抓不到資料。跟抓留言一樣用「顯示在其他應用程式上層」權限在背景跑。

## 開發

```bash
./gradlew :app:testDebugUnitTest   # 單元測試
./gradlew :app:assembleDebug       # 除錯版 APK
./gradlew :app:assembleRelease     # 正式版 APK（已壓縮，約 3 MB）
```

- Kotlin + Jetpack Compose（Material 3）、Room、DataStore，minSdk 31（Android 12）。
- `app/debug.keystore` 是刻意放進 repo 的除錯簽章，讓每次 CI 產出的 APK 都能直接覆蓋安裝。
  它不是秘密，也不要拿去簽要上架的版本。
- 資料庫 schema 匯出在 `app/schemas/`，之後改 schema 要寫 migration，不能清掉使用者的記錄。
