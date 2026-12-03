import assert from "node:assert/strict";
import fs from "node:fs/promises";
import { test, afterAll } from "vite-plus/test";
import { cleanupIsolatedState, setupIsolatedBackend } from "../helpers/backendTestHarness.ts";
import { signedInAs } from "../helpers/honoApp.ts";
import { testUser } from "../helpers/userFixtures.ts";

const [state, store, { resolveDownloadRoot }, { default: health }] = await setupIsolatedBackend(
  "health-status",
  () => import("../../backend/services/libraryMediaStore.ts"),
  () => import("../../backend/services/downloadPaths.ts"),
  () => import("../../backend/routes/health.ts"),
);
afterAll(() => cleanupIsolatedState(state));

const status = async (user: ReturnType<typeof testUser> | undefined) => {
  const response = await signedInAs(user).route("/", health).request("/health/status");
  const body: unknown = await response.json();
  return { code: response.status, body };
};

test("status needs a signed-in user", async () => {
  assert.equal((await status(undefined)).code, 401);
});

test("status counts playable Library items and flags a missing Library folder", async () => {
  const artist = store.upsertLibraryArtist({ identityKey: "status:artist", name: "Status Artist" });
  const album = store.upsertLibraryAlbum({
    identityKey: "status:album",
    artistId: artist.id,
    title: "Status Album",
  });
  for (const [index, available] of [true, true, false].entries()) {
    const track = store.upsertLibraryTrack({ identityKey: `status:${index}`, title: `T${index}` });
    store.linkLibraryAlbumTrack({ albumId: album.id, trackId: track.id });
    store.upsertLibraryMediaFile({
      trackId: track.id,
      albumId: album.id,
      source: "aurral",
      path: `/status/${index}.flac`,
      available,
    });
  }
  const folder = resolveDownloadRoot();
  await fs.mkdir(folder, { recursive: true });

  const healthy = await status(testUser(1));
  assert.equal(healthy.code, 200);
  assert.partialDeepStrictEqual(healthy.body, {
    status: "ok",
    checks: { database: "ok", libraryFolder: "ok" },
    library: { artists: 1, albums: 1, tracks: 2 },
  });

  await fs.rm(folder, { recursive: true });
  const unmounted = await status(testUser(1));
  assert.partialDeepStrictEqual(unmounted.body, {
    status: "degraded",
    checks: { libraryFolder: "fail" },
  });
});
