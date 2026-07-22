import { timingSafeEqual } from "node:crypto";
import type { Request, Response, NextFunction } from "express";

export function constantTimeEquals(a: string, b: string): boolean {
  const bufA = Buffer.from(a, "utf8");
  const bufB = Buffer.from(b, "utf8");
  return bufA.length === bufB.length && timingSafeEqual(bufA, bufB);
}

export interface BearerAuthOptions {
  /** Returns true if the token is currently valid. */
  isValidToken: (token: string) => boolean;
  /**
   * Included in a WWW-Authenticate header on 401s so OAuth-aware clients
   * (claude.ai) can discover how to actually get a token, per RFC 9728.
   */
  resourceMetadataUrl?: string;
}

/**
 * Generic bearer-auth middleware: fails closed on any missing/malformed
 * header, delegates the actual "is this token good" question to the caller
 * so the same shape can guard a static shared secret (/healthz) or a
 * dynamically issued OAuth access token (/mcp).
 */
export function createBearerAuthMiddleware(options: BearerAuthOptions) {
  const { isValidToken, resourceMetadataUrl } = options;

  return function bearerAuth(req: Request, res: Response, next: NextFunction) {
    const header = req.header("authorization") ?? "";
    const [scheme, token] = header.split(" ");

    const unauthorized = (message: string) => {
      if (resourceMetadataUrl) {
        res.setHeader(
          "WWW-Authenticate",
          `Bearer error="invalid_token", resource_metadata="${resourceMetadataUrl}"`
        );
      }
      res.status(401).json({ error: "unauthorized", message });
    };

    if (scheme !== "Bearer" || !token) {
      unauthorized("Missing or malformed Authorization: Bearer <token> header.");
      return;
    }

    if (!isValidToken(token)) {
      unauthorized("Invalid or expired token.");
      return;
    }

    next();
  };
}
