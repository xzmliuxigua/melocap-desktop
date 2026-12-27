package com.liverec.desktop.player

import java.io.File
import java.util.Locale

sealed interface MediaInput {
    val displayName: String
    val isRemote: Boolean
    val isLive: Boolean

    data class LocalFile(val file: File) : MediaInput {
        override val displayName: String get() = file.name
        override val isRemote: Boolean get() = false
        override val isLive: Boolean get() = false
    }

    data class RemoteSingle(
        val url: String,
        override val displayName: String = "",
        override val isLive: Boolean = false,
        val headers: Map<String, String> = emptyMap(),
        val isRtmp: Boolean = false,
    ) : MediaInput {
        override val isRemote: Boolean get() = true
    }

    data class RemoteDash(
        val videoUrl: String,
        val audioUrl: String,
        override val displayName: String = "",
    ) : MediaInput {
        override val isRemote: Boolean get() = true
        override val isLive: Boolean get() = false
    }
}

fun MediaInput.videoLocation(): String = when (this) {
    is MediaInput.LocalFile -> file.absolutePath
    is MediaInput.RemoteSingle -> url
    is MediaInput.RemoteDash -> videoUrl
}

/** 输入音频解码器的地址；是否有音轨以 [MediaProbe] 为准。 */
fun MediaInput.audioLocation(): String? = when (this) {
    is MediaInput.RemoteDash -> audioUrl
    else -> videoLocation()
}

private val audioExtensions = setOf("aac", "aif", "aiff", "alac", "ape", "flac", "m4a", "m4b", "mp3", "oga", "opus", "wav", "wma")

/** 仅供探测前显示；文件扩展名不决定实际音视频轨。 */
val MediaInput.isAudioOnlyHint: Boolean
    get() {
        val extension = when (this) {
            is MediaInput.LocalFile -> file.extension
            is MediaInput.RemoteSingle -> url.substringBefore('?').substringBefore('#')
                .substringAfterLast('/').substringAfterLast('.', "")
            is MediaInput.RemoteDash -> return false
        }
        return extension.lowercase(Locale.ROOT) in audioExtensions
    }

internal val MediaInput.playbackName: String get() = displayName.ifBlank { "远程媒体" }

/** 网络与 seek 参数均作用于紧随其后的输入，不泄露 URL 到日志。 */
internal fun MediaInput.decoderInputOptions(location: String, startMillis: Long): List<String> = buildList {
    if (isRemote) {
        val lowerLoc = location.lowercase(Locale.ROOT)
        val isRtmpLocation = (this@decoderInputOptions is MediaInput.RemoteSingle && isRtmp) ||
            lowerLoc.startsWith("rtmp://") ||
            lowerLoc.startsWith("rtmps://") ||
            lowerLoc.startsWith("rtmpt://") ||
            lowerLoc.startsWith("rtmpe://")
        if (!isRtmpLocation) {
            addAll(listOf("-rw_timeout", "10000000"))
            val isHttp = lowerLoc.startsWith("http://") || lowerLoc.startsWith("https://")
            if (this@decoderInputOptions is MediaInput.RemoteSingle && isHttp) {
                if (headers.isNotEmpty()) {
                    val headerLines = buildString {
                        headers.forEach { (rawKey, rawVal) ->
                            val k = rawKey.replace("\r", "").replace("\n", "").trim()
                            val v = rawVal.replace("\r", "").replace("\n", "").trim()
                            if (k.isNotEmpty() && v.isNotEmpty()) {
                                append(k).append(": ").append(v).append("\r\n")
                            }
                        }
                    }
                    if (headerLines.isNotEmpty()) {
                        addAll(listOf("-headers", headerLines))
                    }
                }
                val isLoopback = lowerLoc.startsWith("http://127.0.0.1:") || lowerLoc.startsWith("http://localhost:")
                if (!isLoopback) {
                    addAll(listOf("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "2"))
                }
            }
        }
    }
    if (!isLive && startMillis > 0L) {
        addAll(listOf("-ss", "%.3f".format(Locale.ROOT, startMillis / 1000.0)))
    }
}
