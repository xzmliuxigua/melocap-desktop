package com.liverec.desktop.platform

import com.liverec.desktop.ui.components.localizedBrowserLoginFailure
import com.liverec.desktop.ui.i18n.AppLanguage
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BrowserCookieLoginTest {

    @Test
    fun `cookie domain matching enforces root and subdomains strictly`() {
        val allowed = setOf("douyin.com")
        assertTrue(cookieDomainAllowed(".douyin.com", allowed))
        assertTrue(cookieDomainAllowed("live.douyin.com", allowed))
        assertTrue(cookieDomainAllowed("DOUYIN.COM", allowed))
        assertFalse(cookieDomainAllowed("evildouyin.com", allowed))
        assertFalse(cookieDomainAllowed("douyin.com.evil.org", allowed))
        assertFalse(cookieDomainAllowed("", allowed))
    }

    @Test
    fun `extractValidCdpCookies filters expired foreign malformed cookies and lets specific subdomain override root`() {
        val now = 2_000_000_000.0
        val arr = JSONArray()
            .put(JSONObject().put("name", "ttwid").put("value", "root_ttwid").put("domain", ".douyin.com").put("path", "/").put("expires", now + 3600))
            .put(JSONObject().put("name", "ttwid").put("value", "live_ttwid").put("domain", "live.douyin.com").put("path", "/").put("expires", -1.0))
            .put(JSONObject().put("name", "sessionid").put("value", "sess_valid_123").put("domain", ".douyin.com").put("path", "/").put("expires", -1.0))
            .put(JSONObject().put("name", "expired_tok").put("value", "old").put("domain", ".douyin.com").put("path", "/").put("expires", now - 10))
            .put(JSONObject().put("name", "other_site").put("value", "nope").put("domain", ".example.com").put("path", "/").put("expires", -1.0))
            .put(JSONObject().put("name", "bad_deleted").put("value", "deleted").put("domain", ".douyin.com").put("path", "/").put("expires", -1.0))
            .put(JSONObject().put("name", "injected").put("value", "ok; evil=1").put("domain", ".douyin.com").put("path", "/").put("expires", -1.0))

        val cookies = extractValidCdpCookies(arr, setOf("douyin.com"), nowEpochSeconds = now)
        assertEquals("live_ttwid", cookies["ttwid"])
        assertEquals("sess_valid_123", cookies["sessionid"])
        assertFalse(cookies.containsKey("expired_tok"))
        assertFalse(cookies.containsKey("other_site"))
        assertFalse(cookies.containsKey("bad_deleted"))
        assertFalse(cookies.containsKey("injected"))
    }

    @Test
    fun `douyin login evaluation ignores guest ttwid and accepts real login session`() {
        val guestOnly = mapOf("ttwid" to "1%7Cguest_token")
        assertEquals(
            BrowserLoginVerdict.NotReady,
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.DOUYIN,
                cookies = guestOnly,
                baselineCookies = guestOnly,
                manualConfirm = true,
            ),
        )

        val loggedIn = mapOf(
            "ttwid" to "1%7Cguest_token",
            "sessionid" to "dy_real_session_888",
            "sid_tt" to "dy_sid_999",
        )
        val verdict = evaluateBrowserLogin(
            spec = BrowserLoginSpecs.DOUYIN,
            cookies = loggedIn,
            baselineCookies = guestOnly,
        )
        assertTrue("Expected Ready for real Douyin session, got $verdict", verdict is BrowserLoginVerdict.Ready)
        val header = (verdict as BrowserLoginVerdict.Ready).cookieHeader
        assertTrue(header.startsWith("sessionid=dy_real_session_888"))
        assertTrue(header.contains("sid_tt=dy_sid_999"))
        assertTrue(header.contains("ttwid=1%7Cguest_token"))
    }

    @Test
    fun `xiaohongshu login evaluation strictly blocks cold-start guest web_session and detects real sign-in`() {
        val guestBaseline = mapOf("a1" to "a1_val", "web_session" to "guest_030037")

        // 1. Slow cold start: baseline empty + guest web_session arrives while pageLoggedInHint is false/null -> MUST NOT falsely trigger!
        assertEquals(
            BrowserLoginVerdict.NotReady,
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.XIAOHONGSHU,
                cookies = guestBaseline,
                baselineCookies = emptyMap(),
                pageLoggedInHint = false,
                manualConfirm = false,
            ),
        )
        assertEquals(
            BrowserLoginVerdict.NotReady,
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.XIAOHONGSHU,
                cookies = guestBaseline,
                baselineCookies = emptyMap(),
                pageLoggedInHint = null,
                manualConfirm = false,
            ),
        )

        // 2. Recorded guest baseline + same web_session -> stays NotReady
        assertEquals(
            BrowserLoginVerdict.NotReady,
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.XIAOHONGSHU,
                cookies = guestBaseline,
                baselineCookies = guestBaseline,
                pageLoggedInHint = false,
                manualConfirm = false,
            ),
        )

        // 3. Even if web_session changed, if page still explicitly reports GUEST without strong auth cookie -> stays NotReady
        val rotatedWhileStillGuest = mapOf("a1" to "a1_val", "web_session" to "guest_rotated")
        assertEquals(
            BrowserLoginVerdict.NotReady,
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.XIAOHONGSHU,
                cookies = rotatedWhileStillGuest,
                baselineCookies = guestBaseline,
                pageLoggedInHint = false,
            ),
        )

        // 4. Rotated web_session relative to non-empty baseline when pageHint is unknown (e.g. during redirect) -> Ready
        val rotated = mapOf("a1" to "a1_val", "web_session" to "auth_040099")
        val rotatedVerdict = evaluateBrowserLogin(
            spec = BrowserLoginSpecs.XIAOHONGSHU,
            cookies = rotated,
            baselineCookies = guestBaseline,
            pageLoggedInHint = null,
        )
        assertTrue(rotatedVerdict is BrowserLoginVerdict.Ready)
        assertTrue((rotatedVerdict as BrowserLoginVerdict.Ready).cookieHeader.startsWith("web_session=auth_040099"))

        // 5. Strong post-login cookie (id_token) triggers Ready
        val withIdToken = mapOf("a1" to "a1_val", "web_session" to "auth_040099", "id_token" to "tok_123")
        assertTrue(
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.XIAOHONGSHU,
                cookies = withIdToken,
                baselineCookies = guestBaseline,
                pageLoggedInHint = false,
            ) is BrowserLoginVerdict.Ready,
        )

        // 6. Page loggedIn hint true triggers Ready
        val hintVerdict = evaluateBrowserLogin(
            spec = BrowserLoginSpecs.XIAOHONGSHU,
            cookies = guestBaseline,
            baselineCookies = emptyMap(),
            pageLoggedInHint = true,
        )
        assertTrue(hintVerdict is BrowserLoginVerdict.Ready)

        // 7. Manual confirm with valid web_session triggers Ready
        val manualVerdict = evaluateBrowserLogin(
            spec = BrowserLoginSpecs.XIAOHONGSHU,
            cookies = guestBaseline,
            baselineCookies = guestBaseline,
            pageLoggedInHint = false,
            manualConfirm = true,
        )
        assertTrue(manualVerdict is BrowserLoginVerdict.Ready)

        // 8. Missing web_session stays NotReady even on manual confirm
        assertEquals(
            BrowserLoginVerdict.NotReady,
            evaluateBrowserLogin(
                spec = BrowserLoginSpecs.XIAOHONGSHU,
                cookies = mapOf("a1" to "a1_only"),
                baselineCookies = emptyMap(),
                manualConfirm = true,
            ),
        )
    }

    @Test
    fun `xhs login state js returns GUEST early for unauthenticated initial state without scanning feed cards`() {
        assertTrue(XHS_LOGIN_STATE_JS.contains("if (logged === false) return 'GUEST';"))
        assertTrue(XHS_LOGIN_STATE_JS.contains("if (info.guest === true) return 'GUEST';"))
        assertFalse(
            "Must not scan arbitrary feed cards for /user/profile/",
            XHS_LOGIN_STATE_JS.contains("document.querySelectorAll('a[href*=\"/user/profile/\"]')"),
        )
    }

    @Test
    fun `browser login client returns NoBrowser cleanly when Edge and Chrome are unavailable`() = runBlocking {
        val client = BrowserCookieLoginClient(browserDetector = { null })
        val result = client.login(BrowserLoginSpecs.DOUYIN)
        assertEquals(BrowserLoginResult.NoBrowser, result)
    }

    @Test
    fun `cleanupStaleProfiles removes only expired melocap-login directories`() {
        val tmpRoot = Files.createTempDirectory("melocap-sweep-test").toFile()
        try {
            val stale = File(tmpRoot, "${BrowserCookieLoginClient.PROFILE_PREFIX}old").apply {
                mkdirs()
                File(this, "Cookies").writeText("test")
            }
            val fresh = File(tmpRoot, "${BrowserCookieLoginClient.PROFILE_PREFIX}fresh").apply { mkdirs() }
            val unrelated = File(tmpRoot, "other-dir").apply { mkdirs() }

            val now = 1_800_000_000_000L
            stale.setLastModified(now - 20 * 60 * 1000L)
            fresh.setLastModified(now - 60 * 1000L)
            unrelated.setLastModified(now - 20 * 60 * 1000L)

            val removed = BrowserCookieLoginClient.cleanupStaleProfiles(
                tempRoot = tmpRoot,
                minAgeMillis = 10 * 60 * 1000L,
                nowMillis = now,
            )
            assertEquals(1, removed)
            assertFalse(stale.exists())
            assertTrue(fresh.exists())
            assertTrue(unrelated.exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `localized browser login failures produce clean English messages with no Chinese leak`() {
        val hanRegex = Regex("""[\u4e00-\u9fff]""")
        for (kind in BrowserLoginErrorKind.entries) {
            val msg = localizedBrowserLoginFailure(
                language = AppLanguage.EN,
                failure = BrowserLoginResult.Failed(kind = kind, browserName = "Microsoft Edge", detail = "ERR_TEST"),
            )
            assertTrue("Expected non-blank localized message for $kind", msg.isNotBlank())
            assertFalse("Unexpected Chinese leak in EN failure for $kind: $msg", hanRegex.containsMatchIn(msg))
        }
    }

    @Test
    fun `launch args use isolated loopback debugging and custom profile directory`() {
        val profile = File("C:/temp/melocap-test-profile")
        val args = BrowserCookieLoginClient.buildLoginBrowserArgs(
            executablePath = "C:/Edge/msedge.exe",
            debugPort = 54321,
            allowedOrigin = "https://melocap-login-test.invalid",
            profileDir = profile,
            width = 1080,
            height = 780,
        )
        assertTrue(args.contains("--remote-debugging-port=54321"))
        assertTrue(args.contains("--remote-debugging-address=127.0.0.1"))
        assertTrue(args.contains("--user-data-dir=${profile.absolutePath}"))
        assertTrue(args.contains("--new-window"))
        assertFalse(args.any { it.contains("--headless") })
    }
}
