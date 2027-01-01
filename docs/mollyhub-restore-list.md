# MollyHub 復原清單

- 底：GitHub `claude/session-ja3ynl` @ `a7b41e4`，0.21.2 (66)
- 目標：手上個 APK，0.25.9 (99)，build commit `193743f`
- 方法：jadx 1.5.1 反編譯（R8 混淆，41 個 error）
- 注意：復原前唔好 uninstall 手機個 0.25.9

## 清單（按 APK 字串、tool 名、SQL 初步對出，未逐個睇 code）

| 次序 | 功能 | 線索 | 狀態 |
|---|---|---|---|
| 1 | 資料庫升級（舊版係 v14） | `screen_texts` 表；ledger、screenshots、wishes、food_meal 新欄位 | 未做 |
| 2 | 抓畫面文字 | `screen_texts_list`、`screen_text_get` | 未做 |
| 3 | 流水賬／物慾清單更新 | 規則 action／channel、分類、Notion 同步 | 未做 |
| 4 | 記一餐 | `food_log_save`、用餐時間 | 未做 |
| 5 | 生理週期 | `period_save/list/status/count/delete` | 未做 |
| 6 | 地點打卡 | `checkin_add/get/list/update/delete`、打卡點地圖 | 未做 |
| 7 | 通知提醒／定時清除 | `notif_alerts`、清除規則 | 未做 |
| 8 | Claude／Grok 對話管理 | `claude_chats_list/rename`、`grok_chats_list/rename` | 未做 |
| 9 | 連結工具 | B站、淘寶、tweet 回覆 | 未做 |
| 10 | UI 改動 | navbar 拖放、揀 icon 等 | 未做 |

清單未必齊，逐批對 code 時再補。
