package com.example.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.example.data.model.MediaAttachment
import com.example.data.model.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class ExtractedKeyframe(
    val timestampSec: Long,
    val base64Jpeg: String,
)

object MediaProcessor {

    suspend fun importUriToPrivateStorage(context: Context, uri: Uri): MediaAttachment? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                var displayName = "attachment_${System.currentTimeMillis()}"
                var sizeBytes = 0L

                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (cursor.moveToFirst()) {
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let {
                                displayName = it
                            }
                        }
                        if (sizeIdx >= 0) {
                            sizeBytes = cursor.getLong(sizeIdx)
                        }
                    }
                }

                val mimeType = resolver.getType(uri)
                    ?: guessMimeTypeFromName(displayName)
                    ?: "application/octet-stream"

                val kind = when {
                    mimeType.startsWith("video/") -> MediaKind.VIDEO
                    mimeType.startsWith("image/") -> MediaKind.IMAGE
                    else -> MediaKind.DOCUMENT
                }
                val dir = File(context.filesDir, "attachments").apply { mkdirs() }
                val defaultExt = when (kind) {
                    MediaKind.VIDEO -> "mp4"
                    MediaKind.IMAGE -> "jpg"
                    MediaKind.DOCUMENT -> "txt"
                }
                val safeExt = displayName.substringAfterLast('.', defaultExt)
                val id = UUID.randomUUID().toString()
                val destFile = File(dir, "${id}.$safeExt")

                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: return@runCatching null

                if (sizeBytes <= 0L) {
                    sizeBytes = destFile.length()
                }

                val durationMs = if (kind == MediaKind.VIDEO) {
                    readVideoDurationMs(destFile.absolutePath)
                } else {
                    0L
                }

                MediaAttachment(
                    id = id,
                    localPath = destFile.absolutePath,
                    displayName = displayName,
                    mimeType = mimeType,
                    kind = kind,
                    sizeBytes = sizeBytes,
                    durationMs = durationMs,
                )
            }.getOrNull()
        }

    suspend fun readDocumentText(path: String, maxChars: Int = 60_000): String =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = File(path)
                if (!file.exists()) return@runCatching "[File missing]"
                val bytes = file.inputStream().use { input ->
                    val cap = (maxChars * 2).coerceAtMost(256 * 1024)
                    val buf = ByteArray(cap)
                    val read = input.read(buf)
                    if (read <= 0) ByteArray(0) else buf.copyOf(read)
                }
                val text = bytes.toString(Charsets.UTF_8)
                if (text.length > maxChars) {
                    text.take(maxChars) + "\n... [truncated]"
                } else {
                    text
                }
            }.getOrElse { "[Could not read file]" }
        }

    private fun guessMimeTypeFromName(name: String): String? {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "3gp" -> "video/3gpp"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            "txt", "md", "kt", "kts", "java", "py", "js", "ts", "json", "xml", "yml", "yaml", "csv", "log", "html", "css", "sh" -> "text/plain"
            else -> null
        }
    }

    private fun readVideoDurationMs(path: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun loadVideoThumbnailBitmap(path: String): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            val raw = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
            raw?.let { scaleDownBitmap(it, 480) }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun encodeImageToBase64(path: String, maxDimension: Int = 1536): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

                var sampleSize = 1
                var w = bounds.outWidth
                var h = bounds.outHeight
                while (w / 2 >= maxDimension || h / 2 >= maxDimension) {
                    sampleSize *= 2
                    w /= 2
                    h /= 2
                }

                val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val decoded = BitmapFactory.decodeFile(path, opts) ?: return@runCatching null
                val scaled = scaleDownBitmap(decoded, maxDimension)
                if (scaled !== decoded) decoded.recycle()

                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                scaled.recycle()
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
        }

    suspend fun extractVideoKeyframesBase64(
        path: String,
        maxFrames: Int = 6,
        maxDimension: Int = 1024,
    ): List<ExtractedKeyframe> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        val results = mutableListOf<ExtractedKeyframe>()
        try {
            retriever.setDataSource(path)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val frameCount = when {
                durationMs <= 3_000L -> 2
                durationMs <= 15_000L -> 4
                else -> maxFrames
            }
            for (i in 0 until frameCount) {
                val timeUs = if (durationMs <= 0L) {
                    i * 1_000_000L
                } else {
                    val ratio = if (frameCount == 1) 0.0 else i.toDouble() / (frameCount - 1).toDouble()
                    (durationMs * ratio * 1000.0).toLong().coerceAtLeast(0L)
                }
                val bmp = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: continue
                val scaled = scaleDownBitmap(bmp, maxDimension)
                if (scaled !== bmp) bmp.recycle()
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                scaled.recycle()
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                results.add(ExtractedKeyframe(timestampSec = timeUs / 1_000_000L, base64Jpeg = b64))
            }
        } catch (_: Throwable) {
            // Return whatever frames succeeded
        } finally {
            runCatching { retriever.release() }
        }
        results
    }

    private fun scaleDownBitmap(src: Bitmap, maxDimension: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= maxDimension) return src
        val ratio = maxDimension.toFloat() / maxSide.toFloat()
        val newW = (src.width * ratio).toInt().coerceAtLeast(1)
        val newH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        return "%.1f MB".format(mb)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "%d:%02d".format(min, sec)
    }
}
