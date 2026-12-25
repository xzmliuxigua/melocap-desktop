package com.liverec.desktop.platform

import com.liverec.desktop.platform.kuaishou.KuaishouCooldown
import com.liverec.desktop.platform.kuaishou.KuaishouPlatform
import com.liverec.desktop.platform.kuaishou.KuaishouRepresentation
import com.liverec.desktop.platform.kuaishou.KuaishouRoom
import com.liverec.desktop.platform.kuaishou.KuaishouRoomCache
import com.liverec.desktop.platform.kuaishou.extractRepresentations
import com.liverec.desktop.platform.kuaishou.parseKuaishouPage
import com.liverec.desktop.platform.kuaishou.pickKuaishouRepresentation
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_2K
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_4K
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_BLUERAY
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_HD
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_ORIGIN
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_SD
import com.liverec.desktop.platform.xiaohongshu.XHS_LEVEL_UHD
import com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatform
import com.liverec.desktop.platform.xiaohongshu.XhsCodec
import com.liverec.desktop.platform.xiaohongshu.extractXhsStreamCandidates
import com.liverec.desktop.platform.xiaohongshu.parseXhsPageStream
import com.liverec.desktop.platform.xiaohongshu.pickXhsStreamCandidate
import com.liverec.desktop.platform.xiaohongshu.resolveXhsQuality
import com.liverec.desktop.ui.components.QualityProbe
import com.liverec.desktop.ui.components.buildQualityChoices
import com.liverec.desktop.ui.components.qualityLabelTierRank
import com.liverec.desktop.ui.components.qualityProbeText
import com.liverec.desktop.ui.i18n.AppLanguage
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XhsKsQualityAndUiTest {

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun htmlResponse(request: Request, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()

    private fun wrapXhsHtml(pullConfigJson: String, roomId: String = "570521202845697753"): String {
        val roomInfo = JSONObject()
            .put("roomId", roomId)
            .put("roomTitle", "小红书测试直播间")
            .put("status", 2)
            .put("pullConfig", pullConfigJson)
        val roomData = JSONObject()
            .put("hostInfo", JSONObject().put("nickName", "测试主播"))
            .put("roomInfo", roomInfo)
        val root = JSONObject().put(
            "liveStream",
            JSONObject()
                .put("pageStatus", "success")
                .put("liveStatus", "success")
                .put("roomData", roomData),
        )
        return "<html><script>window.__INITIAL_STATE__=${root};</script></html>"
    }

    private fun wrapKuaishouHtml(liveStreamJson: JSONObject, roomId: String = "ks_test_room"): String {
        val play = JSONObject()
            .put("isLiving", true)
            .put("author", JSONObject().put("id", roomId).put("name", "快手测试主播"))
            .put("liveStream", liveStreamJson)
        val root = JSONObject().put(
            "liveroom",
            JSONObject().put("playList", org.json.JSONArray().put(play)),
        )
        return "<html><script>window.__INITIAL_STATE__=${root};</script></html>"
    }

    // ───────────────────────── 小红书高画质选流 ─────────────────────────

    @Test
    fun xhsSelectsHighestTierFromAscendingListInsteadOfFirstFlv() {
        val pullConfig = """
            {
              "h264": [
                {"master_url": "https://cdn.xhs.test/sd.flv", "quality_type_name": "标清", "width": 480, "height": 854, "bitrate": 800},
                {"master_url": "https://cdn.xhs.test/hd.flv", "quality_type_name": "高清", "width": 540, "height": 960, "bitrate": 1500},
                {"master_url": "https://cdn.xhs.test/uhd.flv", "quality_type_name": "超清", "width": 720, "height": 1280, "bitrate": 2500},
                {"master_url": "https://cdn.xhs.test/origin.flv", "quality_type_name": "原画", "width": 1080, "height": 1920, "bitrate": 6000}
              ]
            }
        """.trimIndent()

        val stream = parseXhsPageStream(wrapXhsHtml(pullConfig), "570521202845697753")
        assertNotNull(stream)
        assertEquals("https://cdn.xhs.test/origin.flv", stream!!.url)
        assertEquals(StreamFormat.FLV, stream.format)
        assertEquals("原画", stream.qualityLabel)
    }

    @Test
    fun xhsHigherTierH265AndHlsBeatLowerTierH264FlvAndFiltersAv1() {
        val pullConfig = """
            {
              "h264": [
                {"master_url": "https://cdn.xhs.test/h264_hd.flv", "quality_type_name": "高清", "width": 720, "height": 1280, "bitrate": 2000}
              ],
              "h265": [
                {"masterUrl": "https://cdn.xhs.test/h265_origin.m3u8", "quality_type": "ORIGIN", "width": 1080, "height": 1920, "video_bitrate": 5500}
              ],
              "av1": [
                {"master_url": "https://cdn.xhs.test/av1_4k.flv", "quality_type_name": "4K", "width": 2160, "height": 3840, "bitrate": 15000}
              ]
            }
        """.trimIndent()

        val roomInfo = JSONObject().put("pullConfig", pullConfig)
        val candidates = extractXhsStreamCandidates(roomInfo)
        assertTrue(candidates.any { it.codec == XhsCodec.H265 })
        assertTrue(candidates.any { it.codec == XhsCodec.AV1 })

        val stream = parseXhsPageStream(wrapXhsHtml(pullConfig), "570521202845697753")
        assertNotNull(stream)
        assertEquals("https://cdn.xhs.test/h265_origin.m3u8", stream!!.url)
        assertEquals(StreamFormat.TS, stream.format)
        assertEquals("原画", stream.qualityLabel)

        val av1OnlyConfig = """
            {
              "av1": [
                {"master_url": "https://cdn.xhs.test/av1_only.flv", "quality_type_name": "原画"},
                {"master_url": "https://cdn.xhs.test/av1_only.m3u8", "quality_type_name": "原画"}
              ]
            }
        """.trimIndent()
        assertNull(parseXhsPageStream(wrapXhsHtml(av1OnlyConfig), "570521202845697753"))
    }

    @Test
    fun xhsSameTierPrefersResolutionBitrateThenFlvAndH264AndSupportsHevcAndBackupUrl() {
        // 同档位同分辨率同码率：FLV > HLS 且 H.264 > H.265
        val tiePullConfig = """
            {
              "hevc": [
                {"master_url": "https://cdn.xhs.test/hevc_orig.flv", "quality_type_name": "原画", "width": 1080, "height": 1920, "bitrate": 5000},
                {"master_url": "https://cdn.xhs.test/hevc_orig.m3u8", "quality_type_name": "原画", "width": 1080, "height": 1920, "bitrate": 5000}
              ],
              "h264": [
                {"master_url": "https://cdn.xhs.test/h264_orig.m3u8", "quality_type_name": "原画", "width": 1080, "height": 1920, "bitrate": 5000},
                {"master_url": "https://cdn.xhs.test/h264_orig.flv", "quality_type_name": "原画", "width": 1080, "height": 1920, "bitrate": 5000}
              ]
            }
        """.trimIndent()
        val tiePicked = parseXhsPageStream(wrapXhsHtml(tiePullConfig), "570521202845697753")
        assertEquals("https://cdn.xhs.test/h264_orig.flv", tiePicked?.url)
        assertEquals(StreamFormat.FLV, tiePicked?.format)
        assertEquals("原画", tiePicked?.qualityLabel)

        // 同档位内高码率与高分辨率胜出；且支持仅通过 backup_url 提供流地址
        val bitrateConfig = """
            {
              "h264": [
                {"master_url": "https://cdn.xhs.test/h264_low_br.flv", "quality_type_name": "原画", "width": 1080, "height": 1920, "bitrate": 4000}
              ],
              "hevc": [
                {"master_url": "", "backup_url": "https://cdn.xhs.test/hevc_high_br.flv", "quality_type_name": "原画", "width": 1080, "height": 1920, "video_bitrate": 7200}
              ]
            }
        """.trimIndent()
        val brPicked = parseXhsPageStream(wrapXhsHtml(bitrateConfig), "570521202845697753")
        assertEquals("https://cdn.xhs.test/hevc_high_br.flv", brPicked?.url)
        assertEquals("原画", brPicked?.qualityLabel)
    }

    @Test
    fun xhsResolveStreamHonorsRequestedQualityAndPopulatesQualityLabel() = runTest {
        val pullConfig = """
            {
              "h264": [
                {"master_url": "https://cdn.xhs.test/hd.flv", "quality_type_name": "高清", "bitrate": 1500},
                {"master_url": "https://cdn.xhs.test/uhd.flv", "quality_type_name": "超清", "bitrate": 3000},
                {"master_url": "https://cdn.xhs.test/origin.flv", "quality_type_name": "原画", "bitrate": 6000}
              ],
              "h265": [
                {"master_url": "https://cdn.xhs.test/4k.flv", "quality_type_name": "4K", "width": 2160, "height": 3840, "bitrate": 12000}
              ]
            }
        """.trimIndent()
        val html = wrapXhsHtml(pullConfig)
        val platform = XiaohongshuPlatform(mockClient { req -> htmlResponse(req, html) })

        val autoStream = platform.resolveStream("570521202845697753", null)
        assertEquals("https://cdn.xhs.test/4k.flv", autoStream.url)
        assertEquals("4K", autoStream.qualityLabel)

        val originStream = platform.resolveStream("570521202845697753", XHS_LEVEL_ORIGIN)
        assertEquals("https://cdn.xhs.test/origin.flv", originStream.url)
        assertEquals("原画", originStream.qualityLabel)

        // 请求蓝光(80)但房间只有超清(60)/高清(40)/原画(100)/4K(120) -> 向下回退到超清(60)
        val fallbackStream = platform.resolveStream("570521202845697753", XHS_LEVEL_BLUERAY)
        assertEquals("https://cdn.xhs.test/uhd.flv", fallbackStream.url)
        assertEquals("超清", fallbackStream.qualityLabel)

        val hdStream = platform.resolveStream("570521202845697753", XHS_LEVEL_HD)
        assertEquals("https://cdn.xhs.test/hd.flv", hdStream.url)
        assertEquals("高清", hdStream.qualityLabel)

        // 验证直接调用 pickXhsStreamCandidate 匹配 4K 与超清
        val candidates = extractXhsStreamCandidates(JSONObject().put("pullConfig", pullConfig))
        assertEquals("https://cdn.xhs.test/4k.flv", pickXhsStreamCandidate(candidates, XHS_LEVEL_4K)?.url)
        assertEquals("https://cdn.xhs.test/uhd.flv", pickXhsStreamCandidate(candidates, XHS_LEVEL_UHD)?.url)

        // 边界：词元级匹配 4k/2k，避免 "1024k"/"512k" 码率文本误判为 4K/2K
        assertEquals(XHS_LEVEL_HD, resolveXhsQuality("高清 1024k", null, 0, 0).first)
        assertEquals(XHS_LEVEL_SD, resolveXhsQuality("标清 512k", null, 0, 0).first)
        assertEquals(0, resolveXhsQuality("1024k", null, 0, 0).first)
        assertEquals(0, resolveXhsQuality("512k", null, 0, 0).first)
        assertEquals(XHS_LEVEL_4K, resolveXhsQuality("原画4K", null, 0, 0).first)
        assertEquals(XHS_LEVEL_4K, resolveXhsQuality(null, "uhd_4k", 0, 0).first)
        assertEquals(XHS_LEVEL_2K, resolveXhsQuality("原画 2K", null, 0, 0).first)
    }

    // ───────────────────────── 快手合并 h264+hevc 与联合择优 ─────────────────────────

    @Test
    fun kuaishouMergesH264AndHevcContainersAndRanksByLevelBitrateThenH264() {
        val liveStream = JSONObject(
            """
            {
              "id": "stream_123",
              "playUrls": {
                "h264": {
                  "adaptationSet": {
                    "representation": [
                      {"level": 50, "url": "https://cdn.ks.test/h264_50.flv", "bitrate": 2000, "hidden": false, "name": "超清"},
                      {"level": 70, "url": "https://cdn.ks.test/h264_70.flv", "bitrate": 4000, "hidden": false, "name": "蓝光 4M"}
                    ]
                  }
                },
                "hevc": {
                  "adaptationSet": {
                    "representation": [
                      {"level": 70, "url": "https://cdn.ks.test/hevc_70_same.flv", "bitrate": 4000, "hidden": false, "name": "蓝光 4M"},
                      {"level": 130, "url": "https://cdn.ks.test/hevc_130.flv", "bitrate": 8000, "hidden": false, "name": "蓝光 质臻"},
                      {"level": 250, "url": "https://cdn.ks.test/hevc_250.flv", "bitrate": 16000, "hidden": false, "name": "2K"}
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
        )

        val reps = extractRepresentations(liveStream)
        assertEquals(5, reps.size)
        assertTrue(reps.any { it.codec == "h264" })
        assertTrue(reps.any { it.codec == "hevc" })

        // 1. 自动档选中最高 (level=250, bitrate=16000) 的 hevc，不再因 h264 非空而短路跳过
        val autoBest = pickKuaishouRepresentation(reps, null)
        assertEquals("https://cdn.ks.test/hevc_250.flv", autoBest?.url)
        assertEquals("hevc", autoBest?.codec)

        // 2. 同 level=70 且同 bitrate=4000 时优先 h264 兼顾兼容性
        val tie70 = pickKuaishouRepresentation(reps, 70)
        assertEquals("https://cdn.ks.test/h264_70.flv", tie70?.url)
        assertEquals("h264", tie70?.codec)

        // 3. 同 level=70 但 hevc 码率更高时，高 bitrate 胜出
        val higherBitratePool = listOf(
            KuaishouRepresentation(level = 70, url = "https://cdn.ks.test/h264_4m.flv", bitrate = 4000, hidden = false, codec = "h264"),
            KuaishouRepresentation(level = 70, url = "https://cdn.ks.test/hevc_6m.flv", bitrate = 6000, hidden = false, codec = "hevc"),
        )
        val pickedHigherBr = pickKuaishouRepresentation(higherBitratePool, null)
        assertEquals("https://cdn.ks.test/hevc_6m.flv", pickedHigherBr?.url)
        assertEquals("hevc", pickedHigherBr?.codec)
    }

    @Test
    fun kuaishouHiddenTierBoundariesAndPlatformResolveQualityLabel() = runTest {
        KuaishouCooldown.clear()
        KuaishouRoomCache.clear()
        try {
            val visible70 = KuaishouRepresentation(level = 70, url = "https://cdn.ks.test/vis70.flv", bitrate = 4000, hidden = false, codec = "h264")
            val hidden250 = KuaishouRepresentation(level = 250, url = "https://cdn.ks.test/hid250.flv", bitrate = 16000, hidden = true, codec = "hevc")
            val hidden130 = KuaishouRepresentation(level = 130, url = "https://cdn.ks.test/hid130.flv", bitrate = 8000, hidden = true, codec = "h264")

            // 边界1：自动档存在可见档时优先非隐藏档（保持既有过滤契约）
            assertEquals(visible70, pickKuaishouRepresentation(listOf(hidden250, visible70), null))

            // 边界2：无可见档时回退全部隐藏档，并按 (level, bitrate) 联合择优
            assertEquals(hidden250, pickKuaishouRepresentation(listOf(hidden130, hidden250), null))

            // 边界3：用户显式指定 level=250 且仅隐藏档提供该严格更高档位时，允许命中该隐藏档
            assertEquals(hidden250, pickKuaishouRepresentation(listOf(hidden250, visible70), 250))

            // 端到端 parseKuaishouPage + KuaishouPlatform.resolveStream（含未收录高档 name 回退标签）
            val liveStream = JSONObject(
                """
                {
                  "id": "ls_4k",
                  "playUrls": {
                    "h264": {
                      "adaptationSet": {
                        "representation": [
                          {"level": 70, "url": "https://cdn.ks.test/h264_70.flv", "bitrate": 4000, "hidden": false, "name": "蓝光 4M"}
                        ]
                      }
                    },
                    "hevc": {
                      "adaptationSet": {
                        "representation": [
                          {"level": 400, "url": "https://cdn.ks.test/hevc_4k.flv", "bitrate": 24000, "hidden": false, "name": "4K 原画"}
                        ]
                      }
                    }
                  }
                }
                """.trimIndent(),
            )
            val html = wrapKuaishouHtml(liveStream, "ks_room_4k")
            val parsed = parseKuaishouPage(html)
            assertTrue(parsed is KuaishouRoom.Living)
            val living = parsed as KuaishouRoom.Living
            assertEquals(2, living.qualities.size)
            assertEquals(400, living.qualities.first().level)

            val platform = KuaishouPlatform(mockClient { req -> htmlResponse(req, html) })
            val stream = platform.resolveStream("ks_room_4k", null)
            assertEquals("https://cdn.ks.test/hevc_4k.flv", stream.url)
            assertEquals("4K 原画", stream.qualityLabel)
        } finally {
            KuaishouCooldown.clear()
            KuaishouRoomCache.clear()
        }
    }

    // ───────────────────────── 公共 UI 瑕疵 1：EditStreamerDialog 选项去重 ─────────────────────────

    @Test
    fun editStreamerDialogQualityChoicesDeduplicateAutoAcrossAllPlatforms() {
        for (platformId in PlatformId.entries) {
            val options = Platforms.get(platformId).qualityOptions
            val choices = buildQualityChoices(options)
            assertEquals(
                "Platform $platformId should have QUALITY_AUTO at index 0",
                QUALITY_AUTO,
                choices.first(),
            )
            assertEquals(
                "Platform $platformId should have exactly one QUALITY_AUTO entry",
                1,
                choices.count { it == QUALITY_AUTO },
            )
            assertEquals(
                "Platform $platformId should have no duplicate quality codes",
                choices.size,
                choices.distinct().size,
            )
        }

        // 无 QUALITY_AUTO 的选项列表自动前置一份
        assertEquals(
            listOf(QUALITY_AUTO, 100, 50),
            buildQualityChoices(listOf(QualityOption(100, "原画"), QualityOption(50, "超清"))),
        )
        // 空列表保留单个 QUALITY_AUTO
        assertEquals(listOf(QUALITY_AUTO), buildQualityChoices(emptyList()))
    }

    // ───────────────────────── 公共 UI 瑕疵 2：QualityProbe 未登录降档提示 ─────────────────────────

    @Test
    fun qualityProbeSuggestsLoginWhenSupportedPlatformDowngradesWithoutCookie() {
        val expectedHint = "当前未登录，可前往系统设置登录账号以解锁更高画质"

        // 1. B站未登录，目标原画(10000)实测高清 -> 明确提示未登录可去系统设置登录
        val biliExplicit = qualityProbeText(
            requested = 10000,
            requestedLabel = "原画",
            probe = QualityProbe.Ok("高清"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.BILIBILI,
            hasLoginCookie = false,
        )
        assertTrue("Expected login hint in: $biliExplicit", expectedHint in biliExplicit)
        assertFalse("Should not tell user to only switch rooms: $biliExplicit", "只能换房间" in biliExplicit)

        // 2. B站未登录，自动档实测超清/高清 -> 同样提示登录解锁更高画质
        val biliAutoLow = qualityProbeText(
            requested = QUALITY_AUTO,
            requestedLabel = "自动（最高可用）",
            probe = QualityProbe.Ok("超清"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.BILIBILI,
            hasLoginCookie = false,
        )
        assertTrue("Expected login hint for auto downgrade: $biliAutoLow", expectedHint in biliAutoLow)

        // 3. B站未登录，自动档已经拿到原画 -> 不误导提示未登录
        val biliAutoOrigin = qualityProbeText(
            requested = QUALITY_AUTO,
            requestedLabel = "自动（最高可用）",
            probe = QualityProbe.Ok("原画"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.BILIBILI,
            hasLoginCookie = false,
        )
        assertFalse("Should not nag when auto already achieved 原画: $biliAutoOrigin", expectedHint in biliAutoOrigin)

        // 4. B站已登录，实测仍只有高清 -> 走原房间限制文案，不再提示未登录
        val biliLoggedIn = qualityProbeText(
            requested = 10000,
            requestedLabel = "原画",
            probe = QualityProbe.Ok("高清"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.BILIBILI,
            hasLoginCookie = true,
        )
        assertFalse("Should not say not logged in when cookie exists: $biliLoggedIn", expectedHint in biliLoggedIn)
        assertTrue("Expected room-decided explanation: $biliLoggedIn", "由房间自己公布" in biliLoggedIn)

        // 5. B站未登录，目标流畅(80)实测高清（高于目标）-> 不提示降档登录
        val biliHigherThanTarget = qualityProbeText(
            requested = 80,
            requestedLabel = "流畅",
            probe = QualityProbe.Ok("高清"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.BILIBILI,
            hasLoginCookie = false,
        )
        assertFalse("Should not suggest login when achieved > requested: $biliHigherThanTarget", expectedHint in biliHigherThanTarget)

        // 6. 登录不解锁更高画质的平台（如猫耳FM / 虎牙）未配置 Cookie 降档 -> 不提示去系统设置登录；
        //    而快手与斗鱼已接入登录解锁高画质，未登录降档时应给出登录提示
        val missevanDowngraded = qualityProbeText(
            requested = 250,
            requestedLabel = "2K",
            probe = QualityProbe.Ok("超清"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.MISSEVAN,
            hasLoginCookie = false,
        )
        assertFalse("Missevan should not show login hint: $missevanDowngraded", expectedHint in missevanDowngraded)

        val huyaDowngraded = qualityProbeText(
            requested = 20000,
            requestedLabel = "蓝光20M",
            probe = QualityProbe.Ok("蓝光4M"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.HUYA,
            hasLoginCookie = false,
        )
        assertFalse("Huya should not show login hint: $huyaDowngraded", expectedHint in huyaDowngraded)

        val ksDowngraded = qualityProbeText(
            requested = 250,
            requestedLabel = "2K",
            probe = QualityProbe.Ok("超清"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.KUAISHOU,
            hasLoginCookie = false,
        )
        assertTrue("Kuaishou should show login hint when downgraded without cookie: $ksDowngraded", expectedHint in ksDowngraded)

        val douyuDowngraded = qualityProbeText(
            requested = 8,
            requestedLabel = "蓝光8M",
            probe = QualityProbe.Ok("蓝光4M"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.DOUYU,
            hasLoginCookie = false,
        )
        assertTrue("Douyu should show login hint when downgraded to 4M without cookie: $douyuDowngraded", expectedHint in douyuDowngraded)

        // 7. 杜比(90) > 真彩HDR(85) > 4K(80)：请求杜比实得真彩HDR时正确识别为降档
        assertEquals(90, qualityLabelTierRank("杜比"))
        assertEquals(85, qualityLabelTierRank("真彩HDR"))
        assertEquals(80, qualityLabelTierRank("4K"))
        val biliDolbyToHdr = qualityProbeText(
            requested = 30000,
            requestedLabel = "杜比",
            probe = QualityProbe.Ok("真彩HDR"),
            language = AppLanguage.ZH_CN,
            platform = PlatformId.BILIBILI,
            hasLoginCookie = false,
        )
        assertTrue("Expected login hint when Dolby downgraded to HDR: $biliDolbyToHdr", expectedHint in biliDolbyToHdr)

        // 8. 多语言一致性：全 9 种语言均可正确渲染未登录降档提示且非 CJK 语言不泄漏汉字
        val nonCjk = setOf(AppLanguage.EN, AppLanguage.KO, AppLanguage.ES, AppLanguage.FR, AppLanguage.DE, AppLanguage.RU)
        val hanRegex = Regex("""[\u4e00-\u9fff]""")
        for (lang in AppLanguage.entries) {
            val localizedExplicit = qualityProbeText(
                requested = 10000,
                requestedLabel = "原画",
                probe = QualityProbe.Ok("高清"),
                language = lang,
                platform = PlatformId.BILIBILI,
                hasLoginCookie = false,
            )
            val localizedAuto = qualityProbeText(
                requested = QUALITY_AUTO,
                requestedLabel = "自动（最高可用）",
                probe = QualityProbe.Ok("高清"),
                language = lang,
                platform = PlatformId.BILIBILI,
                hasLoginCookie = false,
            )
            assertFalse("Unresolved placeholder in ${lang.code}: $localizedExplicit", "{0}" in localizedExplicit || "{1}" in localizedExplicit)
            assertFalse("Unresolved placeholder in ${lang.code}: $localizedAuto", "{0}" in localizedAuto)
            if (lang in nonCjk) {
                assertFalse("Han leaked in ${lang.code}: $localizedExplicit", hanRegex.containsMatchIn(localizedExplicit))
                assertFalse("Han leaked in ${lang.code}: $localizedAuto", hanRegex.containsMatchIn(localizedAuto))
            }
        }
    }
}
