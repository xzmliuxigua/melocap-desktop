package com.liverec.desktop.recorder

import com.liverec.desktop.platform.StreamFallback
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.platform.huya.HuyaPlatform
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class FlvRecorderFailoverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildFlvPayload(totalBytesTarget: Int, tagCount: Int = 10): ByteArray {
        val avcSeq = byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00)
        val perTagBytes = (totalBytesTarget / tagCount.coerceAtLeast(1)).coerceAtLeast(16)
        val avcKey = ByteArray(perTagBytes).apply {
            this[0] = 0x17
            this[1] = 0x01
            this[5] = 0x65
        }
        val avcInter = ByteArray(perTagBytes).apply {
            this[0] = 0x27
            this[1] = 0x01
            this[5] = 0x41
        }
        return ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcKey), 0L)
            for (i in 1 until tagCount) {
                Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, i * 40L, avcInter), i * 40L)
            }
        }.toByteArray()
    }

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun binaryResponse(request: Request, code: Int, body: ByteArray, contentType: String = "video/x-flv"): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "HTTP $code")
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()

    private fun textResponse(request: Request, code: Int, body: String, contentType: String = "application/json"): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 403) "Forbidden" else "HTTP $code")
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()

    @Test
    fun `primary HTTP 403 immediately switches to fallback CDN in same round without waiting`() = runBlocking {
        val healthyFlv = buildFlvPayload(totalBytesTarget = 320 * 1024, tagCount = 16)
        val requestedHosts = CopyOnWriteArrayList<String>()
        val failedReports = CopyOnWriteArrayList<Pair<String, String>>()
        val successReports = CopyOnWriteArrayList<String>()

        val client = mockClient { req ->
            requestedHosts += req.url.host
            when (req.url.host) {
                "hs.flv.huya.com" -> textResponse(req, 403, "Forbidden", "text/plain")
                "tx.flv.huya.com" -> binaryResponse(req, 200, healthyFlv)
                else -> textResponse(req, 404, "Not Found", "text/plain")
            }
        }

        val resolveCalls = AtomicInteger(0)
        val sessionDir = tempFolder.newFolder("failover_403")
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (resolveCalls.getAndIncrement() == 0) {
                    StreamInfo(
                        url = "http://hs.flv.huya.com/src/test.flv",
                        format = StreamFormat.FLV,
                        fallbacks = listOf(
                            StreamFallback(
                                url = "http://tx.flv.huya.com/src/test.flv",
                                format = StreamFormat.FLV,
                                label = "TX",
                            ),
                        ),
                    )
                } else {
                    throw StreamNotAvailableException("测试结束")
                }
            },
            client = client,
            onStreamFailure = { info, reason -> failedReports += info.url to reason },
            onStreamSuccess = { info -> successReports += info.url },
        )

        recorder.run()

        assertEquals(listOf("hs.flv.huya.com", "tx.flv.huya.com"), requestedHosts.toList())
        assertEquals(1, failedReports.size)
        assertTrue(failedReports[0].first.contains("hs.flv.huya.com"))
        assertTrue(failedReports[0].second.contains("403"))
        assertEquals(listOf("http://tx.flv.huya.com/src/test.flv"), successReports.toList())
        assertTrue("备用线路应产出有效分段", RecordingStorage.segments(sessionDir).isNotEmpty())
        assertTrue(recorder.stats.value.bytesTotal >= 256 * 1024L)
    }

    @Test
    fun `primary 0s short EOF switches to fallback CDN instead of falsely ending live session`() = runBlocking {
        val tinyShortFlv = buildFlvPayload(totalBytesTarget = 4 * 1024, tagCount = 9)
        val healthyFlv = buildFlvPayload(totalBytesTarget = 320 * 1024, tagCount = 16)
        val requestedHosts = CopyOnWriteArrayList<String>()
        val failedReports = CopyOnWriteArrayList<Pair<String, String>>()
        val successReports = CopyOnWriteArrayList<String>()

        val client = mockClient { req ->
            requestedHosts += req.url.host
            when (req.url.host) {
                "hs.flv.huya.com" -> binaryResponse(req, 200, tinyShortFlv)
                "tx.flv.huya.com" -> binaryResponse(req, 200, healthyFlv)
                else -> textResponse(req, 404, "Not Found", "text/plain")
            }
        }

        val resolveCalls = AtomicInteger(0)
        val sessionDir = tempFolder.newFolder("failover_short_eof")
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (resolveCalls.getAndIncrement() == 0) {
                    StreamInfo(
                        url = "http://hs.flv.huya.com/src/test.flv",
                        format = StreamFormat.FLV,
                        fallbacks = listOf(
                            StreamFallback(
                                url = "http://tx.flv.huya.com/src/test.flv",
                                format = StreamFormat.FLV,
                                label = "TX",
                            ),
                        ),
                    )
                } else {
                    throw StreamNotAvailableException("测试结束")
                }
            },
            client = client,
            onStreamFailure = { info, reason -> failedReports += info.url to reason },
            onStreamSuccess = { info -> successReports += info.url },
        )

        recorder.run()

        assertEquals(listOf("hs.flv.huya.com", "tx.flv.huya.com"), requestedHosts.toList())
        assertEquals(1, failedReports.size)
        assertTrue(failedReports[0].second.startsWith("server_eof_short"))
        assertEquals(listOf("http://tx.flv.huya.com/src/test.flv"), successReports.toList())
        assertTrue(recorder.stats.value.bytesTotal >= 256 * 1024L)
    }

    @Test
    fun `when all candidates suffer short EOF twice recorder still detects stream ended`() = runBlocking {
        val tinyShortFlv = buildFlvPayload(totalBytesTarget = 2 * 1024, tagCount = 4)
        val requestedHosts = CopyOnWriteArrayList<String>()
        val client = mockClient { req ->
            requestedHosts += req.url.host
            binaryResponse(req, 200, tinyShortFlv)
        }

        val resolveCalls = AtomicInteger(0)
        val sessionDir = tempFolder.newFolder("all_short_eof")
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                resolveCalls.incrementAndGet()
                StreamInfo(
                    url = "http://hs.flv.huya.com/src/test.flv",
                    format = StreamFormat.FLV,
                    fallbacks = listOf(
                        StreamFallback(
                            url = "http://tx.flv.huya.com/src/test.flv",
                            format = StreamFormat.FLV,
                            label = "TX",
                        ),
                    ),
                )
            },
            client = client,
        )

        recorder.run()

        // 连续 2 轮全线路 0s 断流应触发 MAX_DEAD_CONNECTIONS=2 正常停录，不会死循环
        assertEquals(2, resolveCalls.get())
        assertEquals(
            listOf("hs.flv.huya.com", "tx.flv.huya.com", "hs.flv.huya.com", "tx.flv.huya.com"),
            requestedHosts.toList(),
        )
    }

    @Test
    fun `healthy primary disconnect does not reuse stale fallbacks and resolves fresh stream`() = runBlocking {
        val healthyFlv = buildFlvPayload(totalBytesTarget = 300 * 1024, tagCount = 12)
        val requestedHosts = CopyOnWriteArrayList<String>()
        val client = mockClient { req ->
            requestedHosts += req.url.host
            binaryResponse(req, 200, healthyFlv)
        }

        val resolveCalls = AtomicInteger(0)
        val sessionDir = tempFolder.newFolder("healthy_no_stale_fallback")
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (resolveCalls.getAndIncrement() == 0) {
                    StreamInfo(
                        url = "http://hs.flv.huya.com/src/test.flv",
                        format = StreamFormat.FLV,
                        fallbacks = listOf(
                            StreamFallback(
                                url = "http://tx.flv.huya.com/src/test.flv",
                                format = StreamFormat.FLV,
                                label = "TX",
                            ),
                        ),
                    )
                } else {
                    throw StreamNotAvailableException("下播")
                }
            },
            client = client,
        )

        recorder.run()

        // 主线健康拉流 > 256KB 后正常 EOF，不得再尝试旧的 tx fallback，直接进下一轮 resolve
        assertEquals(listOf("hs.flv.huya.com"), requestedHosts.toList())
        assertEquals(2, resolveCalls.get())
    }

    @Test
    fun `end-to-end HuyaPlatform and FlvRecorder fail over from HS 403 to TX and keep TX on reconnect`() = runBlocking {
        val uid = 1_279_521_703_206L
        val rawStream = "1279521703206-1279521703206-16820879900251521024-2559043529868-10057-A-0-1"
        val nowMs = 1_760_000_000_000L
        val shortWsTime = ((nowMs / 1000) + 300).toString(16)
        val fmTemplate = "DWq8BcJ3h6DJt6TY_\$0_\$1_\$2_\$3"
        val fmEncoded = URLEncoder.encode(Base64.getEncoder().encodeToString(fmTemplate.toByteArray()), "UTF-8")
        val anti = "wsSecret=old&wsTime=$shortWsTime&fm=$fmEncoded&ctype=tars_mp&t=102&fs=bgct"
        val mpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "测试主播", "roomName": "HS403端到端"},
                "stream": {
                  "baseSteamInfoList": [
                    {"sCdnType": "TX", "iWebPriorityRate": 0, "sFlvUrl": "http://tx.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "$anti", "iLineIndex": 5},
                    {"sCdnType": "HS", "iWebPriorityRate": 100, "sFlvUrl": "http://hs.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "$anti", "iLineIndex": 14}
                  ]
                }
              }
            }
        """.trimIndent()

        val healthyFlv = buildFlvPayload(totalBytesTarget = 320 * 1024, tagCount = 14)
        val streamHostsHit = CopyOnWriteArrayList<String>()
        val client = mockClient { req ->
            when (req.url.host) {
                "mp.huya.com" -> textResponse(req, 200, mpJson)
                "wup.huya.com" -> throw IOException("skip wup")
                "hs.flv.huya.com" -> {
                    streamHostsHit += req.url.host
                    textResponse(req, 403, "Forbidden", "text/plain")
                }
                "tx.flv.huya.com" -> {
                    streamHostsHit += req.url.host
                    binaryResponse(req, 200, healthyFlv)
                }
                else -> textResponse(req, 404, "Not Found", "text/plain")
            }
        }

        val huya = HuyaPlatform(
            client = client,
            cookieProvider = { null },
            nowMillisProvider = { nowMs },
        )

        val resolveCount = AtomicInteger(0)
        val sessionDir = tempFolder.newFolder("e2e_huya_failover")
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                val n = resolveCount.incrementAndGet()
                if (n <= 2) {
                    huya.resolveStream("136829", null)
                } else {
                    throw StreamNotAvailableException("结束测试")
                }
            },
            client = client,
            onStreamFailure = { failed, reason -> huya.reportStreamFailure("136829", failed.url, reason) },
            onStreamSuccess = { healthy -> huya.reportStreamSuccess("136829", healthy.url) },
        )

        recorder.run()

        // 第 1 轮：HS 报 403 -> 同轮立即切 TX 成功；
        // 第 2 轮重连：因 HS 处于 5 分钟冷却期，直接从 TX 起拉，不再撞 HS！
        assertEquals(listOf("hs.flv.huya.com", "tx.flv.huya.com", "tx.flv.huya.com"), streamHostsHit.toList())
    }

    @Test
    fun `healthy primary throwing IOException mid-stream does not penalize node or reuse stale fallbacks`() = runBlocking {
        val healthyFlv = buildFlvPayload(totalBytesTarget = 320 * 1024, tagCount = 16)
        val requestedHosts = CopyOnWriteArrayList<String>()
        val failedReports = CopyOnWriteArrayList<Pair<String, String>>()
        val successReports = CopyOnWriteArrayList<String>()

        // 构造一个先正常吐出 > 256KB FLV 数据、随后抛出 SocketException("Connection reset") 的响应体
        val throwingBody = object : okhttp3.ResponseBody() {
            override fun contentType() = "video/x-flv".toMediaType()
            override fun contentLength() = -1L
            override fun source(): okio.BufferedSource {
                var offset = 0
                val raw = object : okio.Source {
                    override fun read(sink: okio.Buffer, byteCount: Long): Long {
                        if (offset < healthyFlv.size) {
                            val toWrite = minOf(byteCount.toInt(), healthyFlv.size - offset)
                            sink.write(healthyFlv, offset, toWrite)
                            offset += toWrite
                            return toWrite.toLong()
                        }
                        throw IOException("Connection reset")
                    }

                    override fun timeout(): okio.Timeout = okio.Timeout.NONE
                    override fun close() {}
                }
                return raw.buffer()
            }
        }

        val client = mockClient { req ->
            requestedHosts += req.url.host
            when (req.url.host) {
                "hs.flv.huya.com" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(throwingBody)
                    .build()
                else -> textResponse(req, 404, "Should not be called", "text/plain")
            }
        }

        val resolveCalls = AtomicInteger(0)
        val sessionDir = tempFolder.newFolder("healthy_midstream_ioex")
        val recorder = FlvRecorder(
            sessionDir = sessionDir,
            resolve = {
                if (resolveCalls.getAndIncrement() == 0) {
                    StreamInfo(
                        url = "http://hs.flv.huya.com/src/test.flv",
                        format = StreamFormat.FLV,
                        fallbacks = listOf(
                            StreamFallback(
                                url = "http://tx.flv.huya.com/src/stale.flv",
                                format = StreamFormat.FLV,
                                label = "TX",
                            ),
                        ),
                    )
                } else {
                    throw StreamNotAvailableException("下播")
                }
            },
            client = client,
            onStreamFailure = { info, reason -> failedReports += info.url to reason },
            onStreamSuccess = { info -> successReports += info.url },
        )

        recorder.run()

        // 健康流中途抛 IOException：必须已报成功、绝不报失败、绝不复用旧备用流 tx，直接走外层下一轮 resolve
        assertEquals(listOf("hs.flv.huya.com"), requestedHosts.toList())
        assertEquals(listOf("http://hs.flv.huya.com/src/test.flv"), successReports.toList())
        assertTrue("Healthy stream mid-stream IOException must not report failure: $failedReports", failedReports.isEmpty())
        assertEquals(2, resolveCalls.get())
    }
}
