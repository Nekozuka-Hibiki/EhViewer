package com.hippo.ehviewer.local

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Inflater

/**
 * Reads a ZIP archive through a seekable [FileChannel] (an existing SAF file
 * descriptor) so only the central directory and requested entries are read.
 * Java's [java.util.zip.ZipFile] cannot take a file descriptor and opening
 * /proc/self/fd on SAF files fails on newer Android versions, which forced the
 * slow streaming fallback that decompressed entire archives just to count pages.
 */
internal class ZipFdReader(
    private val channel: FileChannel,
    private val fileSize: Long,
) {
    data class Entry(
        val name: String,
        val flags: Int,
        val method: Int,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long,
    ) {
        val isDirectory: Boolean get() = name.endsWith("/")
    }

    private var centralDirectory: List<Entry>? = null

    private companion object {
        const val MAX_CENTRAL_DIRECTORY_BYTES = 64 * 1024 * 1024
        const val MAX_ENTRIES = 200_000
    }

    fun entries(): List<Entry> = centralDirectory ?: readCentralDirectory().also { centralDirectory = it }

    fun read(entry: Entry, limit: Int): ByteArray? {
        if (limit <= 0 || entry.isDirectory || entry.flags and 1 != 0) return null
        if (entry.uncompressedSize >= 0 && entry.uncompressedSize > limit.toLong()) return null
        val header = readBytes(entry.localHeaderOffset, 30)
        if (u32(header, 0) != 0x04034b50L) throw IOException("Invalid local header")
        val dataOffset = entry.localHeaderOffset + 30 + u16(header, 26) + u16(header, 28)
        return when (entry.method) {
            0 -> {
                if (entry.compressedSize < 0 || entry.compressedSize > limit.toLong()) return null
                val bytes = readBytes(dataOffset, entry.compressedSize.toInt())
                if (entry.uncompressedSize >= 0 && bytes.size.toLong() != entry.uncompressedSize) return null
                bytes
            }
            8 -> inflate(dataOffset, entry.compressedSize, entry.uncompressedSize, limit)
            else -> null
        }
    }

    private fun readCentralDirectory(): List<Entry> {
        if (fileSize < 22) throw IOException("Archive too small")
        val tailLength = minOf(fileSize, 65557L).toInt()
        val tailStart = fileSize - tailLength
        val tail = readBytes(tailStart, tailLength)
        var eocdIndex = -1
        for (i in tailLength - 22 downTo 0) {
            if (u32(tail, i) == 0x06054b50L && i + 22 + u16(tail, i + 20) == tailLength) {
                eocdIndex = i
                break
            }
        }
        if (eocdIndex < 0) throw IOException("End of central directory not found")
        val eocdOffset = tailStart + eocdIndex
        var count = u16(tail, eocdIndex + 10).toLong()
        var cdSize = u32(tail, eocdIndex + 12)
        var cdOffset = u32(tail, eocdIndex + 16)
        if (count == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            val locatorOffset = eocdOffset - 20
            if (locatorOffset < 0) throw IOException("ZIP64 locator missing")
            val locator = readBytes(locatorOffset, 20)
            if (u32(locator, 0) != 0x07064b50L) throw IOException("ZIP64 locator missing")
            val zip64 = readBytes(u64(locator, 8), 56)
            if (u32(zip64, 0) != 0x06064b50L) throw IOException("ZIP64 EOCD missing")
            count = u64(zip64, 32)
            cdSize = u64(zip64, 40)
            cdOffset = u64(zip64, 48)
        }
        if (count < 0 || count > MAX_ENTRIES) throw IOException("Invalid central directory entry count")
        if (cdSize < 0 || cdSize > MAX_CENTRAL_DIRECTORY_BYTES || cdOffset < 0 || cdOffset > fileSize - cdSize) {
            throw IOException("Invalid central directory")
        }
        val cd = readBytes(cdOffset, cdSize.toInt())
        val result = ArrayList<Entry>(count.coerceAtMost(65536L).toInt())
        var pos = 0
        repeat(count.toInt()) {
            if (pos + 46 > cd.size || u32(cd, pos) != 0x02014b50L) throw IOException("Invalid central directory entry")
            val flags = u16(cd, pos + 8)
            val method = u16(cd, pos + 10)
            var compressedSize = u32(cd, pos + 20)
            var uncompressedSize = u32(cd, pos + 24)
            val nameLength = u16(cd, pos + 28)
            val extraLength = u16(cd, pos + 30)
            val commentLength = u16(cd, pos + 32)
            var localHeaderOffset = u32(cd, pos + 42)
            val nameEnd = pos + 46 + nameLength
            val extraEnd = nameEnd + extraLength
            if (extraEnd + commentLength > cd.size) throw IOException("Truncated central directory")
            val name = String(cd, pos + 46, nameLength, Charsets.UTF_8)
            if (compressedSize == 0xFFFFFFFFL || uncompressedSize == 0xFFFFFFFFL || localHeaderOffset == 0xFFFFFFFFL) {
                var extraPos = nameEnd
                while (extraPos + 4 <= extraEnd) {
                    val headerId = u16(cd, extraPos)
                    val dataSize = u16(cd, extraPos + 2)
                    extraPos += 4
                    if (extraPos + dataSize > extraEnd) break
                    if (headerId == 0x0001) {
                        var fieldPos = extraPos
                        if (uncompressedSize == 0xFFFFFFFFL && fieldPos + 8 <= extraPos + dataSize) {
                            uncompressedSize = u64(cd, fieldPos)
                            fieldPos += 8
                        }
                        if (compressedSize == 0xFFFFFFFFL && fieldPos + 8 <= extraPos + dataSize) {
                            compressedSize = u64(cd, fieldPos)
                            fieldPos += 8
                        }
                        if (localHeaderOffset == 0xFFFFFFFFL && fieldPos + 8 <= extraPos + dataSize) {
                            localHeaderOffset = u64(cd, fieldPos)
                        }
                    }
                    extraPos += dataSize
                }
            }
            result.add(Entry(name, flags, method, compressedSize, uncompressedSize, localHeaderOffset))
            pos = extraEnd + commentLength
        }
        return result
    }

    private fun inflate(dataOffset: Long, compressedSize: Long, expectedSize: Long, limit: Int): ByteArray? {
        if (compressedSize < 0) return null
        val inflater = Inflater(true)
        try {
            val out = ByteArrayOutputStream()
            val inputBuffer = ByteArray(64 * 1024)
            val outputBuffer = ByteArray(64 * 1024)
            val maxAllowed = limit.toLong() + 1L
            var position = dataOffset
            var remaining = compressedSize
            while (!inflater.finished()) {
                if (inflater.needsDictionary()) return null
                if (inflater.needsInput()) {
                    if (remaining <= 0) return null
                    val toRead = minOf(remaining, inputBuffer.size.toLong()).toInt()
                    readFully(ByteBuffer.wrap(inputBuffer, 0, toRead), position)
                    position += toRead
                    remaining -= toRead
                    inflater.setInput(inputBuffer, 0, toRead)
                    continue
                }
                val room = minOf(outputBuffer.size.toLong(), maxAllowed - out.size().toLong()).toInt()
                if (room <= 0) return null
                val produced = inflater.inflate(outputBuffer, 0, room)
                if (produced > 0) {
                    out.write(outputBuffer, 0, produced)
                    if (out.size() > limit) return null
                } else if (inflater.needsInput()) {
                    continue
                } else if (inflater.needsDictionary() || !inflater.finished()) {
                    return null
                }
            }
            if (!inflater.finished()) return null
            if (expectedSize >= 0 && out.size().toLong() != expectedSize) return null
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun readBytes(position: Long, length: Int): ByteArray {
        if (length < 0 || position < 0 || position > fileSize - length) throw IOException("Unexpected end of archive")
        val bytes = ByteArray(length)
        readFully(ByteBuffer.wrap(bytes), position)
        return bytes
    }

    private fun readFully(buffer: ByteBuffer, position: Long) {
        var pos = position
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, pos)
            if (read < 0) throw IOException("Unexpected end of archive")
            if (read == 0) throw IOException("Archive read stalled")
            pos += read
        }
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Long =
        u16(bytes, offset).toLong() or (u16(bytes, offset + 2).toLong() shl 16)

    private fun u64(bytes: ByteArray, offset: Int): Long =
        u32(bytes, offset) or (u32(bytes, offset + 4) shl 32)
}
