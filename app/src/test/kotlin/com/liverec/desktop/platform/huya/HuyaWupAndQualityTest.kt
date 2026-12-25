package com.liverec.desktop.platform.huya

import com.liverec.desktop.platform.CredentialCheck
import com.liverec.desktop.platform.QUALITY_AUTO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPOutputStream

class HuyaWupAndQualityTest {

    private val fixedNowMillis = 1_760_000_000_000L // 2025-10-09
    private val sampleFmTemplate = "DWq8BcJ3h6DJt6TY_\$0_\$1_\$2_\$3"
    private val sampleFmBase64 = Base64.getEncoder().encodeToString(sampleFmTemplate.toByteArray(Charsets.UTF_8))
    private val sampleFmEncoded = URLEncoder.encode(sampleFmBase64, "UTF-8")

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun textResponse(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json",
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    private fun binaryResponse(
        request: Request,
        code: Int,
        body: ByteArray,
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody("application/octet-stream".toMediaType()))
        .build()

    private fun readRequestBodyBytes(request: Request): ByteArray {
        val body = request.body ?: return ByteArray(0)
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readByteArray()
    }

    private fun extractWupRequestStreamName(rawWupRequest: ByteArray): String? {
        val packet = decodeWupResponse(rawWupRequest) ?: return null
        val tReq = packet.attributes["tReq"] ?: return null
        val reader = WupTarsReader(tReq)
        val outer = reader.readHead() ?: return null
        if (outer.type != WupTarsType.STRUCT_BEGIN) return null
        var streamName: String? = null
        reader.readStruct { head, r ->
            if (head.tag == 1) {
                streamName = r.readString(head.type)
                streamName != null
            } else {
                r.skip(head.type)
            }
        }
        return streamName
    }

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun gzipBytes(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private fun sampleWupTokenString(nowMillis: Long = fixedNowMillis): String {
        val shortWsTime = ((nowMillis / 1000) + 300).toString(16)
        return "wsSecret=deadbeef&wsTime=$shortWsTime&fm=$sampleFmEncoded&ctype=huya_pc_exe&fs=gctex"
    }

    private fun sampleMpAntiCode(ctype: String, t: String, nowMillis: Long = fixedNowMillis): String {
        val shortWsTime = ((nowMillis / 1000) + 300).toString(16)
        return "wsSecret=oldsecret&wsTime=$shortWsTime&fm=$sampleFmEncoded&ctype=$ctype&t=$t&fs=bgct"
    }

    // ───────────────────────── 1. TARS / WUP 编解码往返校验 ─────────────────────────

    @Test
    fun tarsPrimitiveStructListAndMapRoundTrip() {
        val longText = "虎牙真原画_".repeat(80) // > 255 bytes -> STRING4
        val rawPayload = byteArrayOf(0x01, 0x02, 0x7F, -128, -1)

        val encoded = WupTarsWriter().apply {
            writeInt(0, 0L) // ZERO
            writeInt(1, -42L) // INT8
            writeInt(2, 24576L) // INT16
            writeInt(3, 1_346_609_715L) // INT32
            writeInt(4, 7_701_271_652_581_421_263L) // INT64
            writeFloat(5, 3.5f)
            writeDouble(6, 123456.789)
            writeString(7, "short_str")
            writeString(8, longText)
            writeBytes(9, rawPayload)
            writeStringList(17, listOf("AL", "TX", "HS")) // extended tag >= 15
            writeStringMap(18, linkedMapOf("VideoWidth" to "1920", "VideoHeight" to "1080"))
            writeStruct(20) {
                writeString(0, "2K HDR")
                writeInt(1, 14100)
                writeBool(2, true)
            }
        }.toByteArray()

        val reader = WupTarsReader(encoded)
        var v0 = -1L
        var v1 = 0L
        var v2 = 0L
        var v3 = 0L
        var v4 = 0L
        var v5 = 0f
        var v6 = 0.0
        var v7 = ""
        var v8 = ""
        var v9 = ByteArray(0)
        val v17 = mutableListOf<String>()
        var v18: Map<String, String> = emptyMap()
        var nestedName = ""
        var nestedRate = -1L
        var nestedFlag = false

        val ok = reader.readTopLevel { head, r ->
            when (head.tag) {
                0 -> { v0 = r.readInt(head.type)!!; true }
                1 -> { v1 = r.readInt(head.type)!!; true }
                2 -> { v2 = r.readInt(head.type)!!; true }
                3 -> { v3 = r.readInt(head.type)!!; true }
                4 -> { v4 = r.readInt(head.type)!!; true }
                5 -> { v5 = r.readFloat(head.type)!!; true }
                6 -> { v6 = r.readDouble(head.type)!!; true }
                7 -> { v7 = r.readString(head.type)!!; true }
                8 -> { v8 = r.readString(head.type)!!; true }
                9 -> { v9 = r.readSimpleList()!!; true }
                17 -> r.readList { eh, er -> v17 += er.readString(eh.type)!!; true }
                18 -> { v18 = r.readStringStringMap()!!; true }
                20 -> r.readStruct { sh, sr ->
                    when (sh.tag) {
                        0 -> { nestedName = sr.readString(sh.type)!!; true }
                        1 -> { nestedRate = sr.readInt(sh.type)!!; true }
                        2 -> { nestedFlag = sr.readInt(sh.type)!! != 0L; true }
                        else -> sr.skip(sh.type)
                    }
                }
                else -> r.skip(head.type)
            }
        }

        assertTrue(ok)
        assertEquals(0L, v0)
        assertEquals(-42L, v1)
        assertEquals(24576L, v2)
        assertEquals(1_346_609_715L, v3)
        assertEquals(7_701_271_652_581_421_263L, v4)
        assertEquals(3.5f, v5, 0.0001f)
        assertEquals(123456.789, v6, 0.0001)
        assertEquals("short_str", v7)
        assertEquals(longText, v8)
        assertArrayEquals(rawPayload, v9)
        assertEquals(listOf("AL", "TX", "HS"), v17)
        assertEquals(mapOf("VideoWidth" to "1920", "VideoHeight" to "1080"), v18)
        assertEquals("2K HDR", nestedName)
        assertEquals(14100L, nestedRate)
        assertTrue(nestedFlag)
    }

    @Test
    fun wupLivingInfoAndCdnTokenResponsesRoundTripIncludingGzipAndRejectGarbage() {
        val living = HuyaLivingInfo(
            isLiving = true,
            presenterUid = 1_346_609_715L,
            roomId = 660000L,
            nick = "虎牙英雄联盟赛事",
            roomTitle = "传奇杯瑞士轮",
            avatarUrl = "https://huyaimg.msstatic.com/avatar.jpg",
            settingBitRate = 10000,
            streams = listOf(
                HuyaWupStreamInfo(
                    cdnType = "AL",
                    streamName = "78941969-10057-A-0-1-imgplus",
                    flvUrl = "http://al-game.flv.huya.com/src",
                    flvUrlSuffix = "flv",
                    flvAntiCode = sampleWupTokenString(),
                    hlsUrl = "http://al.hls.huya.com/src",
                    webPriorityRate = 69,
                    lineIndex = 3,
                    isHevcSupport = true,
                ),
            ),
            bitRates = listOf(
                HuyaWupBitRateInfo("2K HDR", 14100, codecType = 1, compatibleFlag = 24576, nominalBitRate = 14100),
                HuyaWupBitRateInfo("2K", 14000, codecType = 1, compatibleFlag = 0, nominalBitRate = 14000),
                HuyaWupBitRateInfo("HDR(10M)", 4200, codecType = 1, compatibleFlag = 24576, nominalBitRate = 10000),
                HuyaWupBitRateInfo("蓝光10M", 0, codecType = 0, compatibleFlag = 0, nominalBitRate = 10000),
            ),
        )

        val rawLiving = encodeGetLivingInfoResponse(living)
        val gzippedLiving = gzipBytes(rawLiving)
        val decodedPacket = decodeWupResponse(gzippedLiving)
        assertNotNull(decodedPacket)
        assertEquals(3, decodedPacket!!.version)
        assertEquals(0L, decodedPacket.returnCode())
        assertEquals(HUYA_SERVANT_LIVING_INFO, decodedPacket.servantName)
        assertEquals(HUYA_FUNC_GET_LIVING_INFO, decodedPacket.funcName)

        val decodedLiving = decodeGetLivingInfoResponse(decodedPacket)
        assertNotNull(decodedLiving)
        assertTrue(decodedLiving!!.isLiving)
        assertEquals(1_346_609_715L, decodedLiving.presenterUid)
        assertEquals(660000L, decodedLiving.roomId)
        assertEquals("虎牙英雄联盟赛事", decodedLiving.nick)
        assertEquals("传奇杯瑞士轮", decodedLiving.roomTitle)
        assertEquals(10000, decodedLiving.settingBitRate)
        assertEquals(1, decodedLiving.streams.size)
        assertEquals("AL", decodedLiving.streams[0].cdnType)
        assertEquals("http://al.hls.huya.com/src", decodedLiving.streams[0].hlsUrl)
        assertEquals(4, decodedLiving.bitRates.size)
        assertTrue(decodedLiving.bitRates.any { it.bitRate == 0 && it.displayName == "蓝光10M" })
        assertTrue(decodedLiving.bitRates.any { it.bitRate == 14100 && it.compatibleFlag == 24576 })

        val token = HuyaCdnTokenEx(flvToken = sampleWupTokenString(), expireTime = 300)
        val decodedTokPkt = decodeWupResponse(encodeGetCdnTokenExResponse(token))
        assertNotNull(decodedTokPkt)
        val decodedTok = decodeGetCdnTokenExResponse(decodedTokPkt!!)
        assertEquals(token, decodedTok)

        // 畸形 / JSON 文本不会被错误解析
        assertNull(decodeWupResponse("""{"status":200}""".toByteArray()))
        assertNull(decodeWupResponse(byteArrayOf(0, 0)))

        // WUP 非 0 RPC 返回码必须抛异常触发优雅降级
        val nonZeroClient = HuyaWupClient(
            client = mockClient { req ->
                binaryResponse(req, 200, encodeGetCdnTokenExResponse(token, returnCode = -1001))
            },
        )
        var nonZeroFailed = false
        try {
            nonZeroClient.getCdnTokenInfoEx("stream1")
        } catch (_: IOException) {
            nonZeroFailed = true
        }
        assertTrue("Non-zero WUP returnCode must throw IOException", nonZeroFailed)
    }

    // ───────────────────────── 2. iBitRate == 0 保留与完整画质档位 ─────────────────────────

    @Test
    fun qualityOptionsIncludeOrigin20M2KHdrAndPreserveZeroBitRate() {
        val huya = HuyaPlatform(mockClient { req -> textResponse(req, 200, "{}") })
        val codes = huya.qualityOptions.map { it.code }
        assertEquals(
            listOf(QUALITY_AUTO, 0, 20000, 14100, 14000, 10000, 8000, 4000, 2000, 500),
            codes,
        )

        val mpJson = JSONObject(
            """
            {
              "data": {
                "liveData": {"bitRate": 20000},
                "stream": {
                  "flv": {
                    "rateArray": [
                      {"iBitRate": 0, "sDisplayName": "蓝光20M"},
                      {"iBitRate": 8000, "sDisplayName": "蓝光8M"},
                      {"iBitRate": 4000, "sDisplayName": "蓝光4M"}
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val parsed = parseQualityOptions(mpJson)
        assertEquals(listOf(0, 8000, 4000), parsed.map { it.code })
        assertEquals("蓝光20M", parsed.first().label)
    }

    // ───────────────────────── 3. 常规 HS 线路剥离 -imgplus 并签剥离后流名 ─────────────────────────

    @Test
    fun regularHsLineStripsImgplusAndSignsStrippedStreamNameWithWup() = runTest {
        val uid = 2_367_547_387L
        val rawStream = "2367547387-10057-A-0-1-imgplus"
        val strippedStream = "2367547387-10057-A-0-1"

        val mpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "姿态", "roomName": "20M真原画测试", "bitRate": 20000},
                "stream": {
                  "baseSteamInfoList": [
                    {"sCdnType": "TX", "iWebPriorityRate": 60, "sFlvUrl": "http://tx.flv.huya.com/src", "sFlvUrlSuffix": "flv", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "103")}"},
                    {"sCdnType": "HS", "iWebPriorityRate": 40, "sFlvUrl": "http://hs.flv.huya.com/src", "sFlvUrlSuffix": "flv", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"}
                  ],
                  "flv": {
                    "rateArray": [
                      {"iBitRate": 8000, "sDisplayName": "蓝光8M"},
                      {"iBitRate": 4000, "sDisplayName": "蓝光4M"}
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        // 模拟真实情况：WUP getLivingInfo 仅返回 AL 线路，但包含完整 vBitRateInfo(含 iBitRate=0 蓝光20M)；
        // 合并 mp 的常规 HS 线路后，应选 HS 并剥离 -imgplus！
        val wupLiving = HuyaLivingInfo(
            isLiving = true,
            presenterUid = uid,
            roomId = 333003L,
            nick = "姿态",
            roomTitle = "20M真原画测试",
            settingBitRate = 20000,
            streams = listOf(
                HuyaWupStreamInfo(
                    cdnType = "AL",
                    streamName = rawStream,
                    flvUrl = "http://al.flv.huya.com/src",
                    flvAntiCode = sampleWupTokenString(),
                    webPriorityRate = 100,
                ),
            ),
            bitRates = listOf(
                HuyaWupBitRateInfo("蓝光20M", 0, nominalBitRate = 20000),
                HuyaWupBitRateInfo("蓝光8M", 8000, nominalBitRate = 8000),
                HuyaWupBitRateInfo("蓝光4M", 4000, nominalBitRate = 4000),
            ),
        )

        val tokenRequestedStreamNames = mutableListOf<String>()
        val client = mockClient { req ->
            when {
                req.url.host == "mp.huya.com" -> textResponse(req, 200, mpJson)
                req.url.host == "wup.huya.com" -> {
                    val bodyBytes = readRequestBodyBytes(req)
                    val pkt = decodeWupResponse(bodyBytes)!!
                    when (pkt.funcName) {
                        HUYA_FUNC_GET_LIVING_INFO ->
                            binaryResponse(req, 200, encodeGetLivingInfoResponse(wupLiving))
                        HUYA_FUNC_GET_CDN_TOKEN_EX -> {
                            extractWupRequestStreamName(bodyBytes)?.let { tokenRequestedStreamNames += it }
                            binaryResponse(
                                req,
                                200,
                                encodeGetCdnTokenExResponse(HuyaCdnTokenEx(sampleWupTokenString(), 300)),
                            )
                        }
                        else -> textResponse(req, 404, "unknown func")
                    }
                }
                else -> textResponse(req, 404, "unexpected")
            }
        }

        val huya = HuyaPlatform(client, cookieProvider = { null }, nowMillisProvider = { fixedNowMillis })
        val stream = huya.resolveStream("333003", null)

        // 必须命中常规 HS 线路并剥离 -imgplus
        assertTrue("Expected regular HS url, got: ${stream.url}", stream.url.startsWith("http://hs.flv.huya.com/src/$strippedStream.flv?"))
        assertFalse("Must strip -imgplus on regular HS origin", stream.url.contains("-imgplus"))
        assertEquals("蓝光20M", stream.qualityLabel)
        assertNull("Origin main stream must not append ratio", queryValue(stream.url, "ratio"))
        assertNull("H.264 origin must not force codec=265", queryValue(stream.url, "codec"))

        // 验证传给 WUP getCdnTokenInfoEx 的 streamName 是剥离后的流名！
        assertEquals(listOf(strippedStream), tokenRequestedStreamNames)

        // 验证 wsSecret 严格按剥离后的流名 + rotl64(uid) + t=0 重算
        val seqId = uid + fixedNowMillis
        val expectedWsTime = ((fixedNowMillis / 1000) + 24 * 60 * 60).toString(16)
        val expectedU = rotl64(uid)
        val expectedHash = md5("$seqId|huya_pc_exe|0")
        val expectedSecret = md5("DWq8BcJ3h6DJt6TY_${expectedU}_${strippedStream}_${expectedHash}_$expectedWsTime")
        assertEquals("huya_pc_exe", queryValue(stream.url, "ctype"))
        assertEquals("0", queryValue(stream.url, "t"))
        assertEquals(expectedSecret, queryValue(stream.url, "wsSecret"))

        // 手工选 20000(蓝光20M) 在该房同样命中 iBitRate=0 原画主干流（绝不降到 8000）
        val manual20M = huya.resolveStream("333003", 20000)
        assertTrue(manual20M.url.startsWith("http://hs.flv.huya.com/src/$strippedStream.flv?"))
        assertEquals("蓝光20M", manual20M.qualityLabel)
        assertNull(queryValue(manual20M.url, "ratio"))

        // 手工选 8000(蓝光8M) 时必须保留 -imgplus 且附 ratio=8000
        val manual8M = huya.resolveStream("333003", 8000)
        assertTrue("Manual 8M must keep -imgplus: ${manual8M.url}", manual8M.url.contains("$rawStream.flv?"))
        assertEquals("8000", queryValue(manual8M.url, "ratio"))
        assertEquals("蓝光8M", manual8M.qualityLabel)
        assertNull(queryValue(manual8M.url, "codec"))
    }

    // ───────────────────────── 4. TX/AL 与赛事域名绝不盲剥 -imgplus + HDR 自动 codec=265 ─────────────────────────

    @Test
    fun txAlAndEsportsGameDomainsNeverStripImgplusAndHdrAutoAppendsCodec265() = runTest {
        val uid = 1_346_609_715L
        val rawStream = "78941969-10057-A-0-1-imgplus"

        // A. 仅有 TX / AL（无常规 HS 线路）：绝不剥离 -imgplus
        val txAlMpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "主播A", "roomName": "常规TX/AL房"},
                "stream": {
                  "baseSteamInfoList": [
                    {"sCdnType": "TX", "iWebPriorityRate": 80, "sFlvUrl": "http://tx.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"},
                    {"sCdnType": "AL", "iWebPriorityRate": 90, "sFlvUrl": "http://al.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"}
                  ]
                }
              }
            }
        """.trimIndent()
        val txAlLiving = HuyaLivingInfo(
            isLiving = true,
            presenterUid = uid,
            streams = listOf(
                HuyaWupStreamInfo("AL", streamName = rawStream, flvUrl = "http://al.flv.huya.com/src", webPriorityRate = 90),
                HuyaWupStreamInfo("TX", streamName = rawStream, flvUrl = "http://tx.flv.huya.com/src", webPriorityRate = 80),
            ),
            bitRates = listOf(HuyaWupBitRateInfo("蓝光20M", 0, nominalBitRate = 20000)),
        )
        val huyaTxAl = HuyaPlatform(
            mockClient { req ->
                when (req.url.host) {
                    "mp.huya.com" -> textResponse(req, 200, txAlMpJson)
                    "wup.huya.com" -> {
                        val pkt = decodeWupResponse(readRequestBodyBytes(req))!!
                        if (pkt.funcName == HUYA_FUNC_GET_LIVING_INFO) {
                            binaryResponse(req, 200, encodeGetLivingInfoResponse(txAlLiving))
                        } else {
                            binaryResponse(req, 200, encodeGetCdnTokenExResponse(HuyaCdnTokenEx(sampleWupTokenString(), 300)))
                        }
                    }
                    else -> textResponse(req, 404, "")
                }
            },
            cookieProvider = { null },
            nowMillisProvider = { fixedNowMillis },
        )
        val txAlStream = huyaTxAl.resolveStream("123456", null)
        assertTrue("AL/TX must keep -imgplus: ${txAlStream.url}", txAlStream.url.startsWith("http://al.flv.huya.com/src/$rawStream.flv?"))

        // B. 赛事专网 660000（al-game / hs-game / HS24）：绝不剥离 -imgplus；2K HDR(14100) 与 HDR(4200) 自动附 &codec=265
        val esportsMpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "虎牙LOL赛事", "roomName": "传奇杯"},
                "stream": {
                  "baseSteamInfoList": [
                    {"sCdnType": "AL", "iWebPriorityRate": 69, "sFlvUrl": "http://al-game.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"},
                    {"sCdnType": "HS", "iWebPriorityRate": 18, "sFlvUrl": "http://hs-game.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"},
                    {"sCdnType": "HS24", "iWebPriorityRate": 31, "sFlvUrl": "http://hs-game.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"}
                  ]
                }
              }
            }
        """.trimIndent()
        val esportsLiving = HuyaLivingInfo(
            isLiving = true,
            presenterUid = uid,
            roomId = 660000L,
            streams = listOf(
                HuyaWupStreamInfo("AL", streamName = rawStream, flvUrl = "http://al-game.flv.huya.com/src", webPriorityRate = 69),
                HuyaWupStreamInfo("HS24", streamName = rawStream, flvUrl = "http://hs-game.flv.huya.com/src", webPriorityRate = 31),
            ),
            bitRates = listOf(
                HuyaWupBitRateInfo("2K HDR", 14100, codecType = 1, compatibleFlag = 24576, nominalBitRate = 14100),
                HuyaWupBitRateInfo("2K", 14000, codecType = 1, compatibleFlag = 0, nominalBitRate = 14000),
                HuyaWupBitRateInfo("HDR(10M)", 4200, codecType = 1, compatibleFlag = 24576, nominalBitRate = 10000),
                HuyaWupBitRateInfo("蓝光10M", 0, codecType = 0, compatibleFlag = 0, nominalBitRate = 10000),
            ),
        )
        val huyaEsports = HuyaPlatform(
            mockClient { req ->
                when (req.url.host) {
                    "mp.huya.com" -> textResponse(req, 200, esportsMpJson)
                    "wup.huya.com" -> {
                        val pkt = decodeWupResponse(readRequestBodyBytes(req))!!
                        if (pkt.funcName == HUYA_FUNC_GET_LIVING_INFO) {
                            binaryResponse(req, 200, encodeGetLivingInfoResponse(esportsLiving))
                        } else {
                            binaryResponse(req, 200, encodeGetCdnTokenExResponse(HuyaCdnTokenEx(sampleWupTokenString(), 300)))
                        }
                    }
                    else -> textResponse(req, 404, "")
                }
            },
            cookieProvider = { null },
            nowMillisProvider = { fixedNowMillis },
        )

        val originEsports = huyaEsports.resolveStream("660000", null)
        assertTrue("Esports hs-game must NOT strip -imgplus: ${originEsports.url}", originEsports.url.startsWith("http://al-game.flv.huya.com/src/$rawStream.flv?"))
        assertEquals("蓝光10M", originEsports.qualityLabel)
        assertNull(queryValue(originEsports.url, "codec"))

        val stream2KHdr = huyaEsports.resolveStream("660000", 14100)
        assertEquals("14100", queryValue(stream2KHdr.url, "ratio"))
        assertEquals("265", queryValue(stream2KHdr.url, "codec"))
        assertEquals("2K HDR", stream2KHdr.qualityLabel)
        assertTrue(stream2KHdr.url.contains("$rawStream.flv?"))

        val streamHdr10M = huyaEsports.resolveStream("660000", 4200)
        assertEquals("4200", queryValue(streamHdr10M.url, "ratio"))
        assertEquals("265", queryValue(streamHdr10M.url, "codec"))
        assertEquals("HDR(10M)", streamHdr10M.qualityLabel)

        val stream2K = huyaEsports.resolveStream("660000", 14000)
        assertEquals("14000", queryValue(stream2K.url, "ratio"))
        assertNull("Plain 2K H.264 tier should not force codec=265", queryValue(stream2K.url, "codec"))
        assertEquals("2K", stream2K.qualityLabel)
    }

    // ───────────────────────── 5. WUP 失败回退 mp.huya.com 且避开 t=103 ─────────────────────────

    @Test
    fun wupFailureFallsBackToMpAndAvoidsUnresignableT103Line() = runTest {
        val uid = 99887766L
        val streamName = "99887766-10057-A-0-1-imgplus"
        val t103Anti = sampleMpAntiCode("tars_mp", "103")
        val t102Anti = sampleMpAntiCode("tars_mp", "102")

        val mpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "回退主播", "roomName": "回退测试"},
                "stream": {
                  "flv": {
                    "multiLine": [
                      {"cdnType": "TX", "webPriorityRate": 100, "lineIndex": 1, "url": "http://tx.flv.huya.com/src/$streamName.flv?$t103Anti"},
                      {"cdnType": "AL", "webPriorityRate": 50, "lineIndex": 2, "url": "http://al.flv.huya.com/src/$streamName.flv?$t102Anti"}
                    ],
                    "rateArray": [
                      {"iBitRate": 0, "sDisplayName": "蓝光10M"},
                      {"iBitRate": 4000, "sDisplayName": "蓝光4M"}
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val huya = HuyaPlatform(
            mockClient { req ->
                when (req.url.host) {
                    "mp.huya.com" -> textResponse(req, 200, mpJson)
                    "wup.huya.com" -> throw IOException("simulated WUP outage")
                    else -> textResponse(req, 404, "")
                }
            },
            cookieProvider = { null },
            nowMillisProvider = { fixedNowMillis },
        )

        val stream = huya.resolveStream("555555", null)
        // 尽管 TX 优先级 100 高于 AL 的 50，但 TX 是不可重签的 t=103，必须自动避开选 AL(t=102) 并完成本地重签！
        assertTrue("Expected fallback to resignable AL line, got: ${stream.url}", stream.url.startsWith("http://al.flv.huya.com/src/$streamName.flv?"))
        assertEquals("102", queryValue(stream.url, "t"))
        assertNotNull(queryValue(stream.url, "seqid"))
        assertEquals("蓝光10M", stream.qualityLabel)

        // 同时验证 pickStreamLine 直接调用也会跳过 t=103
        val flvObj = JSONObject(mpJson).getJSONObject("data").getJSONObject("stream").getJSONObject("flv")
        assertEquals("AL", pickStreamLine(flvObj)?.optString("cdnType"))
    }

    // ───────────────────────── 6. Cookie 透传到接口与 WUP，CDN StreamInfo.headers 严格零 Cookie ─────────────────────────

    @Test
    fun cookieAttachedToRoomMpAndWupRequestsButNeverToCdnStreamHeaders() = runTest {
        val uid = 11223344L
        val cookie = "yyuid=888999; udb_uid=888999; udb_passdata=secret_cookie_val"
        val rawStream = "11223344-10057-A-0-1-imgplus"

        val mpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "测试主播", "roomName": "Cookie测试"},
                "stream": {
                  "baseSteamInfoList": [
                    {"sCdnType": "AL", "iWebPriorityRate": 80, "sFlvUrl": "http://al.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "${sampleMpAntiCode("tars_mp", "102")}"}
                  ]
                }
              }
            }
        """.trimIndent()

        val observedCookies = mutableMapOf<String, String?>()
        val client = mockClient { req ->
            val key = "${req.url.host}${req.url.encodedPath}"
            observedCookies[key] = req.header("Cookie")
            when (req.url.host) {
                "www.huya.com" -> textResponse(req, 200, """<html>"profileRoom":666888</html>""", "text/html")
                "mp.huya.com" -> textResponse(req, 200, mpJson)
                "wup.huya.com" -> {
                    val pkt = decodeWupResponse(readRequestBodyBytes(req))!!
                    if (pkt.funcName == HUYA_FUNC_GET_LIVING_INFO) {
                        binaryResponse(
                            req,
                            200,
                            encodeGetLivingInfoResponse(
                                HuyaLivingInfo(
                                    isLiving = true,
                                    presenterUid = uid,
                                    streams = listOf(HuyaWupStreamInfo("AL", streamName = rawStream, flvUrl = "http://al.flv.huya.com/src", webPriorityRate = 80)),
                                    bitRates = listOf(HuyaWupBitRateInfo("原画", 0)),
                                ),
                            ),
                        )
                    } else {
                        binaryResponse(req, 200, encodeGetCdnTokenExResponse(HuyaCdnTokenEx(sampleWupTokenString(), 300)))
                    }
                }
                else -> textResponse(req, 404, "")
            }
        }

        val huya = HuyaPlatform(client, cookieProvider = { cookie }, nowMillisProvider = { fixedNowMillis })
        assertEquals("666888", huya.normalizeRoomId("https://www.huya.com/testslug"))
        val stream = huya.resolveStream("666888", null)

        assertEquals(cookie, observedCookies["www.huya.com/testslug"])
        assertEquals(cookie, observedCookies["mp.huya.com/cache.php"])
        assertEquals(cookie, observedCookies["wup.huya.com/"])

        // 严禁向第三方 CDN 泄漏 Cookie
        assertTrue(stream.headers.keys.none { it.equals("cookie", ignoreCase = true) })
        assertEquals(HUYA_WEB_BASE, stream.headers["Referer"])
        assertTrue(!stream.headers["User-Agent"].isNullOrBlank())
    }

    // ───────────────────────── 7. verifyCredential() 全状态分支 ─────────────────────────

    @Test
    fun verifyCredentialCoversNotSetValidNotLoggedInFailedAndCancellation() = runTest {
        // 1. NotSet：不发请求直接返回 NotSet
        var hitNetwork = false
        val notSetPlatform = HuyaPlatform(
            mockClient { req ->
                hitNetwork = true
                textResponse(req, 200, "{}")
            },
            cookieProvider = { "   " },
        )
        assertEquals(CredentialCheck.NotSet, notSetPlatform.verifyCredential())
        assertFalse(hitNetwork)

        // 2. Valid：返回昵称与 UID 备注，且请求携带 Cookie
        var authRequestCookie: String? = null
        val validPlatform = HuyaPlatform(
            mockClient { req ->
                authRequestCookie = req.header("Cookie")
                assertEquals(HUYA_CHECK_LOGIN_URL, req.url.toString())
                textResponse(
                    req,
                    200,
                    """{"isLogined":true,"userName":"hy_user","uid":12345678,"userNick":"虎牙用户","isHuya":true}""",
                )
            },
            cookieProvider = { "yyuid=12345678; udb_passdata=abc" },
        )
        val valid = validPlatform.verifyCredential()
        assertEquals(CredentialCheck.Valid(who = "虎牙用户", note = "UID 12345678"), valid)
        assertEquals("yyuid=12345678; udb_passdata=abc", authRequestCookie)

        // 3. NotLoggedIn：Cookie 失效或未登录
        val notLoggedInPlatform = HuyaPlatform(
            mockClient { req ->
                textResponse(
                    req,
                    200,
                    """{"isLogined":false,"userName":"","uid":0,"userNick":"","isHuya":true}""",
                )
            },
            cookieProvider = { "yyuid=0" },
        )
        assertEquals(CredentialCheck.NotLoggedIn, notLoggedInPlatform.verifyCredential())

        // 4. Failed：HTTP 错误 / 网络异常 / 响应缺字段
        val httpErrorPlatform = HuyaPlatform(
            mockClient { req -> textResponse(req, 503, "busy") },
            cookieProvider = { "yyuid=1" },
        )
        assertTrue(httpErrorPlatform.verifyCredential() is CredentialCheck.Failed)

        val ioErrorPlatform = HuyaPlatform(
            mockClient { throw IOException("timeout") },
            cookieProvider = { "yyuid=1" },
        )
        assertTrue(ioErrorPlatform.verifyCredential() is CredentialCheck.Failed)

        val malformedPlatform = HuyaPlatform(
            mockClient { req -> textResponse(req, 200, """{"unexpected":1}""") },
            cookieProvider = { "yyuid=1" },
        )
        assertTrue(malformedPlatform.verifyCredential() is CredentialCheck.Failed)

        // 5. CancellationException 必须放行重抛
        val cancelPlatform = HuyaPlatform(
            mockClient { throw CancellationException("cancelled") },
            cookieProvider = { "yyuid=1" },
        )
        var cancelled = false
        try {
            cancelPlatform.verifyCredential()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue("CancellationException must propagate", cancelled)
    }
}
