import type { IncomingMessage } from "node:http";
import { createMiddleware } from "hono/factory";
import { resolveOwnApiKeyUser } from "../services/auth.ts";
import type { AppEnv } from "./requestUser.ts";

const APP_API_PREFIX = "/app-api/";
const appApiRequests = new WeakSet<IncomingMessage>();

/**
 * Serves /app-api/* as /api/* for the Android app. A sign-in proxy can let this prefix through
 * without its own login because every request must carry the user's own API key, and proxy
 * user headers and the local network bypass are ignored, as they are for Connect.
 */
export function routeAppApi(incoming: IncomingMessage) {
  if (!incoming.url?.startsWith(APP_API_PREFIX)) return;
  incoming.url = `/api/${incoming.url.slice(APP_API_PREFIX.length)}`;
  appApiRequests.add(incoming);
}

export const appApi = createMiddleware<AppEnv>(async (c, next) => {
  if (!appApiRequests.has(c.env.incoming)) return next();
  c.set("viaConnect", true);
  if (!resolveOwnApiKeyUser(c.req.header("x-api-key") || "")) {
    return c.json({ error: "Unauthorized", message: "Send your Aurral API key in X-Api-Key" }, 401);
  }
  return next();
});
