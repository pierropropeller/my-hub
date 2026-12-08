# Google Play 上架筆記

目標：先上 **內部測試（Internal testing）** 軌道，讓手機上的 MollyHub 變成「從 Google Play 安裝」，看 Mox / PayMe 會不會放行。內部測試不用等 12 人 × 14 天封閉測試，也幾乎不用審核等待。

## 簽名

- Play App Signing：讓 Google 產生並保管 **App 簽署金鑰**（預設選項）。
- 我們只保管 **上傳金鑰**（upload key），放在 GitHub secrets：
  `PLAY_UPLOAD_KEYSTORE_BASE64`、`PLAY_UPLOAD_STORE_PASSWORD`、`PLAY_UPLOAD_KEY_ALIAS`、`PLAY_UPLOAD_KEY_PASSWORD`。
  遺失可在 Play Console › 設定 › 應用程式簽署 重設。
- `play` build type = release 設定 + 上傳金鑰，`./gradlew :app:bundlePlay` 產生 AAB。CI 有 secrets 時會把 `mollyhub-<ver>-play.aab` 附在 Release 上。
- GitHub Release 的 APK 照舊用 repo 內的固定 debug key。**簽名不同**：Play 版和 GitHub APK 不能互相覆蓋安裝。換到 Play 版時要先「匯出資料」→ 解除安裝 → 從 Play 安裝 → 「從備份檔匯入」。之後更新都走 Play。
- 可選：secret `PLAY_SERVICE_ACCOUNT_JSON`（Play Console 授權的服務帳戶）存在時，預設分支每次 push 會把 AAB 自動上傳到 internal 軌道。同版本重複上傳會被 Play 拒絕，CI 不當失敗。

## Play Console 聲明（照抄用）

**無障礙 API（Accessibility）** — `isAccessibilityTool` 不設（不是輔助工具）。
> MollyHub is a personal logging app. Its accessibility service is used only after an in-app disclosure and explicit consent, to (1) read the foreground app name and on-screen text to decide when to capture and to make captures searchable, (2) take screenshots on schedules the user configures, and (3) scroll the screen and show a small overlay during a user-started assisted capture. All data stays on the device unless the user enables their own Notion sync or MCP connection. The service never changes settings, never acts on other apps without a user-started action, and is not used for ads.

需要一段影片：App 內揭露對話框 → 同意 → 系統無障礙頁開啟 → 一次截圖。

**背景位置** — 「位置軌跡」開啟後記錄每日軌跡與停留地點，畫面在 App 內地圖。需要影片：設定 › 位置 › 權限步驟頁 → 一律允許 → 時間線地圖。

**QUERY_ALL_PACKAGES** — 用途選「裝置搜尋 / 管理類」說明：為了替使用者的所有 App 分類、顯示 App 使用時間和選擇截圖規則，必須看到全部已安裝 App。

**前景服務** — `specialUse`（本機 MCP 伺服器 + Cloudflare Tunnel，讓使用者的 AI 助手存取手機上的記錄）、`location`（軌跡）、`health`（步數）。

**Health Connect** — 只讀 `READ_STEPS`，用來顯示每日步數。

**通知存取** — 不需特別聲明，但資料安全表單要填。

**REQUEST_IGNORE_BATTERY_OPTIMIZATIONS** — 常駐記錄 + 本機伺服器需要不被系統殺掉。這項正式上架審核有機會被要求拿掉，內部測試不影響。

## 資料安全表單（Data safety）

- 收集：位置（精確）、App 活動（App 互動、已安裝 App）、訊息（通知內容視為「其他訊息」）、相片（截圖）、健康與健身（步數）、財務資訊（使用者自行記錄的帳目）。
- 全部「在裝置上處理」，**不傳給開發者**；Notion / MCP 是使用者自己啟用、送到使用者自己的帳戶，Play 定義下屬於「使用者主動要求的傳輸」，不算分享。
- 傳輸加密：是（HTTPS）。可要求刪除：解除安裝即刪除。

## 私隱政策網址

`docs/privacy-policy.md`。repo 是私人的，需要公開網址：複製到 Notion 頁面後「發佈到網路」即可。

## 正式上架前還要

- 個人開發者帳號（2023-11 後建立）上正式版前要 **12 人封閉測試 14 天**。
- 商店頁：icon 512×512、主圖 1024×500、至少 2 張手機截圖、簡短/完整說明、內容分級問卷、目標年齡。
