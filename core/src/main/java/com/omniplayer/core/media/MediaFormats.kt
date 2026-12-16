package com.omniplayer.core
/** Container recognition is separate from whether an individual codec can decode. */
object MediaFormats {
    val extensions = setOf("mp4", "m4v", "mkv", "webm", "avi", "mov", "qt", "ts", "mts", "m2ts", "m2t", "mpeg", "mpg", "mpe", "vob", "flv", "f4v", "wmv", "asf", "rm", "rmvb", "ogv", "ogg", "3gp", "3g2", "divx", "mxf", "mpv", "h264", "264", "h265", "265", "hevc")
    // Keep the modern, commonly hardware-accelerated containers on Media3 first.
    // The player falls back to LibVLC/FFmpeg after a decoder or renderer error,
    // regardless of container: MP4/MKV can also carry codecs the device lacks.
    private val softwareContainers = setOf("avi", "divx", "wmv", "asf", "rm", "rmvb", "flv", "f4v", "mpeg", "mpg", "mpe", "vob", "ogv", "ogg", "mxf", "h265", "265", "hevc", "qt")
    fun extension(path: String) = path.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
    fun isVideo(path: String) = extension(path) in extensions
    /** Video resources are playable only after the video output exposes a real frame size. */
    fun hasRenderableTracks(path: String, videoHeight: Int, audioTrackCount: Int): Boolean =
        if (isVideo(path)) videoHeight > 0 else audioTrackCount > 0
    fun useSoftware(path: String) = extension(path) in softwareContainers
    fun shouldRetryWithSoftware(path: String) = isVideo(path) && !useSoftware(path)

    /**
     * True when the file carries audio that no MediaCodec on this device can decode
     * (typically AC3/E-AC3/DTS/TrueHD inside MP4/MKV). Media3 would then render the
     * video silently without reporting any error, while the container's default path
     * (LibVLC/FFmpeg) plays the same file with sound. Detect it up front so playback
     * does not start in a permanently mute state once the download completed.
     */
    fun hasAudioTrackWithoutPlatformDecoder(file: java.io.File): Boolean = runCatching {
        val extractor = android.media.MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val codecs = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("audio/")) continue
                if (codecs.findDecoderForFormat(format) == null) return@runCatching true
            }
            false
        } finally {
            extractor.release()
        }
    }.getOrDefault(false)
}
