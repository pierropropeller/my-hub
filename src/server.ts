import express from "express";
import { z } from "zod";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/streamableHttp.js";
import { createBearerAuthMiddleware } from "./auth.js";

const HUB_TOKEN = process.env.HUB_TOKEN;
if (!HUB_TOKEN) {
  console.error(
    "[molly-hub] FATAL: HUB_TOKEN env var is not set. Refusing to start " +
      "rather than run without auth. Set it before launching (see README)."
  );
  process.exit(1);
}

const PORT = Number(process.env.PORT ?? 8787);
// Bind to loopback only: the public HTTPS surface is cloudflared, not this
// process listening on the phone's network interface directly.
const HOST = process.env.HOST ?? "127.0.0.1";

const SERVER_STARTED_AT = new Date();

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
      return {
        content: [{ type: "text" as const, text: JSON.stringify(payload) }],
        structuredContent: payload,
      };
    }
  );

  return server;
}

const app = express();
app.use(express.json());

const bearerAuth = createBearerAuthMiddleware(HUB_TOKEN);
app.use(bearerAuth);

// Stateless JSON MCP endpoint: a fresh McpServer + transport per request,
// no session state kept between calls.
app.post("/mcp", async (req, res) => {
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
app.get("/mcp", (_req, res) => {
  res.status(405).json({ error: "method_not_allowed", message: "This server is stateless; GET /mcp is not supported." });
});
app.delete("/mcp", (_req, res) => {
  res.status(405).json({ error: "method_not_allowed", message: "This server is stateless; DELETE /mcp is not supported." });
});

// Local liveness probe used by the on-device status-notify script (bearer
// auth still required — see .gitignore / README: "no token, no answer, no
// exceptions" applies to every route, not just /mcp).
app.get("/healthz", (_req, res) => {
  const now = new Date();
  res.status(200).json({
    ok: true,
    server_started_at: SERVER_STARTED_AT.toISOString(),
    uptime_seconds: Math.round((now.getTime() - SERVER_STARTED_AT.getTime()) / 1000),
    now: now.toISOString(),
  });
});

app.listen(PORT, HOST, () => {
  console.log(`[molly-hub] listening on http://${HOST}:${PORT} (mcp: POST /mcp, health: GET /healthz)`);
});
