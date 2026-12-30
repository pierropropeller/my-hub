# 0.25.9 復原進度
- 底：a7b41e4 (0.21.2)。來源：手上 0.25.9 APK（jadx 1.5.1）
- 第 1 批（資料庫 v14 -> v19）：已寫，未 compile
  - Migrations.kt、ScreenTextEntity.kt、wishes/food_meal/ledger 新欄位
  - 用 SQLite 對過結構同 APK 一致（ALTER 嘅 DEFAULT NULL 寫法除外）
  - build 完要 check：app/schemas/*/19.json 嘅 identityHash = fdc7fe12976415e7341c79e7213559f1
- 第 2 批（抓畫面文字）：DAO + 兩個 MCP tool 已寫，未 compile。抓取：TextGrab.kt、TextGrabTile.kt、service.grabText 已寫（單屏/整頁）。未做：截圖 › 文字 頁面、流水賬自動記賬、轉入收件匣、長截圖／連續改抓文字、「抓文字的 App」設定
- versionCode 仲係 66，故意唔加：全部補完先好升（要 > 99），免得半成品冚咗手機個版
- app/debug.keystore 同 APK 簽名一致
- 第 3 批（部分）：wish tools 加分類／拔草；收件匣 tool 識讀 text。未做：物慾清單 UI（分類、拔草；拔草咗嘅而家喺 app 入面仍然當「想要」）、Notion 同步、抓文字自動記賬／入收件匣
