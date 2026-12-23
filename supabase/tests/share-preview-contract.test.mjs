import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const source = await readFile(
  new URL("../functions/share-preview/index.ts", import.meta.url),
  "utf8",
);

test("reel previews prefer their own poster/thumbnail and never the author avatar", () => {
  assert.match(source, /videoThumbnailUrl/);
  assert.match(source, /video_thumbnail_url/);
  assert.match(source, /thumbnailUrl/);
  assert.match(source, /posterUrl/);
  assert.match(source, /explicitVideoThumbnail/);
  assert.match(source, /const contentImage = type === "reel"/);
  assert.doesNotMatch(
    source,
    /image:\s*String\(images\[0\]\s*\|\|\s*author\.avatarUrl/,
  );
});

test("missing public media gets a BLINK branded preview asset", () => {
  assert.match(source, /brandFallbackImageUrl/);
  assert.match(source, /brandedFallbackSvg/);
  assert.match(source, /format: "brand-image"/);
  assert.match(source, /Content-Type": "image\/svg\+xml/);
  assert.match(source, /og:image:alt/);
});

test("preview URLs reject non-HTTPS and credential-bearing media URLs", () => {
  assert.match(source, /parsed\.protocol === "https:"/);
  assert.match(source, /!parsed\.username && !parsed\.password/);
});
