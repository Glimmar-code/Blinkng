import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const read = (relative) => readFile(new URL(relative, import.meta.url), "utf8");
const [imageWorker, attachmentWorker, mediaService, viewModel] = await Promise.all([
  read("../../app/src/main/java/com/example/data/supabase/BlinkChatImageUploadWorker.kt"),
  read("../../app/src/main/java/com/example/data/supabase/BlinkChatAttachmentUploadWorker.kt"),
  read("../../app/src/main/java/com/example/data/supabase/MessageMediaService.kt"),
  read("../../app/src/main/java/com/example/viewmodel/BlinkViewModel.kt"),
]);

test("image worker retries transient HTTP statuses with a real word-boundary pattern", () => {
  assert.match(imageWorker, /Regex\("""\\b\(408\|425\|429\|500\|502\|503\|504\)\\b"""\)/);
  assert.match(attachmentWorker, /Regex\("\\\\b\(408\|425\|429\|500\|502\|503\|504\)\\\\b"\)/);
});

test("upload service retains HTTP status so WorkManager can classify transient errors", () => {
  assert.match(mediaService, /HTTP /);
  assert.match(mediaService, /response\.code/);
  assert.match(imageWorker, /recoverableStatus/);
  assert.match(attachmentWorker, /statusRetry/);
});

test("cached private signed URLs are re-signed from validated message-media object paths", () => {
  assert.match(mediaService, /signedObjectPathFromUrl/);
  assert.match(mediaService, /startsWith\(prefix\)/);
  assert.match(mediaService, /signedUrl\(objectPath\) \?: reference/);
  assert.match(mediaService, /imagePreviewUrl = resolve\(message\.imagePreviewUrl\)/);
  assert.match(mediaService, /PRIVATE_BUCKET = "message-media"/);
});

test("legacy attachment entry points delegate to the durable WorkManager outbox", () => {
  assert.match(viewModel, /fun sendAttachmentMessage\(partnerUsername: String, uri: Uri, kind: String\)[\s\S]*?sendAttachmentMessage\(partnerUsername, uri, attachmentKind\)/);
  assert.match(viewModel, /private fun retryAttachmentMessage[\s\S]*?dispatchAttachment\(partnerUsername\.trim\(\)\.removePrefix\("@"/);
  assert.doesNotMatch(viewModel, /MessageMediaService\.sendAttachmentMessage/);
});
