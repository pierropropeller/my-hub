# MollyHub 🩷

Molly 給自己手機做的一本自動日記，加一個管家大腦。

它會默默記下手機上發生過的事，讓 Molly 之後回頭看的時候，不用靠記憶硬想，
也不用在每個 app 裡面翻來翻去找。

以前它住在 Termux 裡面，難用到要死，根本不是人用的東西。
現在它是一個真正的 app 了：黑底粉色，打開就能看。終於是人用的東西了。

## 它會幫我記什麼

- **通知**：手機收到過的通知都留一份，按日子和分類整理好。
  哪天誰找過我、哪個 app 又在吵，一翻就知道。
- **截圖和畫面文字**：截圖自動收好，圖裡的字也會認出來，
  之後搜一個詞就能找到當時那張圖。
- **時間線**：今天用了什麼 app、用多久、什麼時候鎖屏解鎖，
  一天是怎麼過的，看一眼就明白。
- **生活小賬**：流水賬、物慾清單（想要的和已經拔草的）、記一餐、
  生理期、打卡點和地點提醒——都是些不想另外開一個 app 記的小事，
  現在全住在同一個地方。

## 它和 AI 的關係

MollyHub 裡面開了一個小窗口（技術上叫 MCP），
讓 Molly 的 AI 們可以來查這些記錄。

所以 AI 不用每次都問「你今天做了什麼」「那個通知說了什麼」，
它自己來翻日記就好。抓推文、抓網頁、B站和淘寶連結這類雜事，
也可以丟給它在手機上處理。

記錄主要留在手機本機，也可以同步一份到 Notion 當備份。

## 怎麼裝

1. 到右邊的 **Releases** 下載最新版的 `mollyhub-版本-release.apk`，
   裝到手機上。新版本直接覆蓋安裝就好，資料會保留。
2. 打開 app，跟著設定把通知存取打開，它才開始記。
3. 如果 Android 擋住不讓開：系統設定 → 應用程式 → MollyHub →
   右上角選單 → **允許受限制的設定**，再回來開一次。

> 小提醒：0.26 是從舊 APK 把代碼救回來之後的第一版。
> 在確認它完全沒問題之前，先不要把手機上原本那版刪掉。

## 這個 repo 是什麼情況

這裡放的是 MollyHub 的全部代碼，公開是因為沒錢買 private 了，
那就乾脆開源吧。代碼公開不代表記錄公開——
通知、截圖和賬本都只在 Molly 自己的手機和 Notion 裡，不在這裡。

---

<details>
<summary>給寫代碼的 bot 看的（人可以跳過）</summary>

- Kotlin + Jetpack Compose（Material 3）、Room、DataStore，minSdk 31（Android 12）。
- MCP 伺服器內建在 app 裡，前景服務常駐 `127.0.0.1:8787`，
  經 Cloudflare 通道對外，支援 claude.ai 自訂連接器的 OAuth，
  也接受存取金鑰當 Bearer。
- 舊版 Termux + Node 的 `hub_ping` 已移除，規格留在
  [docs/legacy-termux-spike-spec.md](docs/legacy-termux-spike-spec.md)。
- 里程碑見 [docs/roadmap.md](docs/roadmap.md)；
  0.25.9 代碼復原的過程見 [docs/restore-progress.md](docs/restore-progress.md)。

```bash
./gradlew :app:testDebugUnitTest   # 單元測試
./gradlew :app:assembleDebug       # 除錯版 APK
./gradlew :app:assembleRelease     # 正式版 APK
```

- `app/debug.keystore` 是刻意放進 repo 的除錯簽章，讓 CI 產出的 APK
  都能直接覆蓋安裝。它不是秘密，也不要拿去簽要上架的版本。
- 資料庫 schema 匯出在 `app/schemas/`，改 schema 要寫 migration，
  不能清掉使用者的記錄。

</details>
