package com.hippo.ehviewer.jni

import java.nio.ByteBuffer

external fun releaseByteBuffer(buffer: ByteBuffer)

internal external fun openArchiveSession(fd: Int, size: Long, sortEntries: Boolean): Long
internal external fun closeArchiveSession(handle: Long)
internal external fun archiveSessionPageCount(handle: Long): Int
internal external fun archiveSessionNeedsPassword(handle: Long): Boolean
internal external fun archiveSessionProvidePassword(handle: Long, password: String): Boolean
internal external fun archiveSessionExtension(handle: Long, index: Int): String
internal external fun archiveSessionRead(handle: Long, index: Int): ByteBuffer?
internal external fun archiveSessionCopyTo(handle: Long, index: Int, fd: Int): Boolean
internal external fun beginZipWriter(fd: Int): Long
internal external fun appendZipEntry(handle: Long, fd: Int, name: String)
internal external fun closeZipWriter(handle: Long, commit: Boolean)
internal external fun trimArchiveCaches()
