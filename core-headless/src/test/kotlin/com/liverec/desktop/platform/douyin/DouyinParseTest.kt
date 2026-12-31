package com.liverec.desktop.platform.douyin

import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import com.sun.net.httpserver.HttpServer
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DouyinParseTest {

    @Before
    fun resetGlobalStateBefore() {
        DouyinRoomCache.clear()
        DouyinSession.clear()
        DouyinTtwidRefreshCooldown.clear()
        DouyinRealOriginBackoff.clear()
    }

    @After
    fun resetGlobalStateAfter() {
        DouyinRoomCache.clear()
        DouyinSession.clear()
        DouyinTtwidRefreshCooldown.clear()
        DouyinRealOriginBackoff.clear()
    }

    // ───────────────────────── 辅助构造函数 ─────────────────────────

    private fun jsEscape(text: String): String =
        JSONObject.quote(text).let { it.substring(1, it.length - 1) }

    private fun flightTextChunk(hexId: String, payload: String): String {
        val utf8Len = payload.toByteArray(Charsets.UTF_8).size
        return "$hexId:T${utf8Len.toString(16)},$payload"
    }

    private fun wrapPacePush(payload: String): String =
        """<script>self.__pace_f.push([1,"${jsEscape(payload)}"])</script>"""

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun textResponse(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json",
        setCookies: List<String> = emptyList(),
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .apply {
            for (cookie in setCookies) addHeader("Set-Cookie", cookie)
        }
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    /** 生成标准 FLV 字节流：文件头 + 可选脚本/音频/视频(含 HEVC CodecID=12) tag。 */
    private fun buildFlvBytes(
        includeAudio: Boolean = true,
        includeVideo: Boolean = true,
        audioTagCount: Int = 2,
        hevcCodec12: Boolean = true,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        Flv.writeFileHeader(out)
        // 脚本 tag（最小 AMF0 onMetaData）
        Flv.writeTag(out, FlvTag(Flv.TAG_SCRIPT, 0L, byteArrayOf(0x02, 0x00, 0x01, 0x61)), 0L)
        if (includeAudio) {
            repeat(audioTagCount) { idx ->
                // AAC sequence header / frame
                Flv.writeTag(
                    out,
                    FlvTag(Flv.TAG_AUDIO, idx * 20L, byteArrayOf(0xAF.toByte(), if (idx == 0) 0x00 else 0x01, 0x11, 0x90.toByte())),
                    idx * 20L,
                )
            }
        }
        if (includeVideo) {
            // 0x1C = keyframe(1) + Legacy HEVC CodecID=12; 0x17 = keyframe(1) + AVC CodecID=7
            val firstByte = if (hevcCodec12) 0x1C.toByte() else 0x17.toByte()
            Flv.writeTag(
                out,
                FlvTag(Flv.TAG_VIDEO, 40L, byteArrayOf(firstByte, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02)),
                40L,
            )
        }
        return out.toByteArray()
    }

    private fun startLocalServer(
        configure: (HttpServer) -> Unit,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        configure(server)
        server.start()
        return server
    }

    // ───────────────────────── 1. React Flight UTF-8 跨片解引用 ─────────────────────────

    @Test
    fun parseSsrRoomDereferencesMultiByteUtf8FlightChunksWithoutNewlines() {
        // 含中文、4 字节 Emoji（🔥 = 4 UTF-8 bytes / 2 UTF-16 chars），且连续 T 块之间严格无 \n
        val streamData13 = JSONObject().apply {
            put("common", JSONObject().put("title", "高码率中文原画🔥直播"))
            put(
                "data",
                JSONObject().apply {
                    put(
                        "origin",
                        JSONObject().apply {
                            put(
                                "main",
                                JSONObject().apply {
                                    put("flv", "https://pull.douyinliving.com/stage/stream-100_or4.flv?expire=1900000000&sign=orig1")
                                    put("hls", "https://pull.douyinliving.com/stage/stream-100_or4.m3u8?expire=1900000000&sign=orig1")
                                    put(
                                        "sdk_params",
                                        """{"vbitrate":"20048000","VCodec":"H264","resolution":"1920x1080","fps":60,"drType":"sdr"}""",
                                    )
                                },
                            )
                            put(
                                "backup",
                                JSONObject().apply {
                                    put("flv", "https://backup.douyinliving.com/stage/stream-100_or4.flv?expire=1900000000&sign=orig2")
                                    // 故意缺失 sdk_params 以验证继承 main
                                },
                            )
                        },
                    )
                    put(
                        "ao",
                        JSONObject().apply {
                            put(
                                "main",
                                JSONObject().apply {
                                    put("flv", "https://pull.douyinliving.com/stage/stream-100.flv?expire=1900000000&only_audio=1&sign=raw1")
                                    put("hls", "")
                                },
                            )
                        },
                    )
                },
            )
        }.toString()

        // 第二个连续 T 块 $14（用于 pull_datas 双屏流），紧跟 $13 后无任何换行符
        val streamData14 = JSONObject().apply {
            put("common", JSONObject().put("desc", "副机位中文🎥"))
            put(
                "data",
                JSONObject().apply {
                    put(
                        "xuhd",
                        JSONObject().apply {
                            put(
                                "main",
                                JSONObject().apply {
                                    put("flv", "https://pull.douyinliving.com/stage/stream-100_xuhd.flv?expire=1900000000&sign=xuhd1")
                                    put("sdk_params", """{"vbitrate":12000000,"VCodec":"bytevc1","resolution":"1920x1080","fps":"60.0","drType":"hdr10"}""")
                                },
                            )
                        },
                    )
                },
            )
        }.toString()

        val roomStoreRow = JSONObject().apply {
            put(
                "state",
                JSONObject().put(
                    "roomStore",
                    JSONObject().put(
                        "roomInfo",
                        JSONObject().put(
                            "room",
                            JSONObject().apply {
                                put("id_str", "7450123456789012345")
                                put("status", 2)
                                put("title", "测试中文房间🔥")
                                put("owner", JSONObject().put("nickname", "测试主播").put("web_rid", "645268872452"))
                                put(
                                    "stream_url",
                                    JSONObject().apply {
                                        put("flv_pull_url", JSONObject().put("FULL_HD1", "https://pull.douyinliving.com/stage/stream-100_uhd.flv?expire=1900000000&sign=uhd1"))
                                        put(
                                            "live_core_sdk_data",
                                            JSONObject().apply {
                                                put(
                                                    "pull_data",
                                                    JSONObject().apply {
                                                        put("stream_data", "\$13")
                                                        put(
                                                            "options",
                                                            JSONObject().put(
                                                                "qualities",
                                                                // 故意隐藏 origin，模拟实盘常见形态
                                                                JSONArray().put(
                                                                    JSONObject().put("sdk_key", "uhd").put("v_bit_rate", 8000000).put("disable", 0),
                                                                ),
                                                            ),
                                                        )
                                                    },
                                                )
                                                put(
                                                    "pull_datas",
                                                    JSONObject().put(
                                                        "cam2",
                                                        JSONObject().put("stream_data", "\$14"),
                                                    ),
                                                )
                                            },
                                        )
                                    },
                                )
                            },
                        ),
                    ),
                ),
            )
        }.toString()

        // 模拟单次 push 内连续两个 T 块无换行，且跨多个 push 分段（包括将 $13 拆进两次 push 拼接）
        val combinedTChunks = flightTextChunk("13", streamData13) + flightTextChunk("14", streamData14)
        val splitAt = combinedTChunks.length / 2
        val html = buildString {
            append("<html><body>")
            append("""<script>self.__pace_f.push([0])</script>""")
            append(wrapPacePush("a:$roomStoreRow")) // 无尾换行，直接接下一个 push
            append(wrapPacePush(combinedTChunks.substring(0, splitAt)))
            append(wrapPacePush(combinedTChunks.substring(splitAt)))
            append("</body></html>")
        }

        val room = parseSsrRoom(html)
        assertNotNull(room)
        assertTrue(room!!.isLiving)
        assertEquals("7450123456789012345", room.roomId)
        assertEquals("645268872452", room.webRid)

        val ranked = rankDouyinStreamCandidates(room, requested = null)
        assertTrue(ranked.size >= 4)
        // 1) real_origin (ao 去 only_audio=1) 排第一
        assertEquals(DOUYIN_KEY_REAL_ORIGIN, ranked[0].key)
        assertEquals("https://pull.douyinliving.com/stage/stream-100.flv?expire=1900000000&sign=raw1", ranked[0].url)
        // 2) origin.main 排第二，且 sdk_params 正确解析数字串 vbitrate 与归一化 VCodec
        assertEquals("origin", ranked[1].key)
        assertFalse(ranked[1].isBackup)
        assertEquals(20_048_000L, ranked[1].sdkParams.vbitrate)
        assertEquals("avc", ranked[1].sdkParams.vCodec)
        assertEquals("1920x1080", ranked[1].sdkParams.resolution)
        assertEquals(60.0, ranked[1].sdkParams.fps!!, 0.01)
        assertEquals("sdr", ranked[1].sdkParams.drType)
        // 3) origin.backup 排第三，且完整继承 main 的 sdk_params
        assertEquals("origin", ranked[2].key)
        assertTrue(ranked[2].isBackup)
        assertEquals(20_048_000L, ranked[2].sdkParams.vbitrate)
        assertEquals("avc", ranked[2].sdkParams.vCodec)
        assertEquals("1920x1080", ranked[2].sdkParams.resolution)
        // 4) pull_datas 解引用 $14 产出的 xuhd（bytevc1 归一化为 hevc）排第四
        assertEquals("xuhd", ranked[3].key)
        assertEquals("hevc", ranked[3].sdkParams.vCodec)
        assertEquals(12_000_000L, ranked[3].sdkParams.vbitrate)
        assertEquals("hdr10", ranked[3].sdkParams.drType)
    }

    // ───────────────────────── 2. stream_data 细节：disable / pull-cold / 阶梯映射 / 原生非 _or4 ─────────────────────────

    @Test
    fun streamDataHandlesHiddenOriginDisableFlagsAllDisabledFallbackColdHlsAndQualityLadder() {
        val streamData = JSONObject().put(
            "data",
            JSONObject().apply {
                // origin 不在 options.qualities 中（被隐藏），但带 _or4.
                put(
                    "origin",
                    JSONObject().apply {
                        put(
                            "main",
                            JSONObject()
                                .put("flv", "https://pull.example.com/s_or4.flv?sign=1")
                                .put("hls", "https://pull-cold-f5.douyincdn.com/s_or4.m3u8?sign=1")
                                .put("sdk_params", """{"vbitrate":19500000,"VCodec":"avc1"}"""),
                        )
                        put(
                            "backup",
                            JSONObject()
                                .put("flv", "https://backup.example.com/s_or4.flv?sign=2")
                                .put("hls", "https://pull-hls-l11.douyincdn.com/s_or4.m3u8?sign=2"),
                        )
                    },
                )
                // xuhd 被 disable=1 标记，存在其他可用视频档时应跳过
                put(
                    "xuhd",
                    JSONObject().put(
                        "main",
                        JSONObject().put("flv", "https://pull.example.com/s_xuhd.flv?sign=3"),
                    ),
                )
                // uhd 无 sdk_params，应由 options.qualities.v_bit_rate 兜底
                put(
                    "uhd",
                    JSONObject().put(
                        "main",
                        JSONObject()
                            .put("flv", "https://pull.example.com/s_uhd.flv?sign=4")
                            .put("sdk_params", "{}"),
                    ),
                )
                put("hd", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_hd.flv?sign=5")))
                put("sd", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_sd.flv?sign=6")))
                put("ld", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_ld.flv?sign=7")))
                put("md", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_md.flv?sign=8")))
                put(
                    "ao",
                    JSONObject().apply {
                        put("main", JSONObject().put("flv", "https://pull.example.com/s.flv?only_audio=1&sign=a1"))
                        put("backup", JSONObject().put("flv", "https://backup.example.com/s.flv?sign=a2&only_audio=1"))
                    },
                )
            },
        ).toString()

        val reflowJson = JSONObject().put(
            "data",
            JSONObject().put(
                "room",
                JSONObject().apply {
                    put("id_str", "7450123456789000001")
                    put("status", 2)
                    put(
                        "stream_url",
                        JSONObject().apply {
                            put("flv_pull_url", JSONObject().put("FULL_HD1", "https://pull.example.com/legacy_uhd.flv"))
                            put(
                                "live_core_sdk_data",
                                JSONObject().put(
                                    "pull_data",
                                    JSONObject().apply {
                                        put("stream_data", streamData)
                                        put(
                                            "options",
                                            JSONObject().put(
                                                "qualities",
                                                JSONArray()
                                                    .put(JSONObject().put("sdk_key", "xuhd").put("v_bit_rate", 14000000).put("disable", 1))
                                                    .put(JSONObject().put("sdk_key", "uhd").put("v_bit_rate", 8000000).put("disable", 0)),
                                            ),
                                        )
                                    },
                                ),
                            )
                        },
                    )
                },
            ),
        ).toString()

        val room = parseReflowRoom(reflowJson)!!
        val autoRanked = rankDouyinStreamCandidates(room, requested = null)

        // 被 disable=1 的 xuhd 已被跳过
        assertFalse(autoRanked.any { it.key == "xuhd" })
        // uhd 兜底拿到 options.qualities.v_bit_rate
        assertEquals(8_000_000L, autoRanked.first { it.key == "uhd" }.sdkParams.vbitrate)
        // 有序候选链：real_origin(main -> backup) -> origin.main -> origin.backup -> uhd -> flv_pull_url(FULL_HD1) -> ...
        assertEquals(DOUYIN_KEY_REAL_ORIGIN, autoRanked[0].key)
        assertFalse(autoRanked[0].isBackup)
        assertEquals(DOUYIN_KEY_REAL_ORIGIN, autoRanked[1].key)
        assertTrue(autoRanked[1].isBackup)
        assertEquals("origin", autoRanked[2].key)
        assertFalse(autoRanked[2].isBackup)
        assertEquals("origin", autoRanked[3].key)
        assertTrue(autoRanked[3].isBackup)
        assertEquals("uhd", autoRanked[4].key)
        assertEquals("FULL_HD1", autoRanked[5].key)

        // 冷节点 HLS（pull-cold-*）必须排在正常 HLS 之后
        val hlsOnly = autoRanked.filter { it.format == StreamFormat.TS }
        assertEquals(2, hlsOnly.size)
        assertFalse(hlsOnly[0].isColdHls)
        assertTrue(hlsOnly[1].isColdHls)
        assertTrue(hlsOnly[1].url.contains("pull-cold-"))

        // 画质阶梯：蓝光(4)跳过 real_origin 和 origin，锁定 uhd
        val bluRay = rankDouyinStreamCandidates(room, requested = 4)
        assertEquals("uhd", bluRay.first().key)
        assertFalse(bluRay.any { it.isRealOriginDerived || it.key == "origin" })

        // 超清(3) -> hd，高清(2) -> sd，标清(1) -> ld（且 md 在其后）
        assertEquals("hd", pickDouyinStream(room, requested = 3)?.key)
        assertEquals("sd", pickDouyinStream(room, requested = 2)?.key)
        val sd1Ranked = rankDouyinStreamCandidates(room, requested = 1)
        assertEquals("ld", sd1Ranked[0].key)
        assertEquals("md", sd1Ranked[1].key)

        // 原生无 _or4. 的 origin.main.flv 应排第一（优先于 real_origin）
        val nativeOriginData = JSONObject().put(
            "data",
            JSONObject()
                .put("origin", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/stream-native.flv?sign=1")))
                .put("ao", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/stream-native-ao.flv?only_audio=1&sign=2"))),
        ).toString()
        val nativeJson = JSONObject().put(
            "data",
            JSONObject().put(
                "room",
                JSONObject()
                    .put("id_str", "7450123456789000002")
                    .put("status", 2)
                    .put(
                        "stream_url",
                        JSONObject().put(
                            "live_core_sdk_data",
                            JSONObject().put("pull_data", JSONObject().put("stream_data", nativeOriginData)),
                        ),
                    ),
            ),
        ).toString()
        val nativeRoom = parseReflowRoom(nativeJson)!!
        val nativeRanked = rankDouyinStreamCandidates(nativeRoom, requested = 5)
        assertEquals("origin", nativeRanked.first().key)
        assertFalse(nativeRanked.first().isRealOriginDerived)
    }

    @Test
    fun allDisabledQualitiesRetainVideoStreamsAndNeverFallBackToRawAo() {
        val streamData = JSONObject().put(
            "data",
            JSONObject()
                .put("uhd", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_uhd.flv")))
                .put("hd", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_hd.flv")))
                // 无 only_audio=1 的裸 ao（或仅含 only_audio=1 的 ao）绝不能混入常规视频候选
                .put("ao", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_ao_only.flv"))),
        ).toString()

        val reflowJson = JSONObject().put(
            "data",
            JSONObject().put(
                "room",
                JSONObject()
                    .put("id_str", "7450123456789000003")
                    .put("status", 2)
                    .put(
                        "stream_url",
                        JSONObject().put(
                            "live_core_sdk_data",
                            JSONObject().put(
                                "pull_data",
                                JSONObject()
                                    .put("stream_data", streamData)
                                    .put(
                                        "options",
                                        JSONObject().put(
                                            "qualities",
                                            JSONArray()
                                                .put(JSONObject().put("sdk_key", "uhd").put("disable", 1))
                                                .put(JSONObject().put("sdk_key", "hd").put("disable", 2)),
                                        ),
                                    ),
                            ),
                        ),
                    ),
            ),
        ).toString()

        val room = parseReflowRoom(reflowJson)!!
        val ranked = rankDouyinStreamCandidates(room, requested = null)
        assertEquals(2, ranked.size)
        assertEquals("uhd", ranked[0].key)
        assertEquals("hd", ranked[1].key)
        assertFalse(ranked.any { it.url.contains("s_ao_only") || isAudioOnlyStreamUrl(it.url) })
    }

    // ───────────────────────── 3. ao 全位置剥离 only_audio=1 ─────────────────────────

    @Test
    fun stripOnlyAudioParamHandlesAllPositionsAndPreservesSignatureVerbatim() {
        // 唯一参数
        assertEquals(
            "https://cdn.douyin.com/live/stream-1.flv",
            stripOnlyAudioParam("https://cdn.douyin.com/live/stream-1.flv?only_audio=1"),
        )
        // 首参数（保留特殊编码签名原样不变）
        assertEquals(
            "https://cdn.douyin.com/live/stream-1.flv?expire=1760000000&sign=AbC%2F%3D+123",
            stripOnlyAudioParam("https://cdn.douyin.com/live/stream-1.flv?only_audio=1&expire=1760000000&sign=AbC%2F%3D+123"),
        )
        // 中间参数
        assertEquals(
            "https://cdn.douyin.com/live/stream-1.flv?wsSecret=deadbeef&wsTime=6789abcd",
            stripOnlyAudioParam("https://cdn.douyin.com/live/stream-1.flv?wsSecret=deadbeef&only_audio=1&wsTime=6789abcd"),
        )
        // 尾参数
        assertEquals(
            "https://cdn.douyin.com/live/stream-1.flv?wsSecret=deadbeef&wsTime=6789abcd",
            stripOnlyAudioParam("https://cdn.douyin.com/live/stream-1.flv?wsSecret=deadbeef&wsTime=6789abcd&only_audio=1"),
        )
        // 相似参数名绝不误删；无 only_audio=1 返回 null
        assertNull(stripOnlyAudioParam("https://cdn.douyin.com/live/stream-1.flv?not_only_audio=1&only_audio=0&sign=x"))

        // 表层 flv_pull_url 中即便混入 ao 或 only_audio=1 也绝对不会被选作常规视频流
        val picked = pickDouyinStream(
            flvPullUrl = mapOf(
                "ao" to "https://cdn.douyin.com/live/s.flv?only_audio=1",
                "ORIGIN" to "https://cdn.douyin.com/live/s.flv?expire=1&only_audio=1&sign=x",
                "FULL_HD1" to "https://cdn.douyin.com/live/s_uhd.flv?expire=1&sign=y",
            ),
            hlsPullUrlMap = emptyMap(),
            requested = null,
        )
        assertEquals("FULL_HD1", picked?.key)
    }

    // ───────────────────────── 4. ORIGION / 未知高键 / 短链 L141 修复 ─────────────────────────

    @Test
    fun supportsOrigionSpellingUnknownHighKeysAndShortLinkReturnNullFix() {
        assertEquals(5, DOUYIN_QUALITY_LEVELS["ORIGION"])
        assertEquals(5, DOUYIN_QUALITY_LEVELS["ORIGIN"])
        assertEquals(5, DOUYIN_QUALITY_LEVELS["origin"])
        assertEquals(4, DOUYIN_QUALITY_LEVELS["UHD"])
        assertEquals(4, DOUYIN_QUALITY_LEVELS["XUHD"])

        val origionPicked = pickDouyinStream(
            mapOf("FULL_HD1" to "https://f/uhd.flv", "ORIGION" to "https://f/origion.flv"),
            emptyMap(),
            requested = null,
        )
        assertEquals("ORIGION", origionPicked?.key)
        assertEquals(5, origionPicked?.level)

        // 未知高画质键不能被白名单静默丢弃：在自动/原画下胜过 FULL_HD1；在蓝光(4)下精准命中 FULL_HD1
        val unknownMap = mapOf("FULL_HD1" to "https://f/uhd.flv", "ORIGION_8K_PRO" to "https://f/8k.flv")
        assertEquals("ORIGION_8K_PRO", pickDouyinStream(unknownMap, emptyMap(), requested = null)?.key)
        assertEquals("FULL_HD1", pickDouyinStream(unknownMap, emptyMap(), requested = 4)?.key)

        // 短链落地页未抠到 webRid 时应立即 return null，不再多跳
        var locationCalls = 0
        val resolved = resolveDouyinRoomId(
            "https://v.douyin.com/deadBEEF/",
            locationOf = {
                locationCalls++
                "https://www.iesdouyin.com/share/live/7450123456789012345"
            },
            landingOf = { "<html>no webRid here</html>" },
        )
        assertNull(resolved)
        assertEquals(1, locationCalls)
    }

    // ───────────────────────── 5. rtm_expr_tag=reflow_room_info 放行 vs 真回放拦截 ─────────────────────────

    @Test
    fun allowsNormalLiveWithReflowRoomInfoTagAndBlocksRealReplayOrFinishedRooms() {
        fun buildReflow(
            status: Int = 2,
            isReplay: Boolean? = null,
            finishReason: Int? = null,
            finishTime: Long? = null,
            lastPingTime: Long? = null,
        ): DouyinRoom {
            val room = JSONObject().apply {
                put("id_str", "7450123456789000010")
                put("status", status)
                if (isReplay != null) put("is_replay", isReplay)
                if (finishReason != null) put("finish_reason", finishReason)
                if (finishTime != null) put("finish_time", finishTime)
                if (lastPingTime != null) put("last_ping_time", lastPingTime)
                put(
                    "stream_url",
                    JSONObject().put(
                        "flv_pull_url",
                        JSONObject().put(
                            "FULL_HD1",
                            "https://pull.douyincdn.com/stage/stream-1_uhd.flv?rtm_expr_tag=reflow_room_info&expire=1900000000",
                        ),
                    ),
                )
            }
            val json = JSONObject().put("data", JSONObject().put("room", room)).toString()
            return parseReflowRoom(json)!!
        }

        // 正常直播即便 URL 带 rtm_expr_tag=reflow_room_info 也必须放行！
        val normalLive = buildReflow(status = 2, isReplay = false, finishReason = 0, finishTime = 0L)
        assertTrue(normalLive.isLiving)
        assertNotNull(pickDouyinStream(normalLive, requested = null))

        // finish_time > 0 但 last_ping_time >= finish_time（续播/心跳更晚）仍视为在播
        val resumedLive = buildReflow(status = 2, finishTime = 1_700_000_100L, lastPingTime = 1_700_000_200L)
        assertTrue(resumedLive.isLiving)

        // 以下 5 种均必须判为下播/回放
        assertFalse(buildReflow(status = 4).isLiving)
        assertFalse(buildReflow(status = 2, isReplay = true).isLiving)
        assertFalse(buildReflow(status = 2, finishReason = 1).isLiving)
        assertFalse(buildReflow(status = 2, finishTime = 1_700_000_100L, lastPingTime = null).isLiving)
        assertFalse(buildReflow(status = 2, finishTime = 1_700_000_200L, lastPingTime = 1_700_000_100L).isLiving)
    }

    // ───────────────────────── 6. 本地 HTTP Server：real_origin 预检、回退、10 分钟退避与 CDN 无 Cookie ─────────────────────────

    @Test
    fun realOriginProbePassesOnVideoFrameAndStripsCookieFromCdnHeaders() = runTest {
        val receivedCdnHeaders = CopyOnWriteArrayList<Map<String, String>>()
        val server = startLocalServer { http ->
            http.createContext("/real-ok.flv") { exchange ->
                val map = LinkedHashMap<String, String>()
                exchange.requestHeaders.forEach { (k, v) -> map[k.lowercase()] = v.joinToString("; ") }
                receivedCdnHeaders.add(map)
                val flv = buildFlvBytes(includeAudio = true, includeVideo = true, hevcCodec12 = true)
                exchange.sendResponseHeaders(200, 0) // chunked 模拟持续直播流
                exchange.responseBody.use { out ->
                    out.write(flv)
                    out.flush()
                }
            }
        }
        try {
            val port = server.address.port
            val base = "http://127.0.0.1:$port"
            val roomJson = buildReflowRoomJsonWithRealOrigin(
                aoMainUrl = "$base/real-ok.flv?expire=1900000000&sign=s1&only_audio=1",
                originMainUrl = "$base/origin_or4.flv?expire=1900000000&sign=s2",
            )

            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    when (req.url.host) {
                        "webcast.amemv.com" -> textResponse(req, 200, roomJson)
                        "ttwid.bytedance.com" -> textResponse(req, 200, "{}", setCookies = listOf("ttwid=1%7Cmock_ttwid_value_0001; Path=/"))
                        else -> chain.proceed(req)
                    }
                }
                .build()

            val platform = DouyinPlatform(
                client = client,
                nowMillis = { 100_000L },
                cookieProvider = { "sessionid=SUPER_SECRET_ACCOUNT_COOKIE; ttwid=1%7Cuser_ttwid_123456" },
                realOriginProbeTimeoutMillis = 2_000L,
                realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
                realOriginProber = ::probeDouyinRealOrigin,
            )

            val stream = platform.resolveStream("room:7450123456789000099", quality = null)
            assertEquals("$base/real-ok.flv?expire=1900000000&sign=s1", stream.url)
            assertEquals(StreamFormat.FLV, stream.format)
            assertEquals("原画", stream.qualityLabel)
            assertEquals(DOUYIN_UA, stream.headers["User-Agent"])
            assertEquals(DOUYIN_REFERER, stream.headers["Referer"])
            assertFalse(stream.headers.keys.any { it.equals("Cookie", ignoreCase = true) })

            // 验证实际发往 CDN 的预检请求也严格无 Cookie，且携带 UA + Referer
            assertEquals(1, receivedCdnHeaders.size)
            assertEquals(DOUYIN_UA, receivedCdnHeaders[0]["user-agent"])
            assertEquals(DOUYIN_REFERER, receivedCdnHeaders[0]["referer"])
            assertNull(receivedCdnHeaders[0]["cookie"])
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun realOriginProbeFallsBackOnAudioOnlyAnd403AndRespectsTenMinuteBackoff() = runTest {
        val audioOnlyHits = AtomicInteger(0)
        val forbiddenHits = AtomicInteger(0)
        val nonFlvHits = AtomicInteger(0)

        val server = startLocalServer { http ->
            // 1. 纯音频流（只发音频 tag 后 EOF）
            http.createContext("/audio-only.flv") { exchange ->
                audioOnlyHits.incrementAndGet()
                val flv = buildFlvBytes(includeAudio = true, includeVideo = false, audioTagCount = 4)
                exchange.sendResponseHeaders(200, flv.size.toLong())
                exchange.responseBody.use { it.write(flv) }
            }
            // 2. HTTP 403
            http.createContext("/forbidden.flv") { exchange ->
                forbiddenHits.incrementAndGet()
                val msg = "Forbidden".toByteArray()
                exchange.sendResponseHeaders(403, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
            }
            // 3. 非 FLV 响应
            http.createContext("/not-flv.flv") { exchange ->
                nonFlvHits.incrementAndGet()
                val msg = "<html>not an flv stream</html>".toByteArray()
                exchange.sendResponseHeaders(200, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
            }
        }

        try {
            val port = server.address.port
            val base = "http://127.0.0.1:$port"
            var clock = 1_000_000L

            // 场景 A：纯音频 real_origin -> 立即回退 origin.main.flv，且 10 分钟内跳过预检
            val roomAudioOnly = buildReflowRoomJsonWithRealOrigin(
                aoMainUrl = "$base/audio-only.flv?only_audio=1&sign=a",
                originMainUrl = "$base/origin_or4.flv?sign=b",
            )
            val clientA = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.url.host == "webcast.amemv.com") textResponse(req, 200, roomAudioOnly)
                    else if (req.url.host == "ttwid.bytedance.com") textResponse(req, 200, "{}", setCookies = listOf("ttwid=1%7Ctest_ttwid_aaaa"))
                    else chain.proceed(req)
                }
                .build()

            val platformA = DouyinPlatform(
                client = clientA,
                nowMillis = { clock },
                cookieProvider = { null },
                realOriginProbeTimeoutMillis = 1_500L,
                realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
                realOriginProber = ::probeDouyinRealOrigin,
            )

            val first = platformA.resolveStream("room:7450123456789000101", quality = QUALITY_AUTO)
            assertEquals("$base/origin_or4.flv?sign=b", first.url)
            assertEquals("原画", first.qualityLabel)
            assertEquals(1, audioOnlyHits.get())

            // 5 分钟后再次取流：仍在 10 分钟退避期内，不再探测 real_origin
            clock += 5 * 60 * 1000L
            DouyinRoomCache.clear()
            val second = platformA.resolveStream("room:7450123456789000101", quality = QUALITY_AUTO)
            assertEquals("$base/origin_or4.flv?sign=b", second.url)
            assertEquals(1, audioOnlyHits.get())

            // 满 10 分钟后退避解除：再次探测 real_origin
            clock += 5 * 60 * 1000L + 1L
            DouyinRoomCache.clear()
            val third = platformA.resolveStream("room:7450123456789000101", quality = QUALITY_AUTO)
            assertEquals("$base/origin_or4.flv?sign=b", third.url)
            assertEquals(2, audioOnlyHits.get())

            // 场景 B：403 + backup 非 FLV -> 连续失败回退 origin.main.flv
            val room403 = buildReflowRoomJsonWithRealOrigin(
                aoMainUrl = "$base/forbidden.flv?only_audio=1&sign=c",
                aoBackupUrl = "$base/not-flv.flv?only_audio=1&sign=d",
                originMainUrl = "$base/origin_b_or4.flv?sign=e",
            )
            val clientB = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.url.host == "webcast.amemv.com") textResponse(req, 200, room403)
                    else chain.proceed(req)
                }
                .build()
            val platformB = DouyinPlatform(
                client = clientB,
                nowMillis = { clock },
                cookieProvider = { null },
                realOriginProbeTimeoutMillis = 1_500L,
                realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
                realOriginProber = ::probeDouyinRealOrigin,
            )
            val fallbackB = platformB.resolveStream("room:7450123456789000102", quality = 5)
            assertEquals("$base/origin_b_or4.flv?sign=e", fallbackB.url)
            assertEquals(1, forbiddenHits.get())
            assertEquals(1, nonFlvHits.get())
            assertTrue(DouyinRealOriginBackoff.isBackedOff("room:7450123456789000102", clock))

            // 场景 C：手选蓝光(4) 跳过 real_origin 与 origin，不触发预检，直接返回蓝光档
            DouyinRoomCache.clear()
            val bluRay = platformB.resolveStream("room:7450123456789000103", quality = 4)
            assertEquals("https://pull.example.com/uhd.flv", bluRay.url)
            assertEquals("蓝光", bluRay.qualityLabel)
            assertEquals(1, forbiddenHits.get())
            assertEquals(1, nonFlvHits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun realOriginProbeTimesOutOnSlowDripAudioOnlyStreamWithinBudget() = runTest {
        val server = startLocalServer { http ->
            http.createContext("/slow-audio.flv") { exchange ->
                val headerAndOneAudio = buildFlvBytes(includeAudio = true, includeVideo = false, audioTagCount = 1)
                exchange.sendResponseHeaders(200, 0)
                try {
                    exchange.responseBody.use { out ->
                        out.write(headerAndOneAudio)
                        out.flush()
                        // 持续慢滴音频包，永不发视频帧，等待客户端按总超时中断
                        repeat(20) { idx ->
                            Thread.sleep(150)
                            val tag = ByteArrayOutputStream()
                            Flv.writeTag(
                                tag,
                                FlvTag(Flv.TAG_AUDIO, (idx + 2) * 150L, byteArrayOf(0xAF.toByte(), 0x01, 0x22, 0x33)),
                                (idx + 2) * 150L,
                            )
                            out.write(tag.toByteArray())
                            out.flush()
                        }
                    }
                } catch (_: Exception) {
                    // 客户端 cancel 断开是预期行为
                }
            }
        }
        try {
            val port = server.address.port
            val start = System.nanoTime()
            val result = probeDouyinRealOrigin(
                client = OkHttpClient(),
                url = "http://127.0.0.1:$port/slow-audio.flv",
                maxProbeMillis = 600L,
            )
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            assertTrue(result is RealOriginProbeResult.Failure)
            assertTrue("预检超时预算应快速返回，实际耗时=${elapsedMs}ms", elapsedMs < 2_500L)
        } finally {
            server.stop(0)
        }
    }

    // ───────────────────────── 7. ttwid 注册、匿名 _hd 720p 降级桶自愈与 SSR→reflow 补全 ─────────────────────────

    @Test
    fun anonymousHdBucketRefreshesTtwidWithCooldownAndOnlyAdoptsOnUpgrade() = runTest {
        var clock = 500_000L
        val registerCalls = AtomicInteger(0)
        val seenRegisterBodies = CopyOnWriteArrayList<String>()
        val seenPageCookies = CopyOnWriteArrayList<String>()
        val seenPageReferers = CopyOnWriteArrayList<String>()

        fun makeSsrHtml(originUrl: String, includeUhd: Boolean): String {
            val data = JSONObject().apply {
                put("origin", JSONObject().put("main", JSONObject().put("flv", originUrl)))
                if (includeUhd) {
                    put("uhd", JSONObject().put("main", JSONObject().put("flv", "https://pull.example.com/s_uhd.flv")))
                }
            }
            val streamData = JSONObject().put("data", data).toString()
            val room = JSONObject()
                .put("id_str", "7450123456789000201")
                .put("status", 2)
                .put("title", "降级桶测试")
                .put("owner", JSONObject().put("nickname", "主播").put("web_rid", "335610475439"))
                .put(
                    "stream_url",
                    JSONObject().put(
                        "live_core_sdk_data",
                        JSONObject().put("pull_data", JSONObject().put("stream_data", "\$13")),
                    ),
                )
            val row = JSONObject().put("roomStore", JSONObject().put("roomInfo", JSONObject().put("room", room))).toString()
            return "<html>${wrapPacePush("a:$row")}${wrapPacePush(flightTextChunk("13", streamData))}</html>"
        }

        val badBucketHtml = makeSsrHtml("https://pull.example.com/stream-1_hd.flv?sign=bad", includeUhd = false)
        val upgradedHtml = makeSsrHtml("https://pull.example.com/stream-1_or4.flv?sign=good", includeUhd = true)

        val client = mockClient { req ->
            when (req.url.host) {
                "ttwid.bytedance.com" -> {
                    val buf = Buffer()
                    req.body?.writeTo(buf)
                    seenRegisterBodies.add(buf.readUtf8())
                    val n = registerCalls.incrementAndGet()
                    textResponse(
                        req,
                        200,
                        """{"status_code":0}""",
                        setCookies = listOf("ttwid=1%7Canonymous_ttwid_token_$n; Path=/; Domain=.douyin.com"),
                    )
                }
                "live.douyin.com" -> {
                    val cookie = req.header("Cookie").orEmpty()
                    seenPageCookies.add(cookie)
                    seenPageReferers.add(req.header("Referer").orEmpty())
                    val html = if (cookie.contains("anonymous_ttwid_token_2")) upgradedHtml else badBucketHtml
                    textResponse(req, 200, html, "text/html")
                }
                else -> textResponse(req, 404, "not found")
            }
        }

        val room = loadDouyinRoom(
            client = client,
            roomId = "web:335610475439",
            nowMillis = { clock },
            cookieProvider = { null },
        )
        assertNotNull(room)
        // 第 1 次 register 拿 token_1 -> 命中 _hd 桶 -> 第 2 次 register 拿 token_2 -> 重试升级成功！
        assertEquals(2, registerCalls.get())
        assertEquals(DOUYIN_TTWID_REGISTER_BODY, seenRegisterBodies.first())
        assertTrue(seenPageReferers.all { it == DOUYIN_REFERER })
        assertTrue(seenPageCookies[0].contains("ttwid=1%7Canonymous_ttwid_token_1"))
        assertTrue(seenPageCookies[1].contains("ttwid=1%7Canonymous_ttwid_token_2"))
        assertFalse(isDouyinHdDowngradeBucket(room!!))
        assertEquals("https://pull.example.com/stream-1_or4.flv?sign=good", pickDouyinStream(room, requested = null)?.url)

        // 60s 冷却期内再遇 _hd 桶，不再刷新 ttwid
        DouyinRoomCache.clear()
        val alwaysBadClient = mockClient { req ->
            when (req.url.host) {
                "ttwid.bytedance.com" -> {
                    registerCalls.incrementAndGet()
                    textResponse(req, 200, "{}", setCookies = listOf("ttwid=1%7Cshould_not_be_called"))
                }
                "live.douyin.com" -> textResponse(req, 200, badBucketHtml, "text/html")
                else -> textResponse(req, 404, "not found")
            }
        }
        clock += 30_000L
        val cooledRoom = loadDouyinRoom(
            client = alwaysBadClient,
            roomId = "web:335610475439",
            nowMillis = { clock },
            cookieProvider = { null },
        )
        assertNotNull(cooledRoom)
        assertEquals(2, registerCalls.get()) // 冷却期内未再次调用 register

        // 有用户登录 Cookie 时绝不触发匿名 _hd 桶刷新重试
        DouyinRoomCache.clear()
        clock += 120_000L
        val loggedInRoom = loadDouyinRoom(
            client = alwaysBadClient,
            roomId = "web:335610475439",
            nowMillis = { clock },
            cookieProvider = { "sessionid=user_logged_in; ttwid=1%7Cuser_own_ttwid_9999" },
        )
        assertNotNull(loggedInRoom)
        assertEquals(2, registerCalls.get())

        // 冷却期结束后重试若依然命中 _hd 桶（无升级），保留原结果且不崩溃
        DouyinRoomCache.clear()
        clock += 120_000L
        val stillBadRoom = loadDouyinRoom(
            client = alwaysBadClient,
            roomId = "web:335610475439",
            nowMillis = { clock },
            cookieProvider = { null },
        )
        assertNotNull(stillBadRoom)
        assertEquals(3, registerCalls.get())
        assertTrue(isDouyinHdDowngradeBucket(stillBadRoom!!))

        // 用户 Cookie 不含 ttwid 时，自动补充已缓存 ttwid（不覆盖原 Cookie）
        DouyinSession.clear()
        val capturedPartialCookies = CopyOnWriteArrayList<String>()
        val partialCookieClient = mockClient { req ->
            when (req.url.host) {
                "ttwid.bytedance.com" -> textResponse(
                    req,
                    200,
                    "{}",
                    setCookies = listOf("ttwid=1%7Cappended_ttwid_8888; Path=/"),
                )
                "live.douyin.com" -> {
                    capturedPartialCookies.add(req.header("Cookie").orEmpty())
                    textResponse(req, 200, upgradedHtml, "text/html")
                }
                else -> textResponse(req, 404, "not found")
            }
        }
        DouyinRoomCache.clear()
        val withAppendedTtwid = loadDouyinRoom(
            client = partialCookieClient,
            roomId = "web:335610475439",
            nowMillis = { clock },
            cookieProvider = { "sessionid=partial_cookie_no_ttwid" },
        )
        assertNotNull(withAppendedTtwid)
        assertEquals("sessionid=partial_cookie_no_ttwid; ttwid=1%7Cappended_ttwid_8888", capturedPartialCookies.single())
    }

    @Test
    fun ssrWithoutStreamDataSupplementsFromReflowInfoAndMergesOrigin() = runTest {
        val reflowHits = AtomicInteger(0)
        // SSR 页面只有 19 位 roomId 和表层 FULL_HD1，缺失 stream_data 与原画
        val ssrRoomJson = JSONObject()
            .put("id_str", "7450123456789000301")
            .put("status", 2)
            .put("title", "SSR缺流房")
            .put("owner", JSONObject().put("nickname", "补全测试主播").put("web_rid", "837518741716"))
            .put("stream_url", JSONObject().put("flv_pull_url", JSONObject().put("FULL_HD1", "https://pull.example.com/uhd.flv")))
        val ssrHtml = "<html>${wrapPacePush("a:" + JSONObject().put("roomStore", JSONObject().put("roomInfo", JSONObject().put("room", ssrRoomJson))).toString())}</html>"

        val reflowJson = buildReflowRoomJsonWithRealOrigin(
            roomId = "7450123456789000301",
            aoMainUrl = "https://pull.example.com/raw.flv?expire=1900000000&sign=ok&only_audio=1",
            originMainUrl = "https://pull.example.com/raw_or4.flv?expire=1900000000&sign=ok2",
        )

        val client = mockClient { req ->
            when (req.url.host) {
                "ttwid.bytedance.com" -> textResponse(req, 500, "down") // 同时验证 ttwid 失败降级不阻塞
                "live.douyin.com" -> textResponse(req, 200, ssrHtml, "text/html")
                "webcast.amemv.com" -> {
                    reflowHits.incrementAndGet()
                    assertTrue(req.url.toString().contains("room_id=7450123456789000301"))
                    textResponse(req, 200, reflowJson)
                }
                else -> textResponse(req, 404, "not found")
            }
        }

        val merged = loadDouyinRoom(
            client = client,
            roomId = "web:837518741716",
            nowMillis = { 200_000L },
            cookieProvider = { null },
        )
        assertNotNull(merged)
        assertEquals(1, reflowHits.get())
        assertEquals(DouyinRoomSourceKind.MERGED, merged!!.source)
        val ranked = rankDouyinStreamCandidates(merged, requested = null)
        assertEquals(DOUYIN_KEY_REAL_ORIGIN, ranked[0].key)
        assertEquals("origin", ranked[1].key)
        assertEquals("FULL_HD1", ranked.first { it.key == "FULL_HD1" }.key)
    }

    @Test
    fun checkLiveAndResolveStreamRejectReplayRoom() = runTest {
        val replayJson = JSONObject().put(
            "data",
            JSONObject().put(
                "room",
                JSONObject()
                    .put("id_str", "7450123456789000401")
                    .put("status", 2)
                    .put("is_replay", true)
                    .put("stream_url", JSONObject().put("flv_pull_url", JSONObject().put("FULL_HD1", "https://pull.example.com/replay.flv"))),
            ),
        ).toString()

        val client = mockClient { req ->
            if (req.url.host == "webcast.amemv.com") textResponse(req, 200, replayJson)
            else textResponse(req, 200, "{}")
        }
        val platform = DouyinPlatform(
            client = client,
            nowMillis = { 300_000L },
            cookieProvider = { null },
            realOriginProbeTimeoutMillis = 1_000L,
            realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
            realOriginProber = ::probeDouyinRealOrigin,
        )

        assertEquals(LiveState.Offline, platform.checkLive("room:7450123456789000401"))
        var caught: Throwable? = null
        try {
            platform.resolveStream("room:7450123456789000401", null)
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is StreamNotAvailableException)
    }

    @Test
    fun concurrentEnsureDouyinTtwidRegistersOnlyOnceOnColdStartAndExpiry() {
        var clock = 1_000_000L
        val registerCalls = AtomicInteger(0)
        val client = mockClient { req ->
            assertEquals("ttwid.bytedance.com", req.url.host)
            val seq = registerCalls.incrementAndGet()
            Thread.sleep(80)
            textResponse(
                req,
                200,
                """{"status_code":0}""",
                setCookies = listOf("ttwid=1%7Cconcurrent_ttwid_00$seq; Path=/"),
            )
        }

        fun runConcurrentBurst(threads: Int): List<String?> {
            val pool = Executors.newFixedThreadPool(threads)
            val ready = CountDownLatch(threads)
            val go = CountDownLatch(1)
            try {
                val futures = (0 until threads).map {
                    pool.submit(
                        Callable {
                            ready.countDown()
                            assertTrue(go.await(5, TimeUnit.SECONDS))
                            ensureDouyinTtwid(client, nowMillis = { clock })
                        },
                    )
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                go.countDown()
                return futures.map { it.get(10, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        }

        // 冷启动 8 线程同时并发调用：锁内双检保证只发出 1 次注册请求
        val coldResults = runConcurrentBurst(threads = 8)
        assertEquals(1, registerCalls.get())
        assertTrue(coldResults.all { it == "1%7Cconcurrent_ttwid_001" })

        // 6h TTL 过期后再次 8 线程同时并发：只额外发出 1 次注册请求
        clock += DouyinSession.TTL_MILLIS + 1L
        val expiredResults = runConcurrentBurst(threads = 8)
        assertEquals(2, registerCalls.get())
        assertTrue(expiredResults.all { it == "1%7Cconcurrent_ttwid_002" })
    }

    @Test
    fun checkLiveRethrowsCancellationException() = runTest {
        val cancellingClient = mockClient { throw CancellationException("cancelled") }
        val platform = DouyinPlatform(
            client = cancellingClient,
            nowMillis = { 100_000L },
            cookieProvider = { "ttwid=1%7Cuser_ttwid_cancel_test" },
            realOriginProbeTimeoutMillis = 1_000L,
            realOriginProbeMaxBytes = REAL_ORIGIN_PROBE_MAX_BYTES,
            realOriginProber = ::probeDouyinRealOrigin,
        )

        var caught: Throwable? = null
        try {
            platform.checkLive("room:7450123456789000501")
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is CancellationException)
    }

    private fun buildReflowRoomJsonWithRealOrigin(
        roomId: String = "7450123456789000099",
        aoMainUrl: String,
        aoBackupUrl: String? = null,
        originMainUrl: String,
    ): String {
        val aoNode = JSONObject().apply {
            put("main", JSONObject().put("flv", aoMainUrl).put("hls", ""))
            if (aoBackupUrl != null) {
                put("backup", JSONObject().put("flv", aoBackupUrl).put("hls", ""))
            }
        }
        val streamData = JSONObject().put(
            "data",
            JSONObject()
                .put(
                    "origin",
                    JSONObject().put(
                        "main",
                        JSONObject()
                            .put("flv", originMainUrl)
                            .put("sdk_params", """{"vbitrate":19200000,"VCodec":"h264","resolution":"1920x1080","fps":60}"""),
                    ),
                )
                .put("ao", aoNode),
        ).toString()

        return JSONObject().put(
            "data",
            JSONObject().put(
                "room",
                JSONObject()
                    .put("id_str", roomId)
                    .put("status", 2)
                    .put("title", "真原画测试房")
                    .put("owner", JSONObject().put("nickname", "原画主播"))
                    .put(
                        "stream_url",
                        JSONObject()
                            .put("flv_pull_url", JSONObject().put("FULL_HD1", "https://pull.example.com/uhd.flv"))
                            .put(
                                "live_core_sdk_data",
                                JSONObject().put("pull_data", JSONObject().put("stream_data", streamData)),
                            ),
                    ),
            ),
        ).toString()
    }
}
