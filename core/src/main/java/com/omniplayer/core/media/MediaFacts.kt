package com.omniplayer.core
import android.content.Context
import android.media.MediaMetadataRetriever
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Save observed media headers, never infer duration or resolution from torrent size. */
object MediaFacts {
    /** Extract Matroska Duration from a byte prefix read through verified torrent blocks. */
    fun probeMatroskaHeader(bytes: ByteArray): Pair<Long, Int> = runCatching {
        data class Element(val id: Long, val payloadStart: Int, val payloadEnd: Int)
        fun vint(offset: Int, id: Boolean): Pair<Long, Int>? {
            if (offset !in bytes.indices) return null
            val first = bytes[offset].toInt() and 0xFF
            if (first == 0) return null
            var marker = 0x80
            var width = 1
            while (first and marker == 0 && width <= 8) { marker = marker ushr 1; width++ }
            if (width > 8 || offset + width > bytes.size) return null
            var value = if (id) first.toLong() else (first and (marker - 1)).toLong()
            for (index in 1 until width) value = (value shl 8) or (bytes[offset + index].toLong() and 0xFF)
            return value to width
        }
        fun element(offset: Int, limit: Int): Element? {
            val id = vint(offset, id = true) ?: return null
            val size = vint(offset + id.second, id = false) ?: return null
            val start = offset + id.second + size.second
            val unknownSize = size.first == (1L shl (7 * size.second)) - 1L
            val end = if (unknownSize) limit else (start.toLong() + size.first).coerceAtMost(limit.toLong()).toInt()
            if (start > end) return null
            return Element(id.first, start, end)
        }
        fun infoDuration(info: Element): Long {
            var scale = 1_000_000L
            var durationTicks: Double? = null
            var offset = info.payloadStart
            while (offset < info.payloadEnd) {
                val child = element(offset, info.payloadEnd) ?: break
                val length = child.payloadEnd - child.payloadStart
                when (child.id) {
                    0x2AD7B1L -> if (length in 1..8) {
                        scale = (child.payloadStart until child.payloadEnd).fold(0L) { result, index ->
                            (result shl 8) or (bytes[index].toLong() and 0xFF)
                        }
                    }
                    0x4489L -> durationTicks = when (length) {
                        4 -> java.nio.ByteBuffer.wrap(bytes, child.payloadStart, 4).order(ByteOrder.BIG_ENDIAN).float.toDouble()
                        8 -> java.nio.ByteBuffer.wrap(bytes, child.payloadStart, 8).order(ByteOrder.BIG_ENDIAN).double
                        else -> null
                    }
                }
                if (child.payloadEnd <= offset) break
                offset = child.payloadEnd
            }
            return durationTicks?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { (it * scale / 1_000_000.0).toLong() }?.takeIf { it in 1..604_800_000L } ?: 0L
        }
        var duration = 0L
        var offset = 0
        while (offset < bytes.size && duration == 0L) {
            val top = element(offset, bytes.size) ?: break
            if (top.id == 0x18538067L) {
                var childOffset = top.payloadStart
                while (childOffset < top.payloadEnd) {
                    val child = element(childOffset, top.payloadEnd) ?: break
                    if (child.id == 0x1549A966L) {
                        duration = infoDuration(child)
                        break
                    }
                    if (child.payloadEnd <= childOffset) break
                    childOffset = child.payloadEnd
                }
            }
            if (top.payloadEnd <= offset) break
            offset = top.payloadEnd
        }
        duration to 0
    }.getOrDefault(0L to 0)

    /** Probe completed local files off the UI thread when a decoder delays track metadata. */
    fun probeLocalFile(file: File): Pair<Long, Int> = runCatching {
        val retrieved = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                duration to height
            } finally { retriever.release() }
        }.getOrDefault(0L to 0)
        if (file.extension.equals("avi", true)) {
            val avi = probeAviHeader(file)
            maxOf(retrieved.first, avi.first) to maxOf(retrieved.second, avi.second)
        } else retrieved
    }.getOrDefault(0L to 0)

    /** Probe RIFF AVI duration/dimensions from a piece-verified partial file header. */
    fun probeAviHeader(file: File): Pair<Long, Int> = runCatching {
        // RIFF AVI stores duration and dimensions in the fixed 56-byte `avih`
        // main header. Read only the first 2 MiB; this metadata is near file start.
        val header = ByteArray(minOf(file.length(), 2L * 1024 * 1024).toInt())
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) break
                offset += count
            }
        }
        fun findFourCc(code: String): Int {
            val bytes = code.toByteArray(Charsets.US_ASCII)
            return (0..header.size - bytes.size).firstOrNull { index -> bytes.indices.all { header[index + it] == bytes[it] } } ?: -1
        }
        val marker = findFourCc("avih")
        if (marker < 0 || marker + 8 + 40 > header.size) return@runCatching 0L to 0
        val data = ByteBuffer.wrap(header, marker + 8, header.size - marker - 8).slice().order(ByteOrder.LITTLE_ENDIAN)
        val microsPerFrame = data.getInt(0).toLong() and 0xFFFF_FFFFL
        val frames = data.getInt(16).toLong() and 0xFFFF_FFFFL
        val height = data.getInt(36).let { kotlin.math.abs(it) }
        val durationMs = if (microsPerFrame > 0 && frames > 0) microsPerFrame * frames / 1000L else 0L
        durationMs to height
    }.getOrDefault(0L to 0)

    fun read(c: Context,source: String): Pair<Long,Int> = runCatching {
        val row=JSONObject(SettingsStore.prefs(c).getString("media-facts","{}")).optJSONObject(source)
        (row?.optLong("duration") ?: 0L) to (row?.optInt("height") ?: 0)
    }.getOrDefault(0L to 0)
    @Synchronized fun save(c: Context,source: String,duration: Long,height: Int) {
        if(duration<=0 && height<=0)return
        val old=read(c,source);val value=(duration.takeIf { it>0 } ?: old.first) to (height.takeIf { it>0 } ?: old.second)
        if(old==value)return
        val all=runCatching { JSONObject(SettingsStore.prefs(c).getString("media-facts","{}")) }.getOrDefault(JSONObject())
        all.put(source,JSONObject().put("duration",value.first).put("height",value.second).put("time",System.currentTimeMillis()))
        if(all.length()>200) all.keys().asSequence().minByOrNull { all.getJSONObject(it).optLong("time") }?.let { all.remove(it) }
        SettingsStore.prefs(c).edit().putString("media-facts",all.toString()).apply()
    }
}
