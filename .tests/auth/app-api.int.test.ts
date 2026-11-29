import assert from "node:assert/strict";
import { test, beforeAll, afterAll } from "vite-plus/test";
import {
  cleanupIsolatedState,
  resetDatabase,
  setupIsolatedBackend,
  startServerProcess,
} from "../helpers/backendTestHarness.ts";

const [isolatedState, { db }, { dbOps, userOps }, { hashPassword }] = await setupIsolatedBackend(
  "app-api",
  () => import("../../backend/config/db-sqlite.ts"),
  () => import("../../backend/db/helpers/index.ts"),
  () => import("../../backend/services/passwordHash.ts"),
);

let aurral: Awaited<ReturnType<typeof startServerProcess>>;

async function me(path: string, headers: Record<string, string>) {
  const response = await fetch(`http://127.0.0.1:${aurral.port}${path}/auth/me`, { headers });
  const body = response.ok ? ((await response.json()) as { user: { username: string } }) : null;
  return { status: response.status, username: body?.user.username };
}

beforeAll(async () => {
  resetDatabase(db);
  dbOps.updateSettings({ integrations: {}, onboardingComplete: true });
  userOps.createUser("admin", hashPassword("password123"), "admin");
  userOps.createUser("alice", hashPassword("password123"), "user");
  userOps.setApiKey(userOps.getUserByUsername("alice")!.id, "alice-key");
  aurral = await startServerProcess({
    extraEnv: { AUTH_PROXY_ENABLED: "true", AUTH_PROXY_HEADER: "remote-user" },
  });
});

afterAll(async () => {
  await aurral?.stop();
  await cleanupIsolatedState(isolatedState);
});

test("/app-api needs the user's own API key and ignores proxy user headers", async () => {
  const spoofed = { "Remote-User": "admin" };
  assert.deepEqual(await me("/api", spoofed), { status: 200, username: "admin" });
  assert.equal((await me("/app-api", spoofed)).status, 401);
  assert.equal((await me("/app-api", { "X-Api-Key": "wrong" })).status, 401);
  assert.deepEqual(await me("/app-api", { ...spoofed, "X-Api-Key": "alice-key" }), {
    status: 200,
    username: "alice",
  });
});
