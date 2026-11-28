package com.swastik.files.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileFormatterTest {
    @Test
    fun classifiesCategoriesAndPreviewFormats() {
        assertEquals(FileCategory.IMAGES, FileFormatter.classifyCategory("PHOTO.JPG"))
        assertEquals(FileCategory.VIDEOS, FileFormatter.classifyCategory("clip.mp4"))
        assertEquals(FileCategory.AUDIO, FileFormatter.classifyCategory("note.m4a"))
        assertEquals(FileCategory.DOCUMENTS, FileFormatter.classifyCategory("invoice.pdf"))
        assertEquals(FileCategory.ARCHIVES, FileFormatter.classifyCategory("backup.zip"))
        assertEquals(FileCategory.APKS, FileFormatter.classifyCategory("dialer.apk"))
        assertEquals(FileCategory.OTHER, FileFormatter.classifyCategory("Download", isDirectory = true))

        assertTrue(FileFormatter.isImageFile("pic.webp"))
        assertTrue(FileFormatter.isTextPreviewable("MainActivity.kt"))
        assertTrue(FileFormatter.isZipFile("bundle.ZIP"))
        assertFalse(FileFormatter.isTextPreviewable("movie.mp4"))
        assertEquals("application/pdf", FileFormatter.mimeTypeFor("doc.pdf"))
    }

    @Test
    fun formatsByteSizesHumanReadably() {
        assertEquals("512 B", FileFormatter.formatBytes(512))
        assertEquals("1.5 KB", FileFormatter.formatBytes(1536))
        assertEquals("2.0 MB", FileFormatter.formatBytes(2L * 1024 * 1024))
        assertEquals("1.50 GB", FileFormatter.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }
}
