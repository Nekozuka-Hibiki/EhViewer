package com.hippo.ehviewer.local

import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZipFdReaderTest {
    @Test
    fun ignoresFakeEocdSignatureInsideArchiveComment() {
        val file = Files.createTempFile("zip-fd-reader-comment", ".zip").toFile()
        try {
            // The fake signature near the end satisfies the old "comment fits" check
            // but its declared comment length does not reach EOF, so it must be skipped.
            val comment = "PK\u0005\u0006" + "x".repeat(16) + "\u0004\u0000" + "y".repeat(8)
            ZipOutputStream(FileOutputStream(file)).use { zip ->
                zip.setComment(comment)
                zip.putNextEntry(ZipEntry("01.jpg"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val reader = ZipFdReader(channel, channel.size())
                assertEquals(listOf("01.jpg"), reader.entries().map { it.name })
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsStoredDeflatedAndMetadataEntries() {
        val storedBytes = "cover-bytes".toByteArray()
        val deflatedBytes = ByteArray(200_000) { (it * 31 % 251).toByte() }
        val metadata = """{"title":"meta"}"""
        val file = Files.createTempFile("zip-fd-reader", ".zip").toFile()
        try {
            ZipOutputStream(FileOutputStream(file)).use { zip ->
                zip.putNextEntry(ZipEntry("images/"))
                zip.closeEntry()
                zip.putNextEntry(
                    ZipEntry("images/10.jpg").apply {
                        method = ZipEntry.STORED
                        size = storedBytes.size.toLong()
                        compressedSize = size
                        crc = CRC32().apply { update(storedBytes) }.value
                    },
                )
                zip.write(storedBytes)
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("images/02.png").apply { method = ZipEntry.DEFLATED })
                zip.write(deflatedBytes)
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("metadata.json").apply { method = ZipEntry.DEFLATED })
                zip.write(metadata.toByteArray())
                zip.closeEntry()
            }
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val reader = ZipFdReader(channel, channel.size())
                val entries = reader.entries()
                assertEquals(listOf("images/", "images/10.jpg", "images/02.png", "metadata.json"), entries.map { it.name })
                assertArrayEquals(storedBytes, reader.read(entries[1], 1024))
                assertNull(reader.read(entries[1], storedBytes.size - 1))
                assertArrayEquals(deflatedBytes, reader.read(entries[2], deflatedBytes.size))
                assertNull(reader.read(entries[2], 16))
                assertEquals(metadata, reader.read(entries[3], 1024)?.toString(Charsets.UTF_8))
                assertNull(reader.read(entries[0], 1024))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsMultiChunkIncompressibleAndHighlyCompressibleDeflatedEntries() {
        val rng = Random(42L)
        val incompressible = ByteArray(150_000).also { rng.nextBytes(it) }
        val zeros = ByteArray(200_000)
        val file = Files.createTempFile("zip-fd-reader-chunks", ".zip").toFile()
        try {
            ZipOutputStream(FileOutputStream(file)).use { zip ->
                zip.putNextEntry(ZipEntry("incompressible.jpg").apply { method = ZipEntry.DEFLATED })
                zip.write(incompressible)
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("zeros.png").apply { method = ZipEntry.DEFLATED })
                zip.write(zeros)
                zip.closeEntry()
            }
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val reader = ZipFdReader(channel, channel.size())
                val entries = reader.entries()
                assertArrayEquals(incompressible, reader.read(entries[0], incompressible.size))
                assertArrayEquals(zeros, reader.read(entries[1], zeros.size))
                assertNull(reader.read(entries[1], zeros.size - 1))
            }
        } finally {
            file.delete()
        }
    }
}
