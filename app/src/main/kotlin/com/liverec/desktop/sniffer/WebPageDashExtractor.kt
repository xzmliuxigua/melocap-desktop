package com.liverec.desktop.sniffer

import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal data class StructuredMediaResult(
    val resources: List<CapturedResource>,
    val knownDashUrls: Set<String>,
)

internal object WebPageDashExtractor {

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

          function asList(x) {
            return Array.isArray(x) ? x : (x ? [x] : []);
          }

          function allTrackUrls(t) {
            if (!t) return [];
            var res = [];
            function add(u) {
              var n = normUrl(u);
              if (n && res.indexOf(n) < 0) res.push(n);
            }
            add(t.baseUrl);
            add(t.base_url);
            var b1 = asList(t.backupUrl);
            for (var i = 0; i < b1.length; i++) add(b1[i]);
            var b2 = asList(t.backup_url);
            for (var j = 0; j < b2.length; j++) add(b2[j]);
            return res;
          }

          function pickBestUrl(t) {
            var all = allTrackUrls(t);
            for (var i = 0; i < all.length; i++) {
              if (!/mcdn\.bilivideo\.cn/i.test(all[i])) return all[i];
            }
            return all.length ? all[0] : '';
          }

          var urls = [];
          var dashStreams = [];
          var directStreams = [];
          var knownDashUrls = [];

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
            if (img.naturalWidth > 0 && img.naturalHeight > 0 && img.naturalWidth < 48 && img.naturalHeight < 48) continue;
            pushUrl(normUrl(img.currentSrc));
            pushUrl(normUrl(img.src));
            pushUrl(normUrl(img.getAttribute('data-src')));
            pushUrl(normUrl(img.getAttribute('data-original')));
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

          try {
            var pi = window.__playinfo__;
            var data = (pi && pi.data) || (pi && pi.result) || null;
            if (data && data.dash) {
              var dash = data.dash;
              var stdAudios = asList(dash.audio);
              var extraAudios = asList(dash.dolby && dash.dolby.audio).concat(asList(dash.flac && dash.flac.audio));
              var allAudios = stdAudios.concat(extraAudios);

              function collectKnown(tracks) {
                for (var i = 0; i < tracks.length; i++) {
                  var t = tracks[i];
                  if (!t) continue;
                  var cands = [];
                  if (t.baseUrl) cands.push(t.baseUrl);
                  if (t.base_url) cands.push(t.base_url);
                  var b1 = asList(t.backupUrl);
                  for (var a1 = 0; a1 < b1.length; a1++) cands.push(b1[a1]);
                  var b2 = asList(t.backup_url);
                  for (var a2 = 0; a2 < b2.length; a2++) cands.push(b2[a2]);
                  for (var c = 0; c < cands.length; c++) {
                    var n = normUrl(cands[c]);
                    if (n && knownDashUrls.indexOf(n) < 0 && knownDashUrls.length < 256) knownDashUrls.push(n);
                  }
                }
              }
              collectKnown(stdAudios);
              collectKnown(extraAudios);
              collectKnown(asList(dash.video));

              var bestAudio = null;
              var bestAudioUrl = '';
              for (var si = 0; si < stdAudios.length; si++) {
                var st = stdAudios[si];
                var su = pickBestUrl(st);
                if (!su) continue;
                if (!bestAudio || (Number(st.bandwidth) || 0) > (Number(bestAudio.bandwidth) || 0)) {
                  bestAudio = st;
                  bestAudioUrl = su;
                }
              }
              if (!bestAudioUrl) {
                for (var ei = 0; ei < extraAudios.length; ei++) {
                  var et = extraAudios[ei];
                  var eu = pickBestUrl(et);
                  if (!eu) continue;
                  if (!bestAudio || (Number(et.bandwidth) || 0) > (Number(bestAudio.bandwidth) || 0)) {
                    bestAudio = et;
                    bestAudioUrl = eu;
                  }
                }
              }

              if (bestAudioUrl) {
                directStreams.push({
                  kind: 'audio',
                  url: bestAudioUrl,
                  badge: 'M4A',
                  ext: 'm4a',
                  label: '音频',
                  mime: (bestAudio && (bestAudio.mimeType || bestAudio.mime_type)) || 'audio/mp4',
                  size: -1
                });
              }

              var audioBandwidth = Number(bestAudio && bestAudio.bandwidth) || 0;
              var duration = Number(dash.duration) || 0;

              var qualityMap = {127:'8K', 126:'杜比视界', 125:'HDR', 120:'4K', 116:'1080P60', 112:'1080P+', 80:'1080P', 64:'720P', 32:'480P', 16:'360P'};
              function resolveLabel(v) {
                var qid = Number(v && v.id);
                if (qid && qualityMap[qid]) return qualityMap[qid];
                var w = Number(v && v.width) || 0;
                var h = Number(v && v.height) || 0;
                var shortSide = (w > 0 && h > 0) ? Math.min(w, h) : Math.max(w, h);
                if (shortSide >= 2160) return '4K';
                if (shortSide >= 1080) return '1080P';
                if (shortSide >= 720) return '720P';
                if (shortSide >= 480) return '480P';
                if (shortSide >= 360) return '360P';
                return shortSide > 0 ? shortSide + 'P' : 'HD';
              }
              function codecScore(v) {
                var c = String((v && (v.codecs || v.codec)) || '').toLowerCase();
                if (c.indexOf('avc1') >= 0) return 3;
                if (c.indexOf('hev') >= 0 || c.indexOf('hvc') >= 0) return 2;
                if (c.indexOf('av01') >= 0) return 1;
                return 0;
              }
              var videos = asList(dash.video);
              var byLabel = {};
              for (var vi = 0; vi < videos.length; vi++) {
                var v = videos[vi];
                if (!v) continue;
                var vurl = pickBestUrl(v);
                if (!vurl) continue;
                var label = resolveLabel(v);
                var w2 = Number(v.width) || 0;
                var h2 = Number(v.height) || 0;
                var shortSide2 = (w2 > 0 && h2 > 0) ? Math.min(w2, h2) : Math.max(w2, h2);
                var bw = Number(v.bandwidth) || 0;
                var cs = codecScore(v);
                var existing = byLabel[label];
                if (!existing || cs > existing.codecScore || (cs === existing.codecScore && bw > existing.bandwidth)) {
                  byLabel[label] = { v: v, url: vurl, label: label, shortSide: shortSide2, bandwidth: bw, codecScore: cs };
                }
              }
              var picked = [];
              for (var key in byLabel) {
                if (Object.prototype.hasOwnProperty.call(byLabel, key)) picked.push(byLabel[key]);
              }
              picked.sort(function(a, b) {
                var av = a.shortSide || (Number(a.v && a.v.height) || 0);
                var bv = b.shortSide || (Number(b.v && b.v.height) || 0);
                return bv - av;
              });
              picked = picked.slice(0, 6);
              for (var pk = 0; pk < picked.length; pk++) {
                var e = picked[pk];
                var v2 = e.v;
                var size = (duration > 0 && e.bandwidth > 0)
                  ? Math.floor(((e.bandwidth + audioBandwidth) * duration) / 8)
                  : -1;
                dashStreams.push({
                  url: e.url,
                  audioUrl: bestAudioUrl || '',
                  label: e.label,
                  badge: bestAudioUrl ? (e.label + '·合流') : ('DASH ' + e.label),
                  mime: (v2.mimeType || v2.mime_type) || 'video/mp4',
                  size: size,
                  bandwidth: e.bandwidth,
                  durationSec: duration
                });
              }
            } else if (data && Array.isArray(data.durl)) {
              for (var di = 0; di < data.durl.length; di++) {
                var item = data.durl[di];
                var du = normUrl(item && item.url);
                if (!du) continue;
                var isFlv = /\.flv(\?|${'$'})/i.test(du);
                directStreams.push({
                  kind: 'video',
                  url: du,
                  badge: isFlv ? 'FLV' : 'MP4',
                  ext: isFlv ? 'flv' : 'mp4',
                  label: '视频',
                  mime: isFlv ? 'video/x-flv' : 'video/mp4',
                  size: -1
                });
              }
            }
          } catch (_) {}

          try {
            var state = window.__INITIAL_STATE__;
            var map = state && state.note && state.note.noteDetailMap;
            if (map) {
              for (var noteId in map) {
                if (!Object.prototype.hasOwnProperty.call(map, noteId)) continue;
                var note = map[noteId] && map[noteId].note;
                var stream = note && note.video && note.video.media && note.video.media.stream;
                if (!stream) continue;
                var candidates = [stream.h264, stream.h265, stream.av1];
                var chosen = '';
                for (var ci = 0; ci < candidates.length && !chosen; ci++) {
                  var candList = asList(candidates[ci]);
                  for (var ai = 0; ai < candList.length && !chosen; ai++) {
                    var cand = candList[ai];
                    var mu = normUrl(cand && cand.masterUrl);
                    if (mu) { chosen = mu; break; }
                    var backups = asList(cand && cand.backupUrls);
                    for (var bi = 0; bi < backups.length; bi++) {
                      var bmu = normUrl(backups[bi]);
                      if (bmu) { chosen = bmu; break; }
                    }
                  }
                }
                if (chosen) {
                  directStreams.push({
                    kind: 'video',
                    url: chosen,
                    badge: 'MP4',
                    ext: 'mp4',
                    label: '视频',
                    size: -1,
                    mime: 'video/mp4'
                  });
                }
              }
            }
          } catch (_) {}

          return {
            href: location.href,
            title: cleanTitle,
            urls: urls,
            dashStreams: dashStreams,
            directStreams: directStreams,
            knownDashUrls: knownDashUrls
          };
        })();
    """.trimIndent()

    fun parseStructuredMedia(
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
                var size = obj.optLong("size", -1L)
                if (size <= 0L && bandwidth > 0L && durationSec > 0.0) {
                    size = (bandwidth * durationSec / 8.0).toLong()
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
                val size = obj.optLong("size", -1L)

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