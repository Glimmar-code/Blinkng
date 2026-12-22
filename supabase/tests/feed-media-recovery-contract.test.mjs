import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const read = (relative) => readFile(new URL(relative, import.meta.url), "utf8");
const [application, postCard, viewModel] = await Promise.all([
  read("../../app/src/main/java/com/example/BlinkApplication.kt"),
  read("../../app/src/main/java/com/example/ui/components/PostCard.kt"),
  read("../../app/src/main/java/com/example/viewmodel/BlinkViewModel.kt"),
]);

test("Data Saver optimizes public images without rejecting uncached mobile requests", () => {
  assert.match(application, /render\/image\/public/);
  assert.match(application, /setQueryParameter\("width", "720"\)/);
  assert.match(application, /setQueryParameter\("format", "webp"\)/);
  assert.match(application, /chain\.proceed\(request\)/);
  assert.doesNotMatch(application, /data saver blocked an uncached image/);
});

test("feed images recover on network return and use bounded retry backoff", () => {
  assert.match(postCard, /registerDefaultNetworkCallback/);
  assert.match(postCard, /override fun onAvailable/);
  assert.match(postCard, /transientRetryCount < 2/);
  assert.match(postCard, /delay\(900L \* \(transientRetryCount \+ 1\)\)/);
  assert.match(postCard, /Image unavailable · Tap to retry/);
});

test("Android local profile cache stores and restores verification expiry and tier", () => {
  assert.match(viewModel, /KEY_VERIFICATION_TIER/);
  assert.match(viewModel, /KEY_VERIFICATION_EXPIRY/);
  assert.match(viewModel, /getLong\(KEY_VERIFICATION_EXPIRY, 0L\)/);
  assert.match(viewModel, /putLong\(KEY_VERIFICATION_EXPIRY, profile\.verificationExpiresAtMillis/);
  assert.match(viewModel, /putString\(KEY_VERIFICATION_TIER, profile\.verificationTier\)/);
});
