package com.seven.sins.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.seven.sins.engine.AttachmentKind
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.engine.DirEntry
import com.seven.sins.engine.FilePreviewData
import com.seven.sins.runtime.RuntimePaths
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

class AttachmentManager(
    private val context: Context,
    private val paths: RuntimePaths
) {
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
                "txt", "log", "sh", "kt", "java", "py", "ts", "js", "c", "h", "cpp" -> "text/plain"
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

    fun importCameraFile(file: File): AttachmentMeta? {
        if (!file.isFile || file.length() <= 0L) return null
        paths.uploadsDir.mkdirs()
        val id = UUID.randomUUID().toString().take(8)
        val savedName = "${System.currentTimeMillis()}-$id-camera.jpg"
        val dest = File(paths.uploadsDir, savedName)
        file.copyTo(dest, overwrite = true)
        file.delete()
        return AttachmentMeta(
            id = id,
            name = "Camera Photo.jpg",
            savedName = savedName,
            path = dest.absolutePath,
            mimeType = "image/jpeg",
            size = dest.length(),
            kind = AttachmentKind.IMAGE
        )
    }

    fun importUri(uri: Uri): AttachmentMeta? {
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
            val savedName = "${System.currentTimeMillis()}-$id-$safe"
            paths.uploadsDir.mkdirs()
            val dest = File(paths.uploadsDir, savedName)

            cr.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, 65536)
                }
            } ?: return null

            AttachmentMeta(
                id = id,
                name = displayName,
                savedName = savedName,
                path = dest.absolutePath,
                mimeType = mime,
                size = dest.length(),
                kind = classifyKind(mime, displayName)
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun listDirectory(dirPath: String): Pair<List<DirEntry>, String?> {
        val dir = File(dirPath)
        if (!dir.isDirectory) return emptyList<DirEntry>() to null
        val children = dir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            ?.map { DirEntry(name = it.name, path = it.absolutePath, isDir = true) }
            ?: emptyList()
        val parent = dir.parentFile?.takeIf { it.canRead() }?.absolutePath
        return children to parent
    }

    fun getWorkspacePresets(): List<DirEntry> {
        val candidates = listOf(
            DirEntry("Home (~)", paths.homeDir.absolutePath),
            DirEntry("/sdcard", "/storage/emulated/0"),
            DirEntry("Download", "/storage/emulated/0/Download"),
            DirEntry("Projects", "/storage/emulated/0/Projects"),
            DirEntry("Workspace", "/storage/emulated/0/Workspace"),
            DirEntry("Documents", "/storage/emulated/0/Documents")
        )
        return candidates.filter { File(it.path).isDirectory }
    }

    fun formatDisplayPath(raw: String): String {
        val homeCanonical = paths.homeDir.absolutePath
        return when {
            raw == homeCanonical -> "~"
            raw.startsWith("$homeCanonical/") -> "~/${raw.removePrefix("$homeCanonical/")}"
            raw == "/data/data/com.termux/files/home" -> "~"
            raw.startsWith("/data/data/com.termux/files/home/") -> "~/${raw.removePrefix("/data/data/com.termux/files/home/")}"
            raw.matches(Regex("^/data/(?:data|user/\\d+)/com\\.seven\\.sins/app_hm$")) -> "~"
            raw.contains("/com.seven.sins/app_hm/") -> "~/" + raw.substringAfter("/com.seven.sins/app_hm/")
            raw == "/storage/emulated/0" -> "/sdcard"
            raw.startsWith("/storage/emulated/0/") -> "/sdcard/${raw.removePrefix("/storage/emulated/0/")}"
            else -> raw
        }
    }

    fun readFilePreview(path: String): FilePreviewData {
        val cleanPath = path.removePrefix("file://").substringBefore('#')
        val file = File(cleanPath)
        if (!file.exists()) {
            return FilePreviewData(
                path = cleanPath,
                name = file.name,
                kind = AttachmentKind.FILE,
                size = 0L,
                error = "File not found: $cleanPath"
            )
        }
        if (file.isDirectory) {
            return FilePreviewData(
                path = cleanPath,
                name = file.name,
                kind = AttachmentKind.FILE,
                size = 0L,
                error = "Path is a directory."
            )
        }
        val mime = guessMime(file.name)
        val kind = classifyKind(mime, file.name)
        if (kind == AttachmentKind.IMAGE || kind == AttachmentKind.VIDEO || kind == AttachmentKind.AUDIO) {
            return FilePreviewData(
                path = cleanPath,
                name = file.name,
                kind = kind,
                size = file.length()
            )
        }
        val maxBytes = 256 * 1024
        return try {
            val buf = ByteArray(maxBytes)
            val total = file.inputStream().use { ins ->
                var off = 0
                while (off < maxBytes) {
                    val n = ins.read(buf, off, maxBytes - off)
                    if (n <= 0) break
                    off += n
                }
                off
            }
            FilePreviewData(
                path = cleanPath,
                name = file.name,
                kind = kind,
                size = file.length(),
                content = String(buf, 0, total, Charsets.UTF_8),
                truncated = file.length() > maxBytes
            )
        } catch (t: Throwable) {
            FilePreviewData(
                path = cleanPath,
                name = file.name,
                kind = kind,
                size = file.length(),
                error = t.message ?: "Failed to read file"
            )
        }
    }

    fun clearUploadsCache(): Long {
        var freed = 0L
        paths.uploadsDir.listFiles()?.forEach { f ->
            if (f.isFile) {
                freed += f.length()
                f.delete()
            }
        }
        return freed
    }

    fun uploadsSizeBytes(): Long =
        paths.uploadsDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
}
