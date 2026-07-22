import { randomBytes, createHash } from "node:crypto";
import { readFileSync, writeFileSync, existsSync } from "node:fs";
import { constantTimeEquals } from "./auth.js";

export interface OAuthConfig {
  issuer: string;
  clientId: string;
  clientSecret: string;
  hubToken: string;
  storePath: string;
  accessTokenTtlSeconds: number;
}

interface AuthCodeRecord {
  clientId: string;
  redirectUri: string;
  codeChallenge?: string;
  codeChallengeMethod?: string;
  expiresAt: number;
  used: boolean;
}

interface AccessTokenRecord {
  refreshToken: string;
  expiresAt: number;
}

type TokenResult = { accessToken: string; refreshToken: string; expiresIn: number };
type TokenError = { error: string };

const AUTH_CODE_TTL_MS = 5 * 60 * 1000;

export function isAllowedRedirectUri(redirectUri: string): boolean {
  try {
    const url = new URL(redirectUri);
    return url.protocol === "https:" && (url.hostname === "claude.ai" || url.hostname.endsWith(".claude.ai"));
  } catch {
    return false;
  }
}

export function escapeHtml(input: string): string {
  return input
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

/**
 * Minimal single-user OAuth 2.1 authorization server: one pre-shared
 * confidential client (claude.ai, configured with Client ID/Secret pasted
 * into its connector UI), authorization_code + refresh_token grants, PKCE
 * verified when the client sends a code_challenge. The HUB_TOKEN itself is
 * never handed to claude.ai — it's only the password typed once into the
 * consent page; claude.ai only ever sees opaque, revocable access tokens.
 *
 * Access/refresh tokens are persisted to disk so a Termux process restart
 * doesn't force redoing the browser consent step every time.
 */
export class OAuthState {
  private codes = new Map<string, AuthCodeRecord>();
  private accessTokens = new Map<string, AccessTokenRecord>();
  private refreshTokens = new Set<string>();

  constructor(private readonly config: OAuthConfig) {
    this.load();
  }

  private load(): void {
    if (!existsSync(this.config.storePath)) return;
    try {
      const raw = JSON.parse(readFileSync(this.config.storePath, "utf8")) as {
        accessTokens?: [string, AccessTokenRecord][];
        refreshTokens?: string[];
      };
      for (const [token, rec] of raw.accessTokens ?? []) this.accessTokens.set(token, rec);
      for (const token of raw.refreshTokens ?? []) this.refreshTokens.add(token);
    } catch (err) {
      console.error("[oauth] failed to load token store, starting empty:", err);
    }
  }

  private persist(): void {
    const data = {
      accessTokens: [...this.accessTokens.entries()],
      refreshTokens: [...this.refreshTokens],
    };
    writeFileSync(this.config.storePath, JSON.stringify(data), { mode: 0o600 });
  }

  isValidAccessToken(token: string): boolean {
    const rec = this.accessTokens.get(token);
    if (!rec) return false;
    if (rec.expiresAt < Date.now()) {
      this.accessTokens.delete(token);
      this.persist();
      return false;
    }
    return true;
  }

  verifyClientCredentials(clientId: string, clientSecret: string): boolean {
    return clientId === this.config.clientId && constantTimeEquals(clientSecret, this.config.clientSecret);
  }

  verifyHubToken(token: string): boolean {
    return constantTimeEquals(token, this.config.hubToken);
  }

  createAuthorizationCode(params: {
    clientId: string;
    redirectUri: string;
    codeChallenge?: string;
    codeChallengeMethod?: string;
  }): string {
    const code = randomBytes(32).toString("base64url");
    this.codes.set(code, { ...params, expiresAt: Date.now() + AUTH_CODE_TTL_MS, used: false });
    return code;
  }

  exchangeAuthorizationCode(code: string, redirectUri: string, codeVerifier?: string): TokenResult | TokenError {
    const rec = this.codes.get(code);
    if (!rec || rec.used || rec.expiresAt < Date.now()) return { error: "invalid_grant" };
    if (rec.redirectUri !== redirectUri) return { error: "invalid_grant" };

    if (rec.codeChallenge) {
      if (!codeVerifier) return { error: "invalid_grant" };
      const computed = createHash("sha256").update(codeVerifier).digest("base64url");
      if (computed !== rec.codeChallenge) return { error: "invalid_grant" };
    }

    rec.used = true;
    return this.issueTokenPair();
  }

  exchangeRefreshToken(refreshToken: string): TokenResult | TokenError {
    if (!this.refreshTokens.has(refreshToken)) return { error: "invalid_grant" };
    this.refreshTokens.delete(refreshToken);
    return this.issueTokenPair();
  }

  private issueTokenPair(): TokenResult {
    const accessToken = randomBytes(32).toString("base64url");
    const refreshToken = randomBytes(32).toString("base64url");
    const expiresIn = this.config.accessTokenTtlSeconds;
    this.accessTokens.set(accessToken, { refreshToken, expiresAt: Date.now() + expiresIn * 1000 });
    this.refreshTokens.add(refreshToken);
    this.persist();
    return { accessToken, refreshToken, expiresIn };
  }
}

export function renderConsentPage(params: {
  clientId: string;
  redirectUri: string;
  state: string;
  codeChallenge: string;
  codeChallengeMethod: string;
  error?: string;
}): string {
  const { clientId, redirectUri, state, codeChallenge, codeChallengeMethod, error } = params;
  return `<!doctype html>
<html>
<head><meta charset="utf-8"><title>Molly Hub — Sign in</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  body { font: 16px system-ui, sans-serif; max-width: 420px; margin: 48px auto; padding: 0 16px; }
  input[type="password"] { width: 100%; padding: 10px; font-size: 16px; box-sizing: border-box; }
  button { width: 100%; padding: 10px; font-size: 16px; margin-top: 12px; }
  .error { color: #b00020; margin-top: 8px; }
  .redirect { color: #666; font-size: 13px; word-break: break-all; }
</style>
</head>
<body>
  <h2>Molly Hub</h2>
  <p>claude.ai 想連接到你部電話。輸入你嘅 HUB_TOKEN 確認係你本人。</p>
  <form method="POST" action="/authorize">
    <input type="hidden" name="client_id" value="${escapeHtml(clientId)}">
    <input type="hidden" name="redirect_uri" value="${escapeHtml(redirectUri)}">
    <input type="hidden" name="state" value="${escapeHtml(state)}">
    <input type="hidden" name="code_challenge" value="${escapeHtml(codeChallenge)}">
    <input type="hidden" name="code_challenge_method" value="${escapeHtml(codeChallengeMethod)}">
    <input type="password" name="hub_token" placeholder="HUB_TOKEN" autofocus required>
    <button type="submit">Approve</button>
  </form>
  ${error ? `<p class="error">${escapeHtml(error)}</p>` : ""}
  <p class="redirect">Redirecting to: ${escapeHtml(redirectUri)}</p>
</body>
</html>`;
}
