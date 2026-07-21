import { timingSafeEqual } from "node:crypto";
import type { Request, Response, NextFunction } from "express";

/**
 * Reads the expected token once at startup. The process refuses to boot
 * without HUB_TOKEN set (see server.ts) — this module never falls back to
 * "no auth" if the env var is missing.
 */
export function createBearerAuthMiddleware(expectedToken: string) {
  const expected = Buffer.from(expectedToken, "utf8");

  return function bearerAuth(req: Request, res: Response, next: NextFunction) {
    const header = req.header("authorization") ?? "";
    const [scheme, token] = header.split(" ");

    if (scheme !== "Bearer" || !token) {
      res.status(401).json({ error: "unauthorized", message: "Missing or malformed Authorization: Bearer <token> header." });
      return;
    }

    const provided = Buffer.from(token, "utf8");
    const matches = provided.length === expected.length && timingSafeEqual(provided, expected);

    if (!matches) {
      res.status(401).json({ error: "unauthorized", message: "Invalid token." });
      return;
    }

    next();
  };
}
