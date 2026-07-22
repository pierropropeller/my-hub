# Molly Hub MCP — P0.5 Spike

呢個唔係完整產品，係 [molly-hub-mcp-spec.md v0.2](docs/molly-hub-mcp-spec.md) §7.1/§8 講嘅**可行性 spike**：
一個得一個 tool（`hub_ping`）嘅 MCP server，跑喺 Termux，經 cloudflared named
tunnel 曝露俾 claude.ai，目的淨係驗證「手機做 hub」呢個架構撐唔撐得住。

**呢個 spike 唔包括**：`hub_get_context`、截圖、GUI、Tasker 整合 —— 呢啲全部係
P0/P1/P2，唔喺呢次範圍。

---

## 目錄

1. [架構](#架構)
2. [Termux 裝機](#1-termux-裝機)
3. [攞 repo、build](#2-攞-repo build)
4. [Secrets — HUB_TOKEN](#3-secrets--hub_token)
5. [Termux:API（狀態通知）](#4-termuxapi狀態通知)
6. [termux-services（foreground service）](#5-termux-servicesforeground-service)
7. [Termux:Boot（開機自啟）](#6-termuxboot開機自啟)
8. [電池優化白名單](#7-電池優化白名單)
9. [cloudflared named tunnel](#8-cloudflared-named-tunnel)
10. [claude.ai custom connector](#9-claudeai-custom-connector)
11. [驗收 — Definition of Done](#10-驗收--definition-of-done)
12. [跑一日之後要記錄嘅三條問題](#11-跑一日之後要記錄嘅三條問題)

---

## 架構

```
Pixel 10 (Termux)
  ├─ node dist/server.js   ── 127.0.0.1:8787, Streamable HTTP, stateless
  ├─ cloudflared tunnel run ── named tunnel → https://<你嘅子域名>/mcp
  └─ hub-status-notify.sh  ── 每 N 秒 curl 127.0.0.1:8787/healthz，
                               更新一個 ongoing notification（green/red）

三者都以 termux-services 管理，restart-on-crash；
Termux:Boot 負責喺開機時重新拉起。
```

`/mcp` 冇有效 OAuth access token 一律 401（見 §9——claude.ai 而家嘅 UI 逼
到要用 OAuth，唔係原本設想嘅 static bearer）；`/healthz` 就簡單啲，直接用
`HUB_TOKEN` 做 bearer check（佢淨係俾本機嘅 `hub-status-notify.sh` 用，
claude.ai 唔會掂到）。兩條路徑都係「冇 token/token 錯一律 401」，冇例外，
呼應 §6.5 嘅硬性要求。

---

## 1. Termux 裝機

**用 F-Droid 版 Termux，唔好用 Play Store 版**（Play Store 版已經停止更新，
好多 package 裝唔到）。連埋 Termux:API 同 Termux:Boot 都要用 F-Droid 版本，
三個 app 一定要係同一個來源（簽名要match），唔可以一個 F-Droid 一個 Play Store。

裝：
- [Termux](https://f-droid.org/packages/com.termux/)
- [Termux:API](https://f-droid.org/packages/com.termux.api/)
- [Termux:Boot](https://f-droid.org/packages/com.termux.boot/)

開返 Termux，更新套件：

```sh
pkg update -y && pkg upgrade -y
pkg install -y nodejs-lts git termux-services termux-api cloudflared curl openssl-tool
```

如果你部 Termux 冇 `cloudflared` 呢個 package（唔同 mirror 有時未同步），改用
[官方 GitHub release 嘅 aarch64 binary](https://github.com/cloudflare/cloudflared/releases)
手動放落 `$PREFIX/bin/cloudflared` 再 `chmod +x`。

裝完 `termux-api` 之後，**一定要打開 Termux:API app 一次**，等 Android
問「允許通知」嗰陣揀允許 —— 冇呢步 `termux-notification` 會靜靜地失敗。

---

## 2. 攞 repo、build

Repo 係 private。喺 Termux 用你自己嘅 GitHub 帳號 clone（建議用 fine-grained
PAT，唔好用密碼）：

```sh
cd ~
git clone https://github.com/pierropropeller/MollyHub.git molly-hub-mcp
cd molly-hub-mcp
npm install
npm run build
```

`npm run build` 會用 `tsc` 將 `src/*.ts` 編譯做純 JS 落 `dist/`——刻意冇用
`tsx`/`esbuild` 呢類帶 native binary 嘅工具，因為 Termux 唔一定有對應嘅
prebuilt binary，用純 `tsc` + `node` 最穩陣。

---

## 3. Secrets — HUB_TOKEN、OAuth client

**Token 一律唔入 repo、唔入 Tasker 明文變數。** 呢個 spike 嘅做法：所有 secrets
存喺一個 repo 之外嘅檔案 `~/.molly-hub.env`（唔係 repo 入面嗰個 `.env`），咁樣
就算你打錯 `git add -A`，個檔案都唔喺 working tree 入面，冚唔到。

> **點解仲有 OAuth Client ID/Secret？** claude.ai 而家個 「Add custom
> connector」UI 淨係支援 OAuth（見 §9），冇欄位可以直接貼 static bearer
> token。所以架構變咗：`HUB_TOKEN` 唔會再直接交俾 claude.ai——佢變成
> **你喺 `/authorize` 個登入頁打嘅密碼**，用嚟證明係你本人一次性同意連接；
> 之後 claude.ai 手上淨係攞住一個由 server 動態發嘅 OAuth access token
> （會過期、會 refresh、可以隨時 revoke），`HUB_TOKEN` 本身永遠唔會經
> tunnel 傳俾 claude.ai。

```sh
TOKEN=$(openssl rand -hex 32)
CLIENT_ID=$(openssl rand -hex 16)
CLIENT_SECRET=$(openssl rand -hex 32)

cat > ~/.molly-hub.env <<EOF
export HUB_TOKEN="$TOKEN"
export OAUTH_CLIENT_ID="$CLIENT_ID"
export OAUTH_CLIENT_SECRET="$CLIENT_SECRET"
export PUBLIC_BASE_URL="https://molly-hub.<你嘅域名>"
export PORT=8787
export HUB_STATUS_INTERVAL_SECONDS=30
export OAUTH_ACCESS_TOKEN_TTL_SECONDS=3600
EOF
chmod 600 ~/.molly-hub.env

echo "登入頁密碼（HUB_TOKEN）：$TOKEN"
echo "claude.ai connector 嘅 Client ID：$CLIENT_ID"
echo "claude.ai connector 嘅 Client Secret：$CLIENT_SECRET"
```

三個都記低——`HUB_TOKEN` 喺 §9 加 connector 嗰陣、browser 彈個登入頁時要打；
`OAUTH_CLIENT_ID`/`OAUTH_CLIENT_SECRET` 就直接貼落 claude.ai 個 Advanced
settings 欄位。

`src/server.ts` 起動時會讀呢幾個環境變數（`HUB_TOKEN`、`OAUTH_CLIENT_ID`、
`OAUTH_CLIENT_SECRET`、`PUBLIC_BASE_URL`）；任何一個冇設就直接 refuse to
start（`process.exit(1)`），唔會靜靜哋當冇認證咁跑。

claude.ai 拎到嘅 OAuth access token 會存喺 `~/.molly-hub-oauth-store.json`
（一樣喺 repo 之外，`chmod 600`）——呢個檔案存在嘅意義係：Termux process
死咗再自動重開之後，claude.ai 唔使再彈瀏覽器畀你重新同意一次，之前發出嘅
token（或者佢嘅 refresh token）繼續有效。

---

## 4. Termux:API（狀態通知）

測試通知行唔行得：

```sh
termux-notification --id test --title "hello" --content "world"
```

見到 Android 通知欄有嘢就得。呢個機制就係用嚟答**「process 死咗嘅時候，我
點知？」**——`deploy/hub-status-notify.sh` 會用同一個 `--id`
持續 update 一個 ongoing notification，唔使開 app、唔使等 Claude timeout，
拉低通知欄就見到綠（alive）定紅（DOWN）。

---

## 5. termux-services（foreground service）

裝完 `termux-services` 之後，**要完全關閉再重開 Termux 一次**（唔係開多個
session），等佢個 shell hook 拉起 `runsvdir` supervisor。

確認 supervisor 已經跑緊：

```sh
ls "$PREFIX/var/service"      # 應該存在（可能仲係空）
pgrep -fl runsvdir
```

將三個 service 定義（已喺 repo `deploy/termux-services/` 入面）接入
termux-services 監察緊嘅目錄。**淨係 symlink `run` 呢個檔案本身，唔好
symlink 成個 folder**——如果你 symlink 成個 folder，`runsv` 會將佢自己嘅
control 檔（`supervise/`、pid、status）直接寫入嗰個 folder，而嗰個 folder
其實即係你個 git repo 度嗰個目錄（symlink 令兩個路徑係同一個實體位置），
結果就係 repo 度無端端多咗一堆 `supervise/`、`typechange: run` 嘅 git
status 垃圾。淨 symlink `run` 就冇呢個問題，`$PREFIX/var/service/<name>`
本身係一個獨立、唔喺 git 追蹤範圍嘅真實目錄，`run` 嘅內容就用返 repo
度嗰份，`git pull` 更新完 script 都即時生效：

```sh
for svc in molly-hub cloudflared-tunnel hub-status-notify; do
  mkdir -p "$PREFIX/var/service/$svc"
  ln -sf "$HOME/molly-hub-mcp/deploy/termux-services/$svc/run" "$PREFIX/var/service/$svc/run"
  sv-enable "$svc"
  sv up "$svc"
done
```

如果你之前跟舊版 README 用咗「symlink 成個 folder」嗰種做法，先清返：

```sh
for svc in molly-hub cloudflared-tunnel hub-status-notify; do
  sv down "$svc" 2>/dev/null
  rm -f "$PREFIX/var/service/$svc"        # 移除舊嘅、指去成個 repo folder 嗰個 symlink
done
cd ~/molly-hub-mcp
git restore .                              # 還原畀 runsv 摷過嘅 run 檔（typechange）
git clean -fd deploy/termux-services       # 刪走 runsv 留低嘅 supervise/、pid 等 untracked 垃圾
git status                                 # 應該乾淨返
```

再跑返上面嗰段正確嘅 symlink 指令。

睇 log／狀態：

```sh
sv status molly-hub cloudflared-tunnel hub-status-notify
```

如果 `molly-hub` 一路 restart，多數係 `~/.molly-hub.env` 未設好——睇返
§3。

---

## 6. Termux:Boot（開機自啟）

```sh
mkdir -p ~/.termux/boot
ln -sf "$HOME/molly-hub-mcp/deploy/boot/start-molly-hub-services.sh" \
  ~/.termux/boot/start-molly-hub-services.sh
chmod +x ~/.termux/boot/start-molly-hub-services.sh
```

開一次 Termux:Boot app（同 Termux:API 一樣，Android 會問權限，要俾）。之後
重開機，`~/.termux/boot/` 入面嘅 script 會自動行一次，負責:
`termux-wake-lock` + 確保 `runsvdir` 起咗 + `sv-enable`/`sv up` 三個
service。

**呢一步係咪真係得，本身就係 spike 要驗證嘅嘢之一**（見 §11 問題 2）——
唔好假設佢一定得，重開機之後實測。

---

## 7. 電池優化白名單

Android 設定 → Apps → 逐一揀 **Termux**、**Termux:API**、**Termux:Boot**
→ Battery → 揀 **Unrestricted**（唔好淨係 "Optimized"）。Pixel 10 行原生
Android，冇 MIUI/ColorOS 嗰啲額外「自啟動」開關，淨係呢個 battery 白名單同
Doze exemption 有關。

想用 adb confirm（可選，唔強制）：

```sh
adb shell dumpsys deviceidle whitelist | grep termux
```

---

## 8. cloudflared named tunnel

**唔用 quick tunnel**（`cloudflared tunnel --url`）——嗰種 URL 每次重啟都變，
而且完全公開冇認證層。用 named tunnel：

```sh
cloudflared tunnel login          # 開瀏覽器登入你嘅 Cloudflare 帳號 + 揀域名
cloudflared tunnel create molly-hub
# 輸出會有個 tunnel UUID，同一個 credentials json（存喺 ~/.cloudflared/）

cloudflared tunnel route dns molly-hub molly-hub.<你嘅域名>
```

複製 `deploy/cloudflared/config.example.yml` 去 `~/.cloudflared/config.yml`
（**唔係複製入 repo 度**），填返啱嘅 UUID 同 hostname：

```sh
cp ~/molly-hub-mcp/deploy/cloudflared/config.example.yml ~/.cloudflared/config.yml
# 然後編輯 ~/.cloudflared/config.yml 填 tunnel UUID + credentials-file + hostname
```

`~/.cloudflared/` 成個目錄都喺 repo 之外，`config.yml` 同個 credentials
json 都唔會經 git 經過。

**唔好** run `cloudflared service install`——嗰個係俾有 systemd/OpenRC 嘅
Linux 用，Termux 冇呢啲，會出錯（`inaccessible path` 之類）。我哋用返
§5 嘅 termux-services run script 去 supervise 佢。

Enable 咗 `cloudflared-tunnel` service 之後（§5 已經做咗），確認: `sv status
cloudflared-tunnel` 顯示緊跑緊，再由手機瀏覽器打
`https://molly-hub.<你嘅域名>/.well-known/oauth-authorization-server`
（呢個 endpoint 唔使 token 都答到，見到一段 JSON 就證明 tunnel 已經通咗）。

---

## 9. claude.ai custom connector

**實測發現**（見開發過程）：claude.ai 而家個「Add custom connector」對話框
淨係得 `Name`、`Remote MCP server URL`，同 Advanced settings 入面兩個
**optional** 嘅 `OAuth Client ID` / `OAuth Client Secret`——冇任何欄位可以
直接貼 header 或者 static bearer token。所以 §3 已經將 `HUB_TOKEN` 改咗做
一個「登入密碼」，實際俾 claude.ai 用嘅係 server 自己簽發嘅 OAuth token。

步驟：

1. claude.ai → Settings → Connectors → Add custom connector
2. **Name**：隨便填，例如 `Molly Hub`
3. **Remote MCP server URL**：`https://molly-hub.<你嘅域名>/mcp`
4. 展開 **Advanced settings**：
   - **OAuth Client ID** 填 §3 個 `OAUTH_CLIENT_ID`
   - **OAuth Client Secret** 填 §3 個 `OAUTH_CLIENT_SECRET`
5. 撳 **Add**——claude.ai 會自動搵到你 server 嘅
   `/.well-known/oauth-authorization-server`，彈一個瀏覽器分頁去
   `https://molly-hub.<你嘅域名>/authorize`
6. 呢頁會問你打 **HUB_TOKEN**（§3 嗰個，唔係 Client Secret）。打啱、撳
   **Approve**，瀏覽器會跳返 claude.ai，connector 應該即刻變 Connected
7. 之後 claude.ai 就淨係用返動態發出嗰個 access token（1 小時後過期會自動
   用 refresh token 換新，全程唔使你再理）

參考：[Third party connectors with remote MCP](https://claude.com/docs/connectors/custom/remote-mcp)

如果之後 claude.ai 官方 UI 加返一個直接填 static bearer/header 嘅欄位
（搜到有個 beta 逐步開放緊，見 issue #112/#411 討論），呢層 OAuth 就可以
省返、改用返最簡單嗰個 raw token 設計——但依家（今日測試個刻）冇呢個選項，
所以呢份 spike 一定要行 OAuth 呢條路先連得到。

---

## 10. 驗收 — Definition of Done

完成咗 §9 嗰次一次性瀏覽器同意之後，喺 claude.ai 開個新對話，打「ping 一下
hub」，Claude 應該會 call `hub_ping` 並且回覆類似：

```json
{ "server_started_at": "...", "uptime_seconds": 1234, "now": "..." }
```

部電話放袋，過一日，第二日再打一次相同嘅嘢，`uptime_seconds` 應該仲喺度
不斷升（or 如果中間死過重連，`server_started_at` 會變）——兩種情況都要記錄
低（見下面）。

---

## 11. 跑一日之後要記錄嘅三條問題

呢三條答案決定 P0/P1/P2 整個架構走唔走得落去（spec §7.1）：

1. **process 死咗嘅時候，我點知？**
   睇 `hub-status-notify` 個 ongoing notification（拉通知欄，唔使開
   app）。記錄：由 process 真正死咗，到通知欄變紅，中間隔咗幾耐
   （由 `HUB_STATUS_INTERVAL_SECONDS` 決定，預設 30 秒一 check）。

2. **熄屏 / Doze / 重開機之後，隔幾耐仲通？**
   實測方法：
   - 熄屏放一段時間（例如 1 小時），再由另一部裝置 curl
     `https://molly-hub.<域名>/mcp`，睇響應時間。
   - 手動重開機，記錄由開機完成到 `sv status` 三個 service 都變返
     `run:` 狀態，隔咗幾耐。
   - 記錄呢段時間有冇斷過（`hub-status-notify` 嘅通知歷史 / log）。

3. **實測耗電**
   開始前後记錄電量 %（Android 設定 → Battery，睇 Termux 相關 app 嘅
   用電佔比），連續跑 24 小時，計算平均每小時耗電 %。spec §7.1 non-functional
   要求 `session` 模式每小時 ≤5%，但呢個係 P2 先有嘅要求；今次 spike 淨係
   跑 `hub_ping`（幾乎冇 CPU 負載），主要睇 idle 常駐（node + cloudflared +
   wake-lock）本身嘅耗電基線。

將呢三條嘅實測結果回報俾 Molly，先決定 P0 (`hub_get_context`) 值唔值得繼續。
