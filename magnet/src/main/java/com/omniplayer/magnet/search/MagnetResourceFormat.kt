package com.omniplayer.magnet

import com.omniplayer.core.MediaFormats
import com.omniplayer.magnet.model.TaskFile

fun detectResourceFormat(name: String, magnet: String): String {
    val dn = runCatching {
        Regex("(?:[?&])dn=([^&]+)", RegexOption.IGNORE_CASE).find(magnet)?.groupValues?.get(1)
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }.orEmpty()
    }.getOrDefault("")
    val source = "$name $dn"
    val extensions = (MediaFormats.extensions + setOf(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "pdf", "srt", "ass", "ssa", "vtt",
        "mp3", "flac", "wav", "aac", "m4a", "doc", "docx", "xls", "xlsx", "ppt", "pptx"
    )).sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
    val extension = Regex("(?i)\\.($extensions)(?=$|[^A-Za-z0-9])")
        .find(source)?.groupValues?.get(1)?.lowercase() ?: return ""
    return when {
        extension in MediaFormats.extensions -> ".$extension".uppercase()
        extension in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso") ->
            ".$extension".uppercase() + "（压缩包/镜像）"
        extension in setOf("srt", "ass", "ssa", "vtt") -> ".$extension".uppercase() + "（字幕）"
        extension in setOf("mp3", "flac", "wav", "aac", "m4a") -> ".$extension".uppercase() + "（音频）"
        extension == "pdf" || extension in setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx") ->
            ".$extension".uppercase() + "（文档）"
        else -> ".$extension".uppercase() + "（可下载）"
    }
}

fun torrentResourceFormat(files: List<TaskFile>, magnet: String): String {
    val primary = files.filter { MediaFormats.isVideo(it.path) }.maxByOrNull { it.size }
        ?: files.maxByOrNull { it.size }
    return primary?.let { detectResourceFormat(it.path, magnet) }.orEmpty()
}
