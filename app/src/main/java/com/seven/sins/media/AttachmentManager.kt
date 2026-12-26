package com.seven.sins.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.seven.sins.engine.AttachmentKind
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

data class StagedLocalFile(
    val file: File,
    val displayName: String,
    val mimeType: String,
    val kind: AttachmentKind
)

class AttachmentManager(private val context: Context) {
    private val stagingDir = File(context.cacheDir, "staged_uploads")

    companion object {
        fun formatBytes(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }

        fun classifyKind(mime: String, name: String): AttachmentKind {
            val lower = mime.lowercase(Locale.US)
            val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
            return when {
                lower.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg") -> AttachmentKind.IMAGE
                lower.startsWith("video/") || ext in setOf("mp4", "mov", "webm", "mkv", "avi", "3gp") -> AttachmentKind.VIDEO
                lower.startsWith("audio/") || ext in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus") -> AttachmentKind.AUDIO
                lower == "application/pdf" || ext == "pdf" -> AttachmentKind.PDF
                else -> AttachmentKind.FILE
            }
        }

        fun guessMime(name: String): String {
            return when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "mp4" -> "video/mp4"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "mkv" -> "video/x-matroska"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "m4a" -> "audio/mp4"
                "ogg" -> "audio/ogg"
                "pdf" -> "application/pdf"
                "json" -> "application/json"
                "md" -> "text/markdown"
                "txt", "log", "sh", "kt", "java", "py", "rs", "ts", "js", "c", "h", "cpp" -> "text/plain"
                else -> "application/octet-stream"
            }
        }
    }

    fun createCameraCaptureUri(): Pair<Uri, File> {
        val camDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(camDir, "photo_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return uri to file
    }

    fun stageUri(uri: Uri): StagedLocalFile? {
        var dest: File? = null
        return try {
            val cr = context.contentResolver
            var displayName = "attachment"
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = c.getString(idx) ?: displayName
                }
            }
            val mime = cr.getType(uri) ?: guessMime(displayName)
            val safe = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80).ifBlank { "file" }
            val id = UUID.randomUUID().toString().take(8)
            stagingDir.mkdirs()
            dest = File(stagingDir, "${System.currentTimeMillis()}-$id-$safe")
            cr.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, 65536)
                }
            } ?: run {
                dest.delete()
                return null
            }
            StagedLocalFile(
                file = dest,
                displayName = displayName,
                mimeType = mime,
                kind = classifyKind(mime, displayName)
            )
        } catch (_: Throwable) {
            dest?.delete()
            null
        }
    }

    fun formatDisplayPath(raw: String): String = when {
        raw == "/mnt/android" -> "Android"
        raw.startsWith("/mnt/android/") -> "Android/${raw.removePrefix("/mnt/android/")}"
        raw == "/storage/emulated/0" -> "/sdcard"
        raw.startsWith("/storage/emulated/0/") -> "/sdcard/${raw.removePrefix("/storage/emulated/0/")}"
        raw == "/data/data/com.seven.sins/app_hm" -> "~/workspace"
        raw.startsWith("/data/data/com.seven.sins/app_hm/") -> "~/workspace/${raw.removePrefix("/data/data/com.seven.sins/app_hm/")}"
        raw == "/root" -> "~"
        raw.startsWith("/root/") -> "~/${raw.removePrefix("/root/")}"
        else -> raw
    }
}
