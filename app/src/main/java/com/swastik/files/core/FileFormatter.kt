package com.swastik.files.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure JVM formatting, extension classification, and MIME helpers.
 */
object FileFormatter {
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v")
    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr")
    private val DOC_EXTS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv",
        "json", "xml", "log", "rtf", "odt", "ods", "html", "yml", "yaml",
    )
    private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
    private val APK_EXTS = setOf("apk", "apks", "xapk")
    private val TEXT_PREVIEW_EXTS = setOf(
        "txt", "md", "log", "json", "xml", "csv", "yml", "yaml", "kt", "java",
        "py", "ts", "tsx", "js", "jsx", "html", "css", "ini", "conf", "cfg",
        "properties", "gradle", "kts", "sh", "sql",
    )

    fun extensionOf(fileName: String): String {
        val clean = fileName.trim()
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot == clean.length - 1) return ""
        return clean.substring(dot + 1).lowercase(Locale.US)
    }

    fun classifyCategory(fileName: String, isDirectory: Boolean = false): FileCategory {
        if (isDirectory) return FileCategory.OTHER
        val ext = extensionOf(fileName)
        return when {
            ext in IMAGE_EXTS -> FileCategory.IMAGES
            ext in VIDEO_EXTS -> FileCategory.VIDEOS
            ext in AUDIO_EXTS -> FileCategory.AUDIO
            ext in DOC_EXTS -> FileCategory.DOCUMENTS
            ext in ARCHIVE_EXTS -> FileCategory.ARCHIVES
            ext in APK_EXTS -> FileCategory.APKS
            else -> FileCategory.OTHER
        }
    }

    fun isTextPreviewable(fileName: String): Boolean = extensionOf(fileName) in TEXT_PREVIEW_EXTS

    fun isImageFile(fileName: String): Boolean = extensionOf(fileName) in IMAGE_EXTS

    fun isZipFile(fileName: String): Boolean = extensionOf(fileName) == "zip"

    fun mimeTypeFor(fileName: String): String {
        return when (extensionOf(fileName)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heic"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "txt", "log", "md", "csv", "kt", "java", "py", "ts", "js", "sh" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "html" -> "text/html"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            else -> "*/*"
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = maxOf(0L, bytes)
        if (safe < 1024L) return "$safe B"
        val kb = safe / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatTimestamp(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diff = nowMs - timestampMs
        if (diff in 0L until 60_000L) return "Just now"
        if (diff in 60_000L until 3_600_000L) {
            return "${(diff / 60_000L).coerceAtLeast(1L)}m ago"
        }
        val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val date = Date(timestampMs)
        return when (dayFmt.format(date)) {
            dayFmt.format(Date(nowMs)) -> SimpleDateFormat("h:mm a", Locale.US).format(date)
            dayFmt.format(Date(nowMs - 86_400_000L)) -> "Yesterday"
            else -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(date)
        }
    }
}
