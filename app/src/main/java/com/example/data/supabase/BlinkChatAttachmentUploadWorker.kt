package com.example.data.supabase

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.blinkng.shared.BlinkChatAttachmentKind
import com.blinkng.shared.BlinkChatImageQuality
import com.blinkng.shared.BlinkChatPhotoAlbum
import com.example.data.local.OfflineContentStore
import java.io.File
import java.io.IOException
import java.util.UUID

/** Durable WorkManager sender for non-image chat attachments. */
class BlinkChatAttachmentUploadWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val messageId = inputData.getString("messageId") ?: return Result.failure()
        val ownerId = inputData.getString("ownerId") ?: return Result.failure()
        val partner = inputData.getString("partner") ?: return Result.failure()
        val kindName = inputData.getString("kind") ?: return Result.failure()
        val filename = inputData.getString("filename") ?: return Result.failure()
        val durationMs = inputData.getLong("durationMs", 0L)
        val caption = inputData.getString("caption").orEmpty()
        val albumId = inputData.getString("albumId").orEmpty()
        val outbox = File(applicationContext.filesDir, "blink-chat-attachment-outbox")
        val file = File(outbox, filename)
        if (!runCatching { outbox.canonicalPath == file.parentFile?.canonicalPath }.getOrDefault(false) ||
            !filename.startsWith("$messageId.") || !file.isFile) return Result.failure()
        val kind = runCatching { BlinkChatAttachmentKind.valueOf(kindName) }.getOrNull()
            ?: return Result.failure()
        if (kind == BlinkChatAttachmentKind.IMAGE) return Result.failure()

        val service = com.example.data.supabase.SupabaseService()
        if (!service.restoreSession()) {
            return if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf("error" to "Sign in again to send this attachment."))
        }
        val token = SupabaseService.accessToken()
            ?: return if (runAttemptCount < 3) Result.retry()
                else Result.failure(workDataOf("error" to "Sign in again to send this attachment."))
        val actualUser = runCatching {
            val payload = token.split('.').getOrNull(1) ?: return@runCatching ""
            val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            org.json.JSONObject(String(decoded, Charsets.UTF_8)).optString("sub")
        }.getOrNull()
        if (actualUser != ownerId || service.getCurrentUserId() != ownerId) return Result.failure()

        val album = if (albumId.isNotBlank()) runCatching {
            BlinkChatPhotoAlbum.of(albumId, inputData.getInt("albumPosition", 0),
                inputData.getInt("albumSize", 1))
        }.getOrDefault(BlinkChatPhotoAlbum.single()) else BlinkChatPhotoAlbum.single()

        val store = OfflineContentStore(applicationContext)
        if (store.cachedOwnerUsername().isBlank()) return Result.retry()
        val result = MessageMediaService.sendAttachment(
            applicationContext, partner, Uri.fromFile(file), kind, durationMs,
            UUID.fromString(messageId).toString(),
            onUploadProgress = { percent -> setProgressAsync(workDataOf("progress" to percent)) },
            caption = caption,
            imageQuality = BlinkChatImageQuality.STANDARD,
            album = album,
            shouldCancel = { isStopped }
        )
        return result.fold(
            onSuccess = { remote ->
                val persisted = runCatching {
                    store.acknowledgeOutboxMessage("temp_attachment_$messageId", partner, remote)
                }.isSuccess
                if (!persisted) return@fold Result.retry()
                file.delete()
                File(outbox, "$messageId.pending").delete()
                Result.success(workDataOf("serverMessageId" to remote.id))
            },
            onFailure = { failure ->
                if (isStopped) return@fold Result.failure()
                val networkFailure = generateSequence(failure) { it.cause }.any { it is IOException }
                val statusRetry = Regex("""\b(408|425|429|500|502|503|504)\b""")
                    .containsMatchIn(failure.message.orEmpty())
                if (networkFailure || statusRetry) Result.retry()
                else Result.failure(workDataOf("error" to "Attachment could not be sent."))
            }
        )
    }
}
