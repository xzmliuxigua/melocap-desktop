package com.liverec.desktop.analysis

import com.liverec.desktop.data.*
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class AiHighlightsAvailabilityTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun publishedEntryPointsStopBeforeIo() = runBlocking {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.incrementAndGet()
            val body = "{}".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val dir = temp.newFolder()
        val profile = AiProfile(id="fixture", localNoKey=true, baseUrl="http://127.0.0.1:${server.address.port}/v1", model="fixture")
        val config = MonitorConfig(aiProfiles=listOf(profile),activeAiProfileId=profile.id,visionAiProfileId=profile.id)
        val configFile = File(dir,"config.json").apply { writeText(ConfigCodec.encodeConfig(config).toString()) }
        val resultFile = File(dir,"highlights.json").apply { writeText("existing result must survive") }
        val beforeConfig = configFile.readBytes()
        val beforeResult = resultFile.readBytes()
        val message = "AI 爆点功能敬请期待"
        try {
            val text = AiClient.analyze(profile,"fixture",1000)
            assertEquals(AiClient.Result.Failed(message),text)
            assertEquals(AiClient.TestResult.Failed(message),AiClient.testConnection(profile))
            val image = runCatching { AiClient.describeImages(profile,listOf(AiImage(0,"AA=="))) }
            assertTrue(image.isFailure)
            assertEquals(message,image.exceptionOrNull()!!.message)
            val progress = mutableListOf<String>()
            val analysis = MultimodalHighlights.analyze(listOf(File(dir,"missing.mp4")),dir,config,HighlightTemplate.DEFAULT,{progress+=it})
            assertEquals(AiClient.Result.Failed(message),analysis)
            assertEquals(AiClient.Result.Failed(message),MultimodalHighlights.analyze(emptyList(),dir,config,HighlightTemplate.DEFAULT,{}))
            assertTrue(progress.isEmpty())
            assertEquals(0,requests.get())
            assertArrayEquals(beforeConfig,configFile.readBytes())
            assertArrayEquals(beforeResult,resultFile.readBytes())
        } finally { server.stop(0) }
    }
}
