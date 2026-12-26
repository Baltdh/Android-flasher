package com.pocketflasher.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageFilesTest {
    @Test
    fun digestsKnownVectors() {
        val abc = ImageFiles.digest(ByteArrayInputStream("abc".toByteArray()))
        assertEquals(3L, abc.bytes)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", abc.sha256)

        val empty = ImageFiles.digest(ByteArrayInputStream(ByteArray(0)))
        assertEquals(0L, empty.bytes)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", empty.sha256)
    }

    @Test
    fun copiesEveryByteAndReportsProgress() {
        val data = ByteArray(3 * 1024 * 1024 + 17) { (it * 31).toByte() }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val result = ImageFiles.digest(ByteArrayInputStream(data), output) { progress += it }
        assertArrayEquals(data, output.toByteArray())
        assertEquals(data.size.toLong(), result.bytes)
        assertEquals(data.size.toLong(), progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test
    fun stopsWhenCancelled() {
        val output = ByteArrayOutputStream()
        val data = ByteArray(4 * 1024 * 1024)
        assertThrows(CancellationException::class.java) {
            ImageFiles.digest(ByteArrayInputStream(data), output, { output.size() > 0 })
        }
        assertEquals(1024 * 1024, output.size())
    }

    @Test
    fun formatsSizes() {
        assertEquals("desconhecido", ImageFiles.formatSize(-1))
        assertEquals("1023 B", ImageFiles.formatSize(1023))
        assertEquals("1,50 KB", ImageFiles.formatSize(1536))
        assertEquals("4,00 GB", ImageFiles.formatSize(4L * 1024 * 1024 * 1024))
    }

    @Test
    fun recognizesImageKinds() {
        assertEquals(ImageKind.DISK_IMAGE, ImageKind.fromName("ArkOS.IMG"))
        assertEquals(ImageKind.COMPRESSED, ImageKind.fromName("ArkOS.img.xz"))
        assertEquals(ImageKind.UNKNOWN, ImageKind.fromName("foto.jpg"))
        assertEquals(ImageKind.UNKNOWN, ImageKind.fromName("img"))
    }
}
