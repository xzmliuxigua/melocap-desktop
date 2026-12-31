package com.liverec.daemon

import com.liverec.desktop.core.Http
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class DaemonBrokenPipeResilienceTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun daemonSurvivesClosedParentPipesLogsToFileAndShutsDownCleanly() {
        val stateFile = File(temp.root, "daemon.json")
        val logFile = File(temp.root, "daemon.log")
        val recRoot = temp.newFolder("recordings")
        val token = DaemonStateFile.generateToken()

        val javaExe = File(System.getProperty("java.home"), if (System.getProperty("os.name").startsWith("Windows", true)) "bin/java.exe" else "bin/java")
        val cp = System.getProperty("java.class.path")

        val pb = ProcessBuilder(
            javaExe.absolutePath,
            "-Dfile.encoding=UTF-8",
            "-Djava.awt.headless=true",
            "-XX:+UseSerialGC",
            "-Xms16m",
            "-Xmx128m",
            "-cp", cp,
            "com.liverec.daemon.DaemonMainKt",
            "--state-file", stateFile.absolutePath,
            "--log-file", logFile.absolutePath,
            "--recording-root", recRoot.absolutePath,
        )
        pb.environment()["MELOCAP_DAEMON_TOKEN"] = token

        val proc = pb.start()
        try {
            // 立即关闭父进程持有的管道端点，模拟父界面退出/断管道场景
            proc.outputStream.close()
            proc.inputStream.close()
            proc.errorStream.close()

            val deadline = System.currentTimeMillis() + 8_000L
            var state: DaemonState? = null
            while (System.currentTimeMillis() < deadline && state == null) {
                if (stateFile.isFile) {
                    state = DaemonState.fromJson(stateFile.readText(Charsets.UTF_8))
                }
                if (state == null) Thread.sleep(50L)
            }
            assertNotNull("daemon.json should be written atomically", state)
            val conn = state!!
            assertEquals(token, conn.token)
            assertTrue("daemon process must remain alive after pipe close", proc.isAlive)

            val base = "http://${conn.host}:${conn.port}"
            val healthResp = Http.client.newCall(
                Request.Builder().url("$base/health").header(DaemonProtocol.TOKEN_HEADER, token).build(),
            ).execute()
            assertEquals(200, healthResp.code)
            val healthJson = JSONObject(healthResp.body!!.string())
            healthResp.close()
            assertTrue(healthJson.getBoolean("ok"))

            val sessionsResp = Http.client.newCall(
                Request.Builder().url("$base/v1/sessions").header(DaemonProtocol.TOKEN_HEADER, token).build(),
            ).execute()
            assertEquals(200, sessionsResp.code)
            assertEquals(0, JSONArray(sessionsResp.body!!.string()).length())
            sessionsResp.close()

            val shutdownResp = Http.client.newCall(
                Request.Builder()
                    .url("$base/v1/shutdown")
                    .header(DaemonProtocol.TOKEN_HEADER, token)
                    .post(ByteArray(0).toRequestBody())
                    .build(),
            ).execute()
            assertEquals(200, shutdownResp.code)
            shutdownResp.close()

            assertTrue("daemon should exit cleanly after /v1/shutdown", proc.waitFor(8, TimeUnit.SECONDS))
            assertEquals(0, proc.exitValue())
            assertFalse("daemon.json should be removed on clean shutdown", stateFile.exists())
            assertTrue("daemon.log should exist and contain startup record", logFile.isFile)
            val logText = logFile.readText(Charsets.UTF_8)
            assertTrue("daemon.log should record startup", logText.contains("轻后台已就绪"))
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
        }
    }
}
