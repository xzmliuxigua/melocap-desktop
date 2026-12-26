package com.liverec.desktop.platform.huya

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.LiveState
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64

class HuyaWebFallbackAndHardeningTest {

    private val fixedNowMillis = 1_760_000_000_000L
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

    private fun sampleWebHtml(inlineJson: Boolean, state: String = "ON", isReplay: Boolean = false): String {
        val shortWsTime = ((fixedNowMillis / 1000) + 300).toString(16)
        val anti = "wsSecret=abc123&wsTime=$shortWsTime&fm=$sampleFmEncoded&ctype=huya_live&txyp=o%3Acp1%3B&fs=bgct"
        val streamObjJson = """
            {
              "data": [
                {
                  "gameLiveInfo": {
                    "uid": "2367547387",
                    "nick": "Zz1tai姿态",
                    "introduction": "网页回退直播标题",
                    "avatar180": "https://huyaimg.msstatic.com/avatar/test.jpg",
                    "profileRoom": 333003,
                    "bitRate": 20000
                  },
                  "gameStreamInfoList": [
                    {
                      "sCdnType": "TX",
                      "sStreamName": "2367547387-10057-A-0-1-imgplus",
                      "sFlvUrl": "http://tx.flv.huya.com/src",
                      "sFlvUrlSuffix": "flv",
                      "sFlvAntiCode": "$anti",
                      "iWebPriorityRate": 60,
                      "iLineIndex": 1
                    }
                  ]
                }
              ],
              "vMultiStreamInfo": [
                {"sDisplayName": "蓝光20M", "iBitRate": 0},
                {"sDisplayName": "蓝光8M", "iBitRate": 8000}
              ]
            }
        """.trimIndent()
        val streamProp = if (inlineJson) {
            streamObjJson
        } else {
            val b64 = Base64.getEncoder().encodeToString(streamObjJson.toByteArray(Charsets.UTF_8))
            "\"$b64\""
        }
        val isOn = state == "ON" && !isReplay
        val isOff = state == "OFF"
        return """
            <html><script>
            var TT_ROOM_DATA = {"state":"$state","isOn":$isOn,"isOff":$isOff,"isReplay":$isReplay,"id":"2367547387"};
            var hyPlayerConfig = { html5: 1, stream: $streamProp };
            </script></html>
        """.trimIndent()
    }

    @Test
    fun `parseProfileRoomFromPage, parseLiveStatus REPLAY, url-safe base64 and extra antiCode params work`() {
        assertEquals("333003", parseProfileRoomFromPage("""{"profileRoom":333003}"""))
        assertEquals("333003", parseProfileRoomFromPage("""{"profileRoom":"333003"}"""))

        val replayJson = JSONObject("""{"status":200,"data":{"liveStatus":"REPLAY"}}""")
        assertEquals(LiveState.Offline, parseLiveStatus(replayJson))

        // URL-safe base64 (- and _) must decode identically
        val urlSafeRaw = ">>??_test_payload"
        val urlSafeB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(urlSafeRaw.toByteArray(Charsets.UTF_8))
        assertEquals(urlSafeRaw, base64DecodeToString(urlSafeB64))

        // huya_live without explicit t= defaults to t=100, and preserves txyp & ct extra params
        val shortWsTime = ((fixedNowMillis / 1000) + 300).toString(16)
        val anti = "wsSecret=old&wsTime=$shortWsTime&fm=$sampleFmEncoded&ctype=huya_live&txyp=o%3Acp1%3B&ct=987654&fs=bgct"
        val signed = buildAnticodeFromParams(anti, "stream_a", 2367547387L, fixedNowMillis)
        assertNotNull(signed)
        assertTrue(signed!!.contains("t=100"))
        assertTrue(signed.contains("txyp=o%3Acp1%3B"))
        assertTrue(signed.contains("ct=987654"))

        // wupStreamsToCandidates salvages negative webPriorityRate when pcPriorityRate > 0
        val salvaged = wupStreamsToCandidates(
            listOf(
                HuyaWupStreamInfo("TX", streamName = "s1", flvUrl = "http://tx.flv.huya.com/src", webPriorityRate = -1, pcPriorityRate = 50),
                HuyaWupStreamInfo("AL", streamName = "s2", flvUrl = "http://al.flv.huya.com/src", webPriorityRate = -1, pcPriorityRate = 0),
            ),
        )
        assertEquals(1, salvaged.size)
        assertEquals("TX", salvaged[0].cdnType)
        assertEquals(50, salvaged[0].webPriorityRate)
    }

    @Test
    fun `parseHuyaWebPageSnapshot handles both 2026 inline JSON and legacy base64 stream plus REPLAY`() {
        val inlineSnap = parseHuyaWebPageSnapshot(sampleWebHtml(inlineJson = true))
        assertNotNull(inlineSnap)
        assertTrue(inlineSnap!!.liveState is LiveState.Living)
        assertEquals(2367547387L, inlineSnap.presenterUid)
        assertEquals("Zz1tai姿态", inlineSnap.anchorName)
        assertEquals("网页回退直播标题", inlineSnap.roomTitle)
        assertEquals(1, inlineSnap.candidates.size)
        assertEquals(2, inlineSnap.tiers.size)

        val base64Snap = parseHuyaWebPageSnapshot(sampleWebHtml(inlineJson = false))
        assertNotNull(base64Snap)
        assertTrue(base64Snap!!.liveState is LiveState.Living)
        assertEquals(1, base64Snap.candidates.size)

        val replaySnap = parseHuyaWebPageSnapshot(sampleWebHtml(inlineJson = true, state = "REPLAY", isReplay = true))
        assertNotNull(replaySnap)
        assertEquals(LiveState.Offline, replaySnap!!.liveState)
    }

    @Test
    fun `HuyaPlatform falls back to web hyPlayerConfig when mp_huya_com fails and aligns UA with ctype`() = runTest {
        val huya = HuyaPlatform(
            client = mockClient { req ->
                when (req.url.host) {
                    "mp.huya.com" -> textResponse(req, 503, "service unavailable")
                    "wup.huya.com" -> throw IOException("simulated WUP unavailable")
                    "www.huya.com" -> textResponse(req, 200, sampleWebHtml(inlineJson = true), "text/html")
                    else -> textResponse(req, 404, "")
                }
            },
            cookieProvider = { null },
            nowMillisProvider = { fixedNowMillis },
        )

        assertTrue(huya.checkLive("333003") is LiveState.Living)
        val info = huya.roomInfo("333003")
        assertNotNull(info)
        assertEquals("Zz1tai姿态", info!!.anchorName)

        val stream = huya.resolveStream("333003", null)
        assertTrue("Expected tx.flv.huya.com stream, got ${stream.url}", stream.url.startsWith("http://tx.flv.huya.com/src/2367547387-10057-A-0-1-imgplus.flv?"))
        assertTrue("Expected txyp preserved in signed query: ${stream.url}", stream.url.contains("txyp=o%3Acp1%3B"))
        assertEquals("100", queryValue(stream.url, "t"))
        assertEquals(Http.DESKTOP_UA, stream.headers["User-Agent"])
        assertTrue(stream.headers.keys.none { it.equals("cookie", ignoreCase = true) })
    }

    @Test
    fun `HuyaPlatform automatically falls back to retaining -imgplus when stripped HS probe fails`() = runTest {
        val uid = 2367547387L
        val rawStream = "2367547387-10057-A-0-1-imgplus"
        val shortWsTime = ((fixedNowMillis / 1000) + 300).toString(16)
        val anti = "wsSecret=old&wsTime=$shortWsTime&fm=$sampleFmEncoded&ctype=tars_mp&t=102&fs=bgct"
        val mpJson = """
            {
              "status": 200,
              "data": {
                "liveStatus": "ON",
                "profileInfo": {"uid": $uid},
                "liveData": {"nick": "测试", "roomName": "测试间"},
                "stream": {
                  "baseSteamInfoList": [
                    {"sCdnType": "HS", "iWebPriorityRate": 80, "sFlvUrl": "http://hs.flv.huya.com/src", "sStreamName": "$rawStream", "sFlvAntiCode": "$anti"}
                  ]
                }
              }
            }
        """.trimIndent()

        var probedStrippedUrl: String? = null
        val huya = HuyaPlatform(
            client = mockClient { req ->
                when (req.url.host) {
                    "mp.huya.com" -> textResponse(req, 200, mpJson)
                    "wup.huya.com" -> throw IOException("skip wup")
                    else -> textResponse(req, 404, "")
                }
            },
            cookieProvider = { null },
            nowMillisProvider = { fixedNowMillis },
            strippedHsProber = { url, _ ->
                probedStrippedUrl = url
                false // simulate 403/404 on bare stream name
            },
        )

        val stream = huya.resolveStream("333003", null)
        assertNotNull(probedStrippedUrl)
        assertFalse("Probed URL should have stripped -imgplus", probedStrippedUrl!!.contains("-imgplus"))
        assertTrue("Fallback URL must restore -imgplus: ${stream.url}", stream.url.contains("$rawStream.flv?"))
    }
}
