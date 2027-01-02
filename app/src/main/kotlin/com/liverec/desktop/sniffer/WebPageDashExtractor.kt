package com.liverec.desktop.sniffer

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal data class StructuredMediaResult(
    val resources: List<CapturedResource>,
    val knownDashUrls: Set<String> = emptySet(),
    val hasDashMetadata: Boolean = false,
)

internal object WebPageDashExtractor {
    const val MAX_PLAYLIST_BYTES = 512 * 1024
    val qualityOrder = compareByDescending<CapturedResource> { it.qualityHeight }.thenByDescending { it.bandwidth }
    private val titleSuffix = Regex("""[_-]\s*(?:哔哩哔哩|bilibili).*$""", RegexOption.IGNORE_CASE)
    private val biliQualities = mapOf(
        127 to ("8K" to 4320), 126 to ("杜比视界" to 2160), 125 to ("HDR" to 2160), 120 to ("4K" to 2160),
        116 to ("1080P60" to 1080), 112 to ("1080P+" to 1080), 80 to ("1080P" to 1080), 74 to ("720P60" to 720),
        64 to ("720P" to 720), 32 to ("480P" to 480), 16 to ("360P" to 360), 6 to ("240P" to 240),
    )
    private val hlsAttribute = Regex("""(?:^|,)\s*([A-Z0-9-]+)\s*=\s*("[^"]*"|[^,]*)""", RegexOption.IGNORE_CASE)
    private val pixelsLabel = Regex("""(?i)(\d{3,4})p\b""")

    val DOM_MEDIA_EXTRACT_JS: String = """
        (function () {
          'use strict';

          function normUrl(raw) {
            try {
              if (raw == null) return '';
              var s = String(raw).trim();
              if (!s) return '';
              var low = s.toLowerCase();
              if (low.indexOf('data:') === 0 || low.indexOf('blob:') === 0 || low.indexOf('javascript:') === 0) return '';
              var href = new URL(s, location.href).href;
              return /^https?:\/\//i.test(href) ? href : '';
            } catch (_) { return ''; }
          }

          var urls = [];

          function pushUrl(u) {
            if (!u) return;
            if (urls.length >= 150) return;
            if (urls.indexOf(u) >= 0) return;
            urls.push(u);
          }

          var mediaNodes = document.querySelectorAll('video, audio, source');
          for (var mi = 0; mi < mediaNodes.length; mi++) {
            var m = mediaNodes[mi];
            pushUrl(normUrl(m.currentSrc));
            pushUrl(normUrl(m.src));
            pushUrl(normUrl(m.getAttribute('src')));
            pushUrl(normUrl(m.getAttribute('poster')));
          }

          var imgNodes = document.querySelectorAll('img');
          for (var ii = 0; ii < imgNodes.length; ii++) {
            var img = imgNodes[ii];
            if (img.naturalWidth > 0 && img.naturalHeight > 0 &&
                ((img.naturalWidth < 48 && img.naturalHeight < 48) || img.naturalWidth <= 2 || img.naturalHeight <= 2)) continue;
            var bestImg = (img.naturalWidth >= 48 || img.naturalHeight >= 48)
              ? (normUrl(img.getAttribute('data-original')) || normUrl(img.currentSrc) || normUrl(img.getAttribute('data-src')) || normUrl(img.src))
              : (normUrl(img.getAttribute('data-original')) || normUrl(img.getAttribute('data-src')) || normUrl(img.currentSrc) || normUrl(img.src));
            pushUrl(bestImg);
          }

          var linkNodes = document.querySelectorAll('a[href]');
          var extRe = /\.(mp4|webm|mov|mkv|mp3|m4a|flac|wav|pdf|zip|rar|7z|docx|xlsx|pptx)${'$'}/i;
          for (var li = 0; li < linkNodes.length; li++) {
            var a = linkNodes[li];
            var rawHref = a.getAttribute('href');
            if (!rawHref) continue;
            var matchesExt = false;
            try {
              var p = new URL(rawHref, location.href).pathname;
              matchesExt = extRe.test(p);
            } catch (_) { matchesExt = false; }
            if (a.hasAttribute('download') || matchesExt) {
              pushUrl(normUrl(rawHref));
            }
          }

          var cleanTitle = (document.title || '').replace(/(?:[_-]\s*(?:哔哩哔哩|bilibili).*${'$'})/i, '').trim().slice(0, 60);

          // Only transfer media metadata, not the entire reactive application state.
          var bili = null;
          try {
            var pi = window.__playinfo__;
            var root = pi && (pi.data || pi.result || pi);
            var info = root && (root.video_info || root.videoInfo || root);
            if (info) bili = {data: {dash: info.dash, durl: info.durl, quality: info.quality, timelength: info.timelength}};
          } catch (_) { /* Some pages have throwing player-state getters. */ }
          var xhs = [];
          try {
            var map = window.__INITIAL_STATE__?.note?.noteDetailMap || {};
            for (var entry of Object.values(map)) {
              var stream = entry?.note?.video?.media?.stream;
              if (stream) xhs.push({h264: stream.h264, h265: stream.h265, av1: stream.av1});
            }
          } catch (_) { /* The note may have changed during navigation. */ }
          return {href: location.href, title: cleanTitle, urls: urls, bilibiliPlayInfo: bili, xiaohongshuStreams: xhs};
        })();
    """.trimIndent()

    private class Page(val href: String, title: String, val ua: String) {
        private val prefix = SnifferClassifier.sanitizeFilename(title.replace(titleSuffix, "")).take(56).ifBlank { "web_media" }

        fun resource(
            url: String, kind: SnifferResourceKind, badge: String, ext: String, label: String, mime: String,
            size: Long = -1L, height: Int = 0, codec: String? = null, bandwidth: Long = 0L, audioUrl: String? = null,
        ): CapturedResource {
            val base = SnifferClassifier.guardSafeBaseName("${prefix}_${SnifferClassifier.sanitizeFilename(label).take(32)}")
            return CapturedResource(
                id = UUID.randomUUID().toString(), url = url, host = url.toHttpUrlOrNull()?.host.orEmpty(), kind = kind,
                formatBadge = badge.take(32), extension = ext, contentType = mime, contentLength = size,
                suggestedFilename = "$base.${if (kind == SnifferResourceKind.LIVE) "mp4" else ext}",
                referer = WebPageSnifferUtils.safeFallbackReferer(href, url), userAgent = ua.ifBlank { null },
                qualityHeight = height, codecLabel = codec, bandwidth = bandwidth, companionAudioUrl = audioUrl,
            )
        }
    }

    private fun objects(value: Any?): List<JSONObject> = when (value) {
        is JSONObject -> listOf(value)
        is JSONArray -> (0 until value.length()).mapNotNull(value::optJSONObject)
        else -> emptyList()
    }

    private fun resolved(raw: String?, base: String): String? {
        val text = raw?.takeUnless { it.isBlank() || it.any(Char::isISOControl) }?.trim() ?: return null
        val url = base.toHttpUrlOrNull()?.resolve(text) ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return url.newBuilder().fragment(null).build().toString()
    }

    private fun JSONObject.urls(base: String, vararg keys: String): List<String> = buildList {
        for (key in keys) when (val field = opt(key)) {
            is String -> resolved(field, base)?.let(::add)
            is JSONArray -> for (i in 0 until field.length()) resolved(field.opt(i) as? String, base)?.let(::add)
        }
    }.distinct()

    private fun codecLabel(raw: String, id: Int = 0): String? {
        val codec = raw.lowercase()
        return when {
            "av01" in codec || "av1" in codec || id == 13 -> "AV1"
            listOf("hevc", "hev1", "hvc1", "h265", "h.265").any { it in codec } || id == 12 -> "HEVC"
            listOf("avc", "h264", "h.264").any { it in codec } || id == 7 -> "AVC"
            else -> null
        }
    }

    private fun JSONObject.height(): Int {
        val w = optInt("width")
        val h = optInt("height")
        return if (w > 0 && h > 0) minOf(w, h) else maxOf(0, w, h)
    }

    fun parseStructuredMedia(valueObj: JSONObject, fallbackPageUrl: String, browserUserAgent: String): StructuredMediaResult {
        val page = Page(WebPageSnifferUtils.validateWebPageUrl(valueObj.optString("href")) ?: fallbackPageUrl,
            valueObj.optString("title"), browserUserAgent)
        val bili = valueObj.optJSONObject("bilibiliPlayInfo")?.let { parseBili(it, page) } ?: StructuredMediaResult(emptyList())
        val resources = bili.resources + xhsStreams(objects(valueObj.opt("xiaohongshuStreams")), page)
        if (!valueObj.has("dashStreams") && !valueObj.has("directStreams")) {
            return bili.copy(resources = resources.sortedWith(qualityOrder).distinctBy { it.url })
        }
        // Old snapshots lack per-track ownership; never trust an unrelated URL in the old flat suppression list.
        val legacy = parseLegacyMedia(valueObj, page.href, browserUserAgent)
        val legacyUrls = legacy.resources.flatMapTo(mutableSetOf()) { listOfNotNull(it.url, it.companionAudioUrl) }
        return StructuredMediaResult((resources + legacy.resources).sortedWith(qualityOrder).distinctBy { it.url },
            bili.knownDashUrls + legacy.knownDashUrls.intersect(legacyUrls), bili.hasDashMetadata || legacyUrls.isNotEmpty())
    }

    private class Track(val obj: JSONObject, val url: String, val candidates: List<String>) {
        val bandwidth = obj.optLong("bandwidth").coerceAtLeast(0L)
        val quality = biliQualities[obj.optInt("id")]
        val height = obj.height().takeIf { it > 0 } ?: quality?.second ?: 0
    }

    private fun tracks(value: Any?, base: String): List<Track> = objects(value).mapNotNull { obj ->
        val backups = obj.urls(base, "backupUrl", "backup_url")
        val urls = (obj.urls(base, "baseUrl", "base_url") + backups).distinct()
        val url = urls.firstOrNull {
            val host = it.toHttpUrlOrNull()?.host.orEmpty()
            host != "mcdn.bilivideo.cn" && !host.endsWith(".mcdn.bilivideo.cn")
        } ?: urls.firstOrNull() ?: return@mapNotNull null
        Track(obj, url, urls)
    }

    fun parseBilibiliPlayInfoJson(jsonText: String, pageHref: String, pageTitle: String, browserUserAgent: String): StructuredMediaResult {
        val root = try { JSONObject(jsonText) } catch (_: JSONException) { return StructuredMediaResult(emptyList()) }
        return parseBili(root, Page(pageHref, pageTitle, browserUserAgent))
    }

    private fun parseBili(root: JSONObject, page: Page): StructuredMediaResult {
        val data = root.optJSONObject("data") ?: root.optJSONObject("result") ?: root
        val info = data.optJSONObject("video_info") ?: data.optJSONObject("videoInfo") ?: data
        val dash = info.optJSONObject("dash") ?: return StructuredMediaResult(objects(info.opt("durl")).mapNotNull { obj ->
            val url = obj.urls(page.href, "url", "backup_url").firstOrNull() ?: return@mapNotNull null
            val flv = url.substringBefore('?').endsWith(".flv", true)
            val ext = if (flv) "flv" else "mp4"
            val q = biliQualities[info.optInt("quality")]
            val durlSize = obj.optLong("size", -1L).takeIf { it > 0L } ?: -1L
            page.resource(url, SnifferResourceKind.VIDEO, q?.first ?: ext.uppercase(), ext, q?.first ?: "视频",
                if (flv) "video/x-flv" else "video/mp4", durlSize, q?.second ?: 0)
        }.distinctBy { it.url })
        val allVideos = tracks(dash.opt("video"), page.href)
        val stdAudio = tracks(dash.opt("audio"), page.href)
        val extras = tracks(dash.optJSONObject("dolby")?.opt("audio"), page.href) + tracks(dash.optJSONObject("flac")?.opt("audio"), page.href)
        val audio = stdAudio.ifEmpty { extras }.maxByOrNull { it.bandwidth }
        val videos = allVideos.sortedWith(compareByDescending<Track> { it.height }.thenByDescending { it.bandwidth }).distinctBy { it.url }
        val duration = dash.optDouble("duration", info.optDouble("timelength", 0.0) / 1000.0)
        val resources = videos.mapTo(mutableListOf()) { v ->
            val label = v.quality?.first ?: if (v.height > 0) "${v.height}P" else "HD"
            val codec = codecLabel(v.obj.optString("codecs", v.obj.optString("codec")), v.obj.optInt("codecid"))
            val size = if (v.bandwidth > 0 && duration > 0) {
                ((v.bandwidth.toDouble() + (audio?.bandwidth ?: 0)) * duration / 8).toLong().takeIf { it > 0L } ?: -1L
            } else -1L
            page.resource(v.url, SnifferResourceKind.VIDEO, if (audio == null) "DASH $label" else "$label·合流", "mp4",
                if (codec == null || codec == "AVC") label else "${label}_$codec", v.obj.optString("mimeType", v.obj.optString("mime_type", "video/mp4")),
                size, v.height, codec, v.bandwidth, audio?.url)
        }
        if (audio != null) {
            val audioSize = if (audio.bandwidth > 0 && duration > 0) {
                (audio.bandwidth.toDouble() * duration / 8.0).toLong().takeIf { it > 0L } ?: -1L
            } else -1L
            resources += page.resource(audio.url, SnifferResourceKind.AUDIO, "M4A", "m4a", "音频",
                audio.obj.optString("mimeType", audio.obj.optString("mime_type", "audio/mp4")),
                size = audioSize, bandwidth = audio.bandwidth)
        }

        // An alias shared with a representation we didn't emit is not safe to suppress.
        val emitted = (videos + listOfNotNull(audio)).toSet()
        val backups = emitted.flatMapTo(linkedSetOf()) { it.candidates }
        backups.removeAll(emitted.map { it.url }.toSet())
        for (t in allVideos + stdAudio + extras) if (t !in emitted) backups.removeAll(t.candidates.toSet())
        return StructuredMediaResult(resources, backups, hasDashMetadata = true)
    }

    private fun xhsStreams(groups: List<JSONObject>, page: Page): List<CapturedResource> = buildList {
        for (group in groups) for ((key, codec) in listOf("h264" to "AVC", "h265" to "HEVC", "av1" to "AV1")) {
            for (obj in objects(group.opt(key))) {
                val url = obj.urls(page.href, "masterUrl", "master_url", "backupUrls", "backup_urls").firstOrNull() ?: continue
                val desc = obj.optString("streamDesc").ifBlank { obj.optString("qualityType") }
                val height = obj.height().takeIf { it > 0 } ?: pixelsLabel.find(desc)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val label = if (height > 0) "${height}P" else desc.ifBlank { "视频" }.take(16)
                val bitrate = listOf("videoBitrate", "avgBitrate", "bitrate", "bandwidth").firstNotNullOfOrNull { k -> obj.optLong(k).takeIf { it > 0 } } ?: 0L
                val xhsSize = obj.optLong("size", -1L).takeIf { it > 0L } ?: -1L
                add(page.resource(url, SnifferResourceKind.VIDEO, "$label·$codec", "mp4", "${label}_$codec", "video/mp4",
                    xhsSize, height, codec, bitrate))
            }
        }
    }.sortedWith(qualityOrder).distinctBy { it.url }

    fun parseMasterM3u8Variants(
        m3u8Text: String, playlistUrl: String, pageHref: String, titlePrefix: String, browserUserAgent: String,
    ): List<CapturedResource> {
        if (m3u8Text.length > MAX_PLAYLIST_BYTES || m3u8Text.toByteArray().size > MAX_PLAYLIST_BYTES) return emptyList()
        val lines = m3u8Text.removePrefix("﻿").lineSequence().map(String::trim).filter(String::isNotEmpty).iterator()
        if (!lines.hasNext() || lines.next() != "#EXTM3U") return emptyList()
        val page = Page(pageHref, titlePrefix, browserUserAgent)
        var pending: Map<String, String>? = null
        val resources = mutableListOf<CapturedResource>()
        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pending = hlsAttribute.findAll(line.substringAfter(':')).associate {
                    it.groupValues[1].uppercase() to it.groupValues[2].trim().removeSurrounding("\"")
                }
                continue
            }
            if (line.startsWith('#')) {
                if (line.startsWith("#EXT")) pending = null
                continue
            }
            val attrs = pending ?: continue
            pending = null
            val url = resolved(line, playlistUrl) ?: continue
            val resolution = attrs["RESOLUTION"]?.lowercase()?.split('x', limit = 2)
            val height = resolution?.takeIf { it.size == 2 && (it[0].toIntOrNull() ?: 0) > 0 }
                ?.get(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val bandwidth = (attrs["BANDWIDTH"] ?: attrs["AVERAGE-BANDWIDTH"])?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val label = when {
                height > 0 -> "${height}P"
                bandwidth > 0 -> "${bandwidth / 1000}kbps"
                else -> "自适应"
            }
            resources += page.resource(url, SnifferResourceKind.LIVE, "$label·HLS", "m3u8", label,
                "application/vnd.apple.mpegurl", height = height, codec = codecLabel(attrs["CODECS"].orEmpty()), bandwidth = bandwidth)
        }
        return resources.sortedWith(qualityOrder).distinctBy { it.url }
    }

    private fun parseLegacyMedia(
        valueObj: JSONObject,
        fallbackPageUrl: String,
        browserUserAgent: String,
    ): StructuredMediaResult {
        val pageHref = WebPageSnifferUtils.validateWebPageUrl(valueObj.optString("href"))
            ?: WebPageSnifferUtils.validateWebPageUrl(fallbackPageUrl)
            ?: fallbackPageUrl.trim()
        val cleanTitle = SnifferClassifier.sanitizeFilename(valueObj.optString("title")).take(56)
        val titlePrefix = cleanTitle.ifBlank { "web_media" }

        val knownDashUrls = LinkedHashSet<String>()
        valueObj.optJSONArray("knownDashUrls")?.let { arr ->
            for (i in 0 until arr.length()) {
                val validated = WebPageSnifferUtils.validateWebPageUrl(arr.optString(i)).orEmpty()
                if (validated.isNotBlank()) knownDashUrls.add(validated)
            }
        }

        val resources = LinkedHashMap<String, CapturedResource>()

        fun addResource(resource: CapturedResource) {
            if (!resources.containsKey(resource.dedupKey)) {
                resources[resource.dedupKey] = resource
            }
        }

        valueObj.optJSONArray("dashStreams")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val validatedUrl = WebPageSnifferUtils.validateWebPageUrl(obj.optString("url")).orEmpty()
                if (validatedUrl.isBlank()) continue

                val mime = obj.optString("mime").ifBlank { "video/mp4" }
                val badge = obj.optString("badge").ifBlank { "DASH" }
                val label = obj.optString("label").ifBlank { "视频" }
                val bandwidth = obj.optLong("bandwidth", 0L)
                val durationSec = obj.optDouble("durationSec", 0.0)
                var size = obj.optLong("size", -1L).takeIf { it > 0L } ?: -1L
                if (size <= 0L && bandwidth > 0L && durationSec > 0.0) {
                    size = (bandwidth * durationSec / 8.0).toLong().takeIf { it > 0L } ?: -1L
                }
                val companionAudioUrl = WebPageSnifferUtils
                    .validateWebPageUrl(obj.optString("audioUrl"))
                    .orEmpty()
                    .takeIf { it.isNotBlank() }

                val safeLabel = SnifferClassifier.sanitizeFilename(label).take(20)
                val base = SnifferClassifier.guardSafeBaseName(
                    "${titlePrefix}_$safeLabel".trim('_'),
                    fallback = "web_dash_${System.currentTimeMillis()}",
                )
                val host = runCatching { URI(validatedUrl).host.orEmpty() }.getOrDefault("")

                addResource(
                    CapturedResource(
                        id = UUID.randomUUID().toString(),
                        url = validatedUrl,
                        host = host,
                        kind = SnifferResourceKind.VIDEO,
                        formatBadge = badge.take(20),
                        extension = "mp4",
                        contentType = mime,
                        contentLength = size,
                        suggestedFilename = "$base.mp4",
                        referer = WebPageSnifferUtils.safeFallbackReferer(pageHref, validatedUrl),
                        userAgent = browserUserAgent.ifBlank { null },
                        cookieHeader = null,
                        capturedAtMillis = System.currentTimeMillis(),
                        companionAudioUrl = companionAudioUrl,
                        companionAudioCookieHeader = null,
                    )
                )
            }
        }

        valueObj.optJSONArray("directStreams")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val validatedUrl = WebPageSnifferUtils.validateWebPageUrl(obj.optString("url")).orEmpty()
                if (validatedUrl.isBlank()) continue

                val isAudio = obj.optString("kind").lowercase() == "audio"
                val kind = if (isAudio) SnifferResourceKind.AUDIO else SnifferResourceKind.VIDEO
                val defaultExt = if (isAudio) "m4a" else "mp4"
                val safeExt = obj.optString("ext").trim().lowercase()
                    .takeIf { it.matches(Regex("[a-z0-9]{1,6}")) } ?: defaultExt
                val ext = safeExt
                val badge = obj.optString("badge").ifBlank { if (isAudio) "M4A" else "MP4" }
                val label = obj.optString("label").ifBlank { if (isAudio) "音频" else "视频" }
                val mime = obj.optString("mime").ifBlank {
                    if (isAudio) "audio/mp4" else "video/mp4"
                }
                val size = obj.optLong("size", -1L).takeIf { it > 0L } ?: -1L

                val safeLabel = SnifferClassifier.sanitizeFilename(label).take(20)
                val base = SnifferClassifier.guardSafeBaseName(
                    "${titlePrefix}_$safeLabel".trim('_'),
                    fallback = "web_media_${System.currentTimeMillis()}",
                )
                val host = runCatching { URI(validatedUrl).host.orEmpty() }.getOrDefault("")

                addResource(
                    CapturedResource(
                        id = UUID.randomUUID().toString(),
                        url = validatedUrl,
                        host = host,
                        kind = kind,
                        formatBadge = badge.take(20),
                        extension = ext,
                        contentType = mime,
                        contentLength = size,
                        suggestedFilename = "$base.$ext",
                        referer = WebPageSnifferUtils.safeFallbackReferer(pageHref, validatedUrl),
                        userAgent = browserUserAgent.ifBlank { null },
                        cookieHeader = null,
                        capturedAtMillis = System.currentTimeMillis(),
                        companionAudioUrl = null,
                        companionAudioCookieHeader = null,
                    )
                )
            }
        }

        return StructuredMediaResult(
            resources = resources.values.toList(),
            knownDashUrls = knownDashUrls,
        )
    }
}
