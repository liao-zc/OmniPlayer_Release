package com.omniplayer.magnet.protocol.ed2k

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Serves only complete eD2k parts, whose hashes the protocol engine has verified. */
class Ed2kFileDataSource(
    private val link: Ed2kLink,
    private val filePath: File,
    private val fileSize: Long
) : BaseDataSource(false) {
    private var input: RandomAccessFile? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    @Volatile private var closed = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val requestedPosition = dataSpec.position.coerceIn(0L, fileSize)
        val requestedLength = if (dataSpec.length == C.LENGTH_UNSET.toLong()) fileSize - requestedPosition
            else dataSpec.length.coerceAtMost(fileSize - requestedPosition)
        if (requestedLength < 0L) throw IOException("播放位置超出文件范围")
        position = requestedPosition
        remaining = requestedLength
        input = awaitFile(filePath)
        transferStarted(dataSpec)
        return remaining
    }

    private fun awaitFile(path: File): RandomAccessFile {
        while (!closed && !path.isFile) Thread.sleep(200)
        if (closed) throw IOException("电驴读取已取消")
        return RandomAccessFile(path, "r")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val end = position + minOf(length.toLong(), remaining) - 1L
        while (!closed && !Ed2kDownloadBackend.isRangeReady(link, position, end)) Thread.sleep(200)
        if (closed) throw IOException("电驴读取已取消")
        val count = input?.read(buffer, offset, minOf(length.toLong(), remaining).toInt()) ?: -1
        if (count <= 0) throw IOException("电驴校验分块尚未写入磁盘")
        bytesTransferred(count)
        position += count
        remaining -= count
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closed = true
        runCatching { input?.close() }
        input = null
        uri = null
        transferEnded()
    }
}
