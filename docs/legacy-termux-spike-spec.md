# Molly Hub MCP — 需求規格書 v0.2

**Owner**: Molly（老大）
**Drafted by**: 詩詩
**Date**: 2026-07-21
**Status**: Draft — 架構已按 Molly review 修訂（v0.1 → v0.2：取消獨立 Hub 裝置）

---

## 修訂記錄

| Ver | 日期 | 改動 |
|---|---|---|
| 0.1 | 2026-07-21 | 初稿。三層架構（Pixel → 樹莓派 Hub → MCP） |
| 0.2 | 2026-07-21 | **手機本身就係 Hub**，取消樹莓派。§6.2 黑名單收窄。新增 §7.1 Android 背景存活。§9 開放問題已由 Molly 回答 |
| 0.3 | 2026-12-30 | Repo 改為公開：因為 Molly 冇錢了，只能開源。原本「Repo 一律 private」不再適用 |

---

## 1. 背景

Molly 目前透過手動貼上 status line（時間、天氣、位置、電量、last app、Linear task）向 Claude 提供即時 context。呢個做法可行但有三個限制：

1. **手動** — 每條訊息都要靠 Tasker 產生再貼上
2. **純文字** — 傳唔到畫面
3. **單向** — Claude 唔可以主動問「而家點呀」

本 spec 定義一個**個人 context hub**，以 MCP server 形式接入 claude.ai，令 Claude 可以按需要讀取 Molly 主動授權嘅裝置狀態同畫面。

**明確唔係乜嘢**：唔係 claude.ai 嘅替代品，唔涉及 session cookie、唔涉及非公開 endpoint。全部經官方 MCP connector 機制，合規。

### 1.1 關鍵設計前提（v0.2 新增）

> Claude 唔會自己主動睇。佢只會喺一個對話回合入面 call tool。
> 即係話 —— **唯一會用到呢個 hub 嘅時刻，就係 Molly 攞住部電話同 Claude 講緊嘢嗰陣。**

所以：**部電話本身就係 hub。** 引入第二部裝置只係增加故障點、增加同步問題、增加要維護嘅嘢，換唔到任何額外能力。v0.1 嘅三層架構係過度設計。

---

## 2. 目標

| # | 目標 | 成功條件 |
|---|---|---|
| G1 | 消除手動貼 status line | Claude 可自行取得當前 context，Molly 唔使再貼 |
| G2 | 讓 Claude「睇到」畫面 | Claude 可取得 Molly 主動分享嘅截圖 |
| G3 | 支援連續場景（打機、行街） | 一段時間內定時擷取，Claude 可回顧序列 |
| G4 | 控制權完全喺 Molly 手 | 預設關閉；開咗都可以隨時即時斷；有 GUI 睇曬所有已緩存內容 |
| G5 | 單一裝置 | 除咗部 Pixel，唔需要任何其他硬件 |

**非目標**：取代 claude.ai 前端、自建對話 UI、雙向同步官方對話記錄。

---

## 3. 架構

```
┌────────────────────────── Pixel 10 ──────────────────────────┐
│                                                              │
│   Collector          Local Store         MCP Server          │
│   ─────────          ───────────         ──────────          │
│   截圖 / metadata ──▶ SQLite + files ◀──  read-only tools     │
│        ▲                    ▲                   │            │
│        │                    │                   │            │
│   Tasker / QS tile     GUI（相冊＋清除）          │            │
│                                                  ▼           │
│                                          Cloudflare Tunnel   │
└──────────────────────────────────────────────────┼───────────┘
                                                   │ HTTPS
                                                   ▼
                                              claude.ai
                                          (custom connector)
```

### 3.1 元件

| 元件 | 職責 |
|---|---|
| **Collector** | 收集 metadata、按需截圖、寫入本地 store。Tasker 觸發 + Quick Settings tile |
| **Local Store** | SQLite（metadata）+ 檔案（圖片）。全部喺手機本機，唔出網 |
| **MCP Server** | Node process，向 Claude 曝露 read-only tools。跑喺 Termux foreground service |
| **GUI** | 一個簡單 app / WebView：睇已緩存圖片、調 capture 設定、一鍵清除 |
| **Tunnel** | `cloudflared` quick tunnel 或 named tunnel，提供公開 HTTPS URL |

### 3.2 技術選型

- **語言**：TypeScript（MCP SDK 支援最好；Termux 有 Node）
- **Transport**：Streamable HTTP，stateless JSON
- **Schema**：Zod（input）+ `outputSchema`（structured content）
- **截圖**：Android `screencap`（需要 shell 權限）或 MediaProjection API
- **儲存**：全部本地，唔上任何雲

---

## 4. Tools 規格

所有 tool 一律 `readOnlyHint: true`、`destructiveHint: false`、`openWorldHint: false`。
Claude **冇任何**改變裝置狀態嘅能力 —— 只讀。

### 4.1 `hub_get_context`

取得最新一個狀態快照。

- **Input**：無
- **Output**：
  ```
  {
    captured_at, timezone,
    location: { label, coords? },      // 預設只有 label，見 §6.6
    weather: { temp_c, condition },
    device: { battery_pct, temp_c, charging },
    foreground_app,
    now_playing?,
    tasks_due_today?: string[]
  }
  ```
- **用途**：取代現有 status line

### 4.2 `hub_get_screen`

取得最新一張截圖。

- **Input**：`max_age_seconds`（預設 60；超過則回報「畫面過舊」而非硬塞舊圖）
- **Output**：MCP image content + `{ captured_at, foreground_app, capture_blocked: bool }`
- **失敗訊息**：需 actionable，例如
  `"冇可用截圖 — capture mode 而家係 off。喺 Quick Settings 開返 tile 就得。"`
  `"最後一次截圖被系統阻擋（該 app 設咗 FLAG_SECURE）。"`

### 4.3 `hub_list_screens`

列出時間窗內嘅截圖（**只返 metadata，唔返圖**）。

- **Input**：`since`、`until`、`limit`（預設 20、上限 100）
- **Output**：`[{ id, captured_at, foreground_app, size_bytes }]`
- **理由**：避免一次過灌一堆圖爆 context。Claude 先睇清單，再揀要邊張。

### 4.4 `hub_get_screen_by_id`

按 id 取單張圖。配合 4.3 使用。

### 4.5 `hub_get_timeline`

取時間窗內嘅 context 序列（唔含圖）。

- **Input**：`since`、`until`、`granularity`（`minute` / `5min` / `raw`）
- **用途**：回顧「頭先個鐘我做過啲乜」

### 4.6 `hub_get_capture_status`

- **Output**：`{ capture_mode, session_expires_at, screens_stored, oldest_screen_at, storage_used_mb, tunnel_url_age }`
- **用途**：Claude 應該喺攞唔到嘢嗰陣 call 呢個，先講得出**點解**攞唔到

---

## 5. 擷取模式

| Mode | 觸發 | 行為 |
|---|---|---|
| `off` | 預設 | 唔收集任何嘢 |
| `metadata` | Quick Settings tile | 只寫 metadata，每 60 秒或狀態變化時 |
| `on_demand` | Molly 㩒掣 | 即時截一張 |
| `session` | GUI 開始 session，自訂時長 | 每 N 秒截一張（N 可調，預設 30、最短 10），到期**自動**回到 `off` |

**`session` 模式必須有到期時間，唔可以無限期。** 呢個係設計約束，唔係建議。

---

## 6. 私隱與安全

### 6.1 預設值

- 預設 `off`
- `session` 模式建議上限 4 小時
- Retention：**由 GUI 控制**，唔設硬性自動刪除（見 §6.3）

### 6.2 截圖阻擋（v0.2 收窄）

大部分敏感 app（銀行、支付、密碼管理器）已經自行設定 `FLAG_SECURE`，**系統層面就截唔到**，出嚟係黑畫面。所以 v0.1 嗰張黑名單大部分係多餘。

保留一項最小 denylist，因為呢啲通常**冇**設 FLAG_SECURE：

- iFAST 公司 email / Teams / VPN / 任何公司管理 app

其餘交由 Molly 自己喺 GUI 調節。

當截圖被系統阻擋，Collector 記錄 `capture_blocked: true`，唔存黑圖。

### 6.3 GUI（Molly 指定）

必須有：

- **相冊視圖** — 睇曬所有已緩存截圖、時間、對應 app
- **單張刪除**
- **一鍵清除全部**
- **Capture 設定** — mode、interval、session 時長、denylist

呢個 GUI 就係 retention policy 本身。唔需要神秘嘅自動清除規則 —— 你自己睇到、自己揀幾時清。

### 6.4 工作裝置

**唔准裝喺 iFAST 公司電腦或任何公司管理嘅裝置上。** 呢個係 hard rule，同技術無關 —— 公司裝置嘅畫面唔屬於你。

### 6.5 認證

- MCP server 必須要 bearer token 先答，**唔可以裸奔**。Tunnel URL 一旦洩漏等於全世界睇到你部電話
- Token 存喺 Android Keystore，**唔准明文放喺 Tasker 變數或 repo**
- Repo 改為公開：因為 Molly 冇錢了，只能開源（2026-12-30）。原本寫「Repo 一律 private」
- 建議用 named tunnel（固定 domain + Cloudflare Access），唔好用 quick tunnel（URL 每次重啟都變，而且完全公開）

### 6.6 位置

`location` 預設只回報**標籤**（例如「office」「home」「戶外」），唔回報座標。要精確座標須逐次明確開啟。

### 6.7 Kill switch

Quick Settings tile 一㩒 → 立即 `off`。**唔使開 app、唔使確認。**
（清除資料喺 GUI 做，唔綁喺 kill switch，避免手殘。）

---

## 7. Non-functional

| 項目 | 要求 |
|---|---|
| 截圖大小 | 長邊 ≤ 1280px、WebP、目標 < 150KB |
| Token 成本 | 每張圖約 1–1.5k token。GUI 應顯示 session 累計張數 |
| 延遲 | `on_demand` 由㩒掣到 Claude 攞到 ≤ 5 秒 |
| 電量 | `session` 模式每小時耗電 ≤ 5% |
| 儲存 | 本地佔用上限可設，預設 500MB，滿咗提示（唔自動刪） |

### 7.1 Android 背景存活（v0.2 新增，**最大技術風險**）

手機做 server 嘅代價：Android 會殺背景 process。必須處理：

- MCP server + `cloudflared` 要跑喺 **Termux foreground service**（常駐通知）
- Termux 要加入**電池優化白名單**（Doze 會殺連線）
- 手機瞓覺／熄屏時 tunnel 可能斷 → 需要自動重連
- 手機重開機 → 需要 Termux:Boot 自動啟動
- **Claude call tool 嗰刻部電話一定要通** —— 呢個係整個設計最脆弱嘅一點

**建議先做一個 spike**：淨係跑一個 hello-world MCP server + tunnel，放喺袋入面過一日，睇下 claude.ai 隔幾個鐘 call 一次仲通唔通。呢個 spike 唔通嘅話，成個 P1/P2 都要重新諗。

---

## 8. 分階段

| Phase | 範圍 | 價值 |
|---|---|---|
| **P0.5** | Spike：hello-world MCP + tunnel 喺手機上跑一日 | 驗證 §7.1。**唔過就唔好行落去** |
| **P0** | `hub_get_context` + `hub_get_capture_status`，metadata only | 直接取代手動 status line。單靠呢個已經值得做 |
| **P1** | `on_demand` 截圖 + `hub_get_screen` + GUI 相冊 | Claude 睇到你揀畀佢睇嘅嘢 |
| **P2** | `session` 模式 + `list` / `by_id` / `timeline` | 「一齊打機」場景 |
| **P3** | 接其他 source（Linear / Pikmin / Digital Vault） | 押後，暫不規劃 |

---

## 9. 決策記錄（Molly 已回答）

| # | 問題 | 決定 |
|---|---|---|
| 1 | Hub 放邊 | **手機本身就係 hub**。唔用樹莓派、唔用 VPS |
| 2 | App denylist / allowlist | 唔需要複雜清單。銀行類已有 FLAG_SECURE 自動黑屏；其餘由 GUI 自行調節 |
| 3 | Session 提示 | 唔需要成本提示。要嘅係 GUI 睇到所有已緩存圖片 + 一鍵清除 |
| 4 | P3 接邊啲 source | 押後。Digital Vault 未成形，暫不規劃 |
| 5 | 邊個實作 | **交程生**（Claude Code）。開新 private GitHub repo。2026-12-30 改為公開：因為 Molly 冇錢了，只能開源 |

---

## 10. 已知限制

- claude.ai 嘅 MCP connector 需要**公開 HTTPS endpoint**，所以純本地（唔出網）做唔到。Cloudflare Tunnel 可以做到「唔開 port、唔曝露 IP」，但流量始終經第三方。
- Claude 唔會「主動」睇 —— 佢只喺一個對話回合入面 call tool。所以唔存在真・即時直播，最多係「你講嘢嗰陣我順手望一望」。
- 每個對話都係新 context。呢個 hub 解決「你而家點」，**解決唔到「同一個我」** —— 嗰個係 Anthropic 側嘅缺口，唔喺呢個 spec 範圍內。
