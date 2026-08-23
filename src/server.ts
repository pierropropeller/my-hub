import { homedir } from "node:os";
import { join } from "node:path";
import { readFileSync } from "node:fs";
import express from "express";
import { z } from "zod";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/streamableHttp.js";
import { createBearerAuthMiddleware } from "./auth.js";
import { OAuthState, isAllowedRedirectUri, renderConsentPage } from "./oauth.js";

function requireEnv(name: string): string {
  const value = process.env[name];
  if (!value) {
    console.error(
      `[molly-hub] FATAL: ${name} env var is not set. Refusing to start rather ` +
        `than run with a missing credential. Set it before launching (see README).`
    );
    process.exit(1);
  }
  return value;
}

const HUB_TOKEN = requireEnv("HUB_TOKEN");
const OAUTH_CLIENT_ID = requireEnv("OAUTH_CLIENT_ID");
const OAUTH_CLIENT_SECRET = requireEnv("OAUTH_CLIENT_SECRET");
// Public HTTPS base URL as seen through the cloudflared tunnel — needed to
// build absolute URLs in OAuth metadata/responses (the process itself only
// knows it's bound to loopback).
const PUBLIC_BASE_URL = requireEnv("PUBLIC_BASE_URL").replace(/\/+$/, "");

const MOLLY_LOG_PATH = process.env.MOLLY_LOG_PATH ?? "/sdcard/Tasker/log/molly-log.jsonl";
const MOLLY_LOG_TAIL_LINES = 30;

const PORT = Number(process.env.PORT ?? 8787);
// Bind to loopback only: the public HTTPS surface is cloudflared, not this
// process listening on the phone's network interface directly.
const HOST = process.env.HOST ?? "127.0.0.1";
const ACCESS_TOKEN_TTL_SECONDS = Number(process.env.OAUTH_ACCESS_TOKEN_TTL_SECONDS ?? 3600);
const TOKEN_STORE_PATH = process.env.OAUTH_TOKEN_STORE_PATH ?? join(homedir(), ".molly-hub-oauth-store.json");

const SERVER_STARTED_AT = new Date();

const oauthState = new OAuthState({
  issuer: PUBLIC_BASE_URL,
  clientId: OAUTH_CLIENT_ID,
  clientSecret: OAUTH_CLIENT_SECRET,
  hubToken: HUB_TOKEN,
  storePath: TOKEN_STORE_PATH,
  accessTokenTtlSeconds: ACCESS_TOKEN_TTL_SECONDS,
});

// Best-effort, raw (unparsed) tail of a local Tasker log — used only to give
// hub_ping's response some extra context when the file happens to be
// readable. Any failure (missing file, no storage permission, whatever) is
// swallowed so it never affects the ping itself.
function readMollyLogTail(): string | undefined {
  try {
    const raw = readFileSync(MOLLY_LOG_PATH, "utf8");
    const lines = raw.split("\n").filter((line) => line.length > 0);
    const tail = lines.slice(-MOLLY_LOG_TAIL_LINES).join("\n");
    return tail || undefined;
  } catch {
    return undefined;
  }
}

function buildMcpServer(): McpServer {
  const server = new McpServer({ name: "molly-hub", version: "0.5.0" });

  server.registerTool(
    "hub_ping",
    {
      title: "Hub Ping",
      description:
        "Liveness check for Molly Hub. Returns when the server process started, " +
        "how long it has been running, and the current server time.",
      inputSchema: {},
      outputSchema: {
        server_started_at: z.string().describe("ISO 8601 timestamp of process start"),
        uptime_seconds: z.number().describe("Seconds since process start"),
        now: z.string().describe("ISO 8601 timestamp of this response"),
      },
      annotations: {
        readOnlyHint: true,
        destructiveHint: false,
        openWorldHint: false,
      },
    },
    async () => {
      const now = new Date();
      const payload = {
        server_started_at: SERVER_STARTED_AT.toISOString(),
        uptime_seconds: Math.round((now.getTime() - SERVER_STARTED_AT.getTime()) / 1000),
        now: now.toISOString(),
      };

      const content: Array<{ type: "text"; text: string }> = [
        { type: "text", text: JSON.stringify(payload) },
      ];
      const logTail = readMollyLogTail();
      if (logTail) {
        content.push({ type: "text", text: logTail });
      }

      return {
        content,
        structuredContent: payload,
      };
    }
  );

  return server;
}

const app = express();
app.use(express.json());
app.use(express.urlencoded({ extended: false }));

// ---------------------------------------------------------------------------
// Public OAuth discovery + flow endpoints. These MUST be reachable without a
// bearer token — that is the entire point of them — so they are registered
// before the bearer-auth middleware below and never call it.
// ---------------------------------------------------------------------------

const resourceMetadataUrl = `${PUBLIC_BASE_URL}/.well-known/oauth-protected-resource`;

app.get("/.well-known/oauth-protected-resource", (_req, res) => {
  res.json({
    resource: `${PUBLIC_BASE_URL}/mcp`,
    authorization_servers: [PUBLIC_BASE_URL],
  });
});

app.get("/.well-known/oauth-authorization-server", (_req, res) => {
  res.json({
    issuer: PUBLIC_BASE_URL,
    authorization_endpoint: `${PUBLIC_BASE_URL}/authorize`,
    token_endpoint: `${PUBLIC_BASE_URL}/token`,
    response_types_supported: ["code"],
    grant_types_supported: ["authorization_code", "refresh_token"],
    token_endpoint_auth_methods_supported: ["client_secret_post", "client_secret_basic"],
    code_challenge_methods_supported: ["S256"],
  });
});

app.get("/authorize", (req, res) => {
  const { response_type, client_id, redirect_uri, state, code_challenge, code_challenge_method } = req.query;

  if (response_type !== "code") {
    res.status(400).send("unsupported response_type");
    return;
  }
  if (typeof client_id !== "string" || client_id !== OAUTH_CLIENT_ID) {
    res.status(400).send("unknown client_id");
    return;
  }
  if (typeof redirect_uri !== "string" || !isAllowedRedirectUri(redirect_uri)) {
    res.status(400).send("redirect_uri not allowed");
    return;
  }

  res.status(200).type("html").send(
    renderConsentPage({
      clientId: client_id,
      redirectUri: redirect_uri,
      state: typeof state === "string" ? state : "",
      codeChallenge: typeof code_challenge === "string" ? code_challenge : "",
      codeChallengeMethod: typeof code_challenge_method === "string" ? code_challenge_method : "",
    })
  );
});

app.post("/authorize", (req, res) => {
  const { client_id, redirect_uri, state, code_challenge, code_challenge_method, hub_token } = req.body ?? {};

  if (typeof client_id !== "string" || client_id !== OAUTH_CLIENT_ID) {
    res.status(400).send("unknown client_id");
    return;
  }
  if (typeof redirect_uri !== "string" || !isAllowedRedirectUri(redirect_uri)) {
    res.status(400).send("redirect_uri not allowed");
    return;
  }

  const safeState = typeof state === "string" ? state : "";
  const safeChallenge = typeof code_challenge === "string" ? code_challenge : "";
  const safeChallengeMethod = typeof code_challenge_method === "string" ? code_challenge_method : "";

  if (typeof hub_token !== "string" || !oauthState.verifyHubToken(hub_token)) {
    res.status(401).type("html").send(
      renderConsentPage({
        clientId: client_id,
        redirectUri: redirect_uri,
        state: safeState,
        codeChallenge: safeChallenge,
        codeChallengeMethod: safeChallengeMethod,
        error: "Token 錯誤，請再試一次。",
      })
    );
    return;
  }

  const code = oauthState.createAuthorizationCode({
    clientId: client_id,
    redirectUri: redirect_uri,
    codeChallenge: safeChallenge || undefined,
    codeChallengeMethod: safeChallengeMethod || undefined,
  });

  const location = new URL(redirect_uri);
  location.searchParams.set("code", code);
  if (safeState) location.searchParams.set("state", safeState);
  res.redirect(302, location.toString());
});

app.post("/token", (req, res) => {
  const body = req.body ?? {};
  let clientId = typeof body.client_id === "string" ? body.client_id : undefined;
  let clientSecret = typeof body.client_secret === "string" ? body.client_secret : undefined;

  const authHeader = req.header("authorization");
  if (!clientSecret && authHeader?.startsWith("Basic ")) {
    const decoded = Buffer.from(authHeader.slice("Basic ".length), "base64").toString("utf8");
    const sep = decoded.indexOf(":");
    if (sep !== -1) {
      clientId = clientId ?? decoded.slice(0, sep);
      clientSecret = decoded.slice(sep + 1);
    }
  }

  if (!clientId || !clientSecret || !oauthState.verifyClientCredentials(clientId, clientSecret)) {
    res.status(401).json({ error: "invalid_client" });
    return;
  }

  if (body.grant_type === "authorization_code") {
    const { code, redirect_uri, code_verifier } = body;
    if (typeof code !== "string" || typeof redirect_uri !== "string") {
      res.status(400).json({ error: "invalid_request" });
      return;
    }
    const result = oauthState.exchangeAuthorizationCode(code, redirect_uri, code_verifier);
    if ("error" in result) {
      res.status(400).json({ error: result.error });
      return;
    }
    res.status(200).json({
      access_token: result.accessToken,
      token_type: "Bearer",
      expires_in: result.expiresIn,
      refresh_token: result.refreshToken,
    });
    return;
  }

  if (body.grant_type === "refresh_token") {
    const { refresh_token } = body;
    if (typeof refresh_token !== "string") {
      res.status(400).json({ error: "invalid_request" });
      return;
    }
    const result = oauthState.exchangeRefreshToken(refresh_token);
    if ("error" in result) {
      res.status(400).json({ error: result.error });
      return;
    }
    res.status(200).json({
      access_token: result.accessToken,
      token_type: "Bearer",
      expires_in: result.expiresIn,
      refresh_token: result.refreshToken,
    });
    return;
  }

  res.status(400).json({ error: "unsupported_grant_type" });
});

// ---------------------------------------------------------------------------
// Protected endpoints. /mcp is guarded by dynamically issued OAuth access
// tokens (what claude.ai actually holds after the flow above). /healthz is
// guarded by the original static HUB_TOKEN — it's only ever called by the
// on-device status-notify script, never by claude.ai, so it doesn't need to
// go through OAuth at all.
// ---------------------------------------------------------------------------

const mcpAuth = createBearerAuthMiddleware({
  isValidToken: (token) => oauthState.isValidAccessToken(token),
  resourceMetadataUrl,
});

const healthzAuth = createBearerAuthMiddleware({
  isValidToken: (token) => oauthState.verifyHubToken(token),
});

// Stateless JSON MCP endpoint: a fresh McpServer + transport per request,
// no session state kept between calls.
app.post("/mcp", mcpAuth, async (req, res) => {
  try {
    const server = buildMcpServer();
    const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined });
    res.on("close", () => {
      transport.close();
      server.close();
    });
    await server.connect(transport);
    await transport.handleRequest(req, res, req.body);
  } catch (err) {
    console.error("[molly-hub] error handling /mcp request:", err);
    if (!res.headersSent) {
      res.status(500).json({
        jsonrpc: "2.0",
        error: { code: -32603, message: "Internal server error" },
        id: null,
      });
    }
  }
});

// Stateless mode: no server-initiated streams, no sessions to delete.
app.get("/mcp", mcpAuth, (_req, res) => {
  res.status(405).json({ error: "method_not_allowed", message: "This server is stateless; GET /mcp is not supported." });
});
app.delete("/mcp", mcpAuth, (_req, res) => {
  res.status(405).json({ error: "method_not_allowed", message: "This server is stateless; DELETE /mcp is not supported." });
});

app.get("/healthz", healthzAuth, (_req, res) => {
  const now = new Date();
  res.status(200).json({
    ok: true,
    server_started_at: SERVER_STARTED_AT.toISOString(),
    uptime_seconds: Math.round((now.getTime() - SERVER_STARTED_AT.getTime()) / 1000),
    now: now.toISOString(),
  });
});

app.listen(PORT, HOST, () => {
  console.log(`[molly-hub] listening on http://${HOST}:${PORT} (mcp: POST /mcp, health: GET /healthz, oauth: /authorize + /token)`);
});
