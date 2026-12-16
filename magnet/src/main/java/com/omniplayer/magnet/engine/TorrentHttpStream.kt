package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kFileDataSource
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.BaseDataSource
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONObject

/** Loopback byte ranges read only through the existing verified-piece data source. */
class TorrentHttpStream(private val task: TorrentTask, private val target: TaskFile) : AutoCloseable {
    private val token = UUID.randomUUID().toString()
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    // Demuxers may request index ranges before playback bytes. Keep
    // independent readers for both requests while verified pieces arrive.
    private val workers = Executors.newFixedThreadPool(16)
    private class ActiveRequest(val generation: Long) {
        @Volatile var source: BaseDataSource? = null
    }
    private val clients = ConcurrentHashMap<Socket, ActiveRequest>()
    @Volatile private var closed = false
    @Volatile private var requests = 0
    @Volatile private var lastRequest = ""
    @Volatile private var lastRange = ""
    @Volatile private var response = ""
    @Volatile private var bytesSent = 0L
    private val readGeneration = TorrentReadGeneration()
    @Volatile private var cancelledBySeek = 0L
    @Volatile private var lastError = ""
    @Volatile private var lastDataSource: TorrentFileDataSource? = null
    private val resourcePath = "/$token/video.${MediaFormats.extension(target.path).ifBlank { "bin" }}"
    private val aviEdgePlayback = task.streaming &&
        MediaFormats.extension(target.path) in setOf("avi", "divx")
    val uri: Uri = Uri.parse("http://127.0.0.1:${server.localPort}$resourcePath")
    fun debugInfo() = JSONObject().put("httpRequests", requests).put("httpLastRequest", lastRequest)
        .put("httpLastRange", lastRange).put("httpResponse", response).put("httpBytesSent", bytesSent)
        .put("httpLastError", lastError).put("httpSeekGeneration", readGeneration.capture())
        .put("httpReadsCancelledBySeek", cancelledBySeek)
        .put("dataSource", lastDataSource?.debugInfo() ?: JSONObject())

    /** Release stale demuxer ranges before asking VLC to read at the new seek position. */
    fun cancelPendingReadsForSeek() {
        val currentGeneration = readGeneration.advance()
        clients.entries.toList().filter { it.value.generation != currentGeneration }.forEach { (socket, request) ->
            cancelledBySeek++
            runCatching { request.source?.close() }
            runCatching { socket.close() }
        }
    }
    init {
        Thread({
            while (!closed) runCatching {
                val socket = server.accept()
                val request = ActiveRequest(readGeneration.capture())
                clients[socket] = request
                if (readGeneration.isCurrent(request.generation)) workers.execute { serve(socket, request) }
                else {
                    clients.remove(socket)
                    socket.close()
                }
            }
        }, "torrent-loopback").apply { isDaemon = true; start() }
    }
    private fun serve(socket: Socket, requestState: ActiveRequest) {
        var source: BaseDataSource? = null
        try {
            if (!readGeneration.isCurrent(requestState.generation)) return
            socket.soTimeout = 15000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
            val request = reader.readLine()?.split(' ') ?: return
            requests++
            lastRequest = request.joinToString(" ")
            if (request.size < 2 || request[1].substringBefore('?') != resourcePath) {
                lastError = "Unexpected request path"
                return
            }
            var range: String? = null
            var headerCount = 0
            while (headerCount++ < 64) {
                val line = reader.readLine() ?: return
                if (line.startsWith("Range:", true)) range = line.substringAfter(':').trim()
                if (line.isEmpty()) break
            }
            lastRange = range.orEmpty()
            val size = target.size
            val values = range?.removePrefix("bytes=")?.substringBefore(',')?.split('-', limit = 2)
            val start = if (values?.getOrNull(0)?.isEmpty() == true) (size - (values.getOrNull(1)?.toLongOrNull() ?: size)).coerceAtLeast(0)
                else values?.getOrNull(0)?.toLongOrNull() ?: 0L
            val end = if (values?.getOrNull(0)?.isEmpty() == true) size - 1
                else (values?.getOrNull(1)?.toLongOrNull() ?: size - 1).coerceAtMost(size - 1)
            val output = socket.getOutputStream()
            // A tail request may contain the MP4 index needed before frame 1.
            // Serving it from verified pieces lets the decoder start as soon
            // as those pieces arrive; 416 falsely marks a valid range invalid.
            if (start !in 0 until size || end < start) {
                output.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nConnection: close\r\n\r\n".toByteArray()); return
            }
            val length = end - start + 1
            val status = if (range == null) "200 OK" else "206 Partial Content"
            response = status
            val headers = "HTTP/1.1 $status\r\nContent-Type: application/octet-stream\r\nAccept-Ranges: bytes\r\nContent-Length: $length\r\n" +
                (if (range != null) "Content-Range: bytes $start-$end/$size\r\n" else "") + "Connection: close\r\n\r\n"
            output.write(headers.toByteArray()); output.flush()
            if (request[0] == "HEAD") return
            source = Ed2kLink.parse(task.source)?.let { link ->
                Ed2kFileDataSource(link, java.io.File(task.folder, target.path), target.size)
            } ?: TorrentFileDataSource(
                { task.handle }, { task.engine?.cacheFlushGeneration ?: -1L }, task.nativeLock, task.pieceAvailabilitySignal,
                startupRangeEnd = { task.streamRangeEnd.takeIf { task.streaming && task.sequentialStartupActive } },
                startupRangeStart = { task.streamRangeStart.takeIf { task.streaming && task.sequentialStartupActive } },
                onOpenPosition = { offset, piece ->
                    task.recordReadPosition(offset, piece)
                    if (piece != task.lastSeekPiece) TorrentTasks.prioritizeReadPosition(task, offset)
                },
                onReadPosition = { offset, piece ->
                    task.recordReadPosition(offset, piece)
                    if (piece != task.lastSeekPiece) TorrentTasks.prioritizeReadPosition(task, offset)
                },
                onReadState = { offset, piece, block, safe, peers, stage ->
                    task.updateReadState(offset, piece, block, safe, peers, stage)
                },
                onReadTimeout = { piece, block -> TorrentTasks.recoverBlockedRead(task, piece, block) },
                isReadRequestCurrent = { !closed && readGeneration.isCurrent(requestState.generation) },
                startupPayloadRate = { task.payloadRate },
                fileIndex = { target.index },
                // AVI demuxers read the trailing idx1 index before frame 1. While
                // nothing is rendered yet, do not block forever on a tail piece
                // no peer advertises: let the demuxer skip the index and decode
                // the verified prefix (AVI edge playback).
                abandonUnavailableRead = { aviEdgePlayback && task.renderedFrameAt == 0L }
            )
            lastDataSource = source as? TorrentFileDataSource
            requestState.source = source
            if (!readGeneration.isCurrent(requestState.generation)) {
                source.close()
                socket.close()
                return
            }
            source.open(DataSpec.Builder().setUri(Uri.fromFile(java.io.File(task.folder, target.path))).setPosition(start).setLength(length).build())
            val buffer = ByteArray(256 * 1024)
            while (!closed) {
                val count = source.read(buffer, 0, buffer.size)
                if (count < 0) break
                output.write(buffer, 0, count)
                bytesSent += count
            }
        } catch (e: Exception) {
            // Decoder close/seek and task cancellation close the range connection.
            lastError = "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
        } finally {
            clients.remove(socket); runCatching { source?.close() }; runCatching { socket.close() }
        }
    }
    override fun close() {
        closed = true; runCatching { server.close() }
        clients.forEach { (socket, request) -> runCatching { socket.close() }; runCatching { request.source?.close() } }
        workers.shutdownNow()
    }
}
