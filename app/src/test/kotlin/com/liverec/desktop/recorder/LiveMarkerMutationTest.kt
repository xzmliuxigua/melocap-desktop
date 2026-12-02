package com.liverec.desktop.recorder

import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveMarkerMutationTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun session(dir: File, phase: Phase = Phase.RECORDING) = RecordingSession(
        key = "live-marker-test:${UUID.randomUUID()}",
        platform = PlatformId.BILIBILI,
        roomInput = "1234",
        phase = phase,
        sessionDir = dir,
    )

    @Test
    fun `stopping session rejects new add rename and remove operations`() {
        val dir = temp.newFolder()
        val marker = SessionMarkerStore.add(dir, 1_000L, label = "原标签").marker
        val stopping = session(dir, Phase.STOPPING).copy(markers = listOf(marker))
        RecordingController.upsertSessionForTest(stopping)
        try {
            val results = runBlocking {
                listOf(
                    RecordingController.addLiveMarker(stopping.key, capturedPositionMillis = 2_000L),
                    RecordingController.renameLiveMarker(stopping.key, marker.id, "误改"),
                    RecordingController.removeLiveMarker(stopping.key, marker.id),
                )
            }
            results.forEach { assertNull(it) }
            assertEquals(listOf(marker), SessionMarkerStore.read(dir))
            assertEquals(stopping, RecordingController.session(stopping.key))
        } finally {
            RecordingController.removeSessionForTest(stopping.key)
        }
    }

    @Test
    fun `sealing drains registered tail markers and a stale click cannot mutate the next session`() = runBlocking {
        val oldDir = temp.newFolder("old-session")
        val old = session(oldDir).copy(stats = RecorderStats(markerPositionMillis = 1_500L))
        val nextDir = temp.newFolder("next-session")
        val next = session(nextDir).copy(key = old.key)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        RecordingController.upsertSessionForTest(old)
        SessionMarkerStore.submit(oldDir) {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val requestedAt = System.currentTimeMillis()
            val first = checkNotNull(RecordingController.submitAddLiveMarker(old, label = "尾段"))
            val last = checkNotNull(RecordingController.submitAddLiveMarker(old, label = "结束", capturedPositionMillis = 1_800L))
            val requestedBy = System.currentTimeMillis()
            val waitingForUi = async(start = CoroutineStart.UNDISPATCHED) { first.await() }
            waitingForUi.cancelAndJoin()

            RecordingController.sealLiveMarkers(old.key, old.recordingId)
            assertNull(RecordingController.submitAddLiveMarker(old))
            assertFalse(last.isCompleted)
            RecordingController.upsertSessionForTest(next)
            assertNull(RecordingController.submitAddLiveMarker(old))
            val nextMarker = checkNotNull(RecordingController.submitAddLiveMarker(next, label = "新场", capturedPositionMillis = 100L))

            release.countDown()
            withTimeout(5_000L) { SessionMarkerStore.flush(oldDir) }
            val accepted = first.await().marker
            assertEquals(1_500L, accepted.positionMillis)
            assertTrue(accepted.createdAtMillis in requestedAt..requestedBy)
            assertEquals(2, last.await().totalCount)
            assertEquals(listOf("尾段", "结束"), SessionMarkerStore.read(oldDir).map { it.label })
            assertEquals(listOf(nextMarker.await().marker), SessionMarkerStore.read(nextDir))
            assertEquals(listOf("新场"), RecordingController.session(old.key)?.markers?.map { it.label })
        } finally {
            release.countDown()
            SessionMarkerStore.flush(oldDir)
            SessionMarkerStore.flush(nextDir)
            RecordingController.removeSessionForTest(old.key)
        }
    }

    @Test
    fun `live marker zero excludes headers and pre-keyframe delay without changing segment timing`() = runBlocking {
        val bytes = ByteArrayOutputStream().apply {
            Flv.writeFileHeader(this)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_000L, byteArrayOf(0x17, 0, 0, 0, 0)), 1_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 1_200L, byteArrayOf(0x27, 1, 0, 0, 0, 0x41)), 1_200L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 4_000L, byteArrayOf(0x17, 1, 0, 0, 0, 0x65)), 4_000L)
            Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 5_200L, byteArrayOf(0x27, 1, 0, 0, 0, 0x41)), 5_200L)
        }.toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody())
                .build()
        }.build()
        val firstRequest = AtomicInteger()
        val finished = CompletableDeferred<Unit>()
        val closeOffset = CompletableDeferred<Long>()
        val recorder = FlvRecorder(
            sessionDir = temp.newFolder("synthetic-flv"),
            resolve = {
                if (firstRequest.getAndIncrement() > 0) throw StreamNotAvailableException("fixture complete")
                StreamInfo(url = "http://localhost/fixture.flv", format = StreamFormat.FLV)
            },
            client = client,
        )
        recorder.onFinishing = { finished.complete(Unit) }
        recorder.onSegmentClosed = { _, offset ->
            assertTrue(finished.isCompleted)
            closeOffset.complete(offset)
        }

        withTimeout(8_000L) { recorder.run() }

        assertEquals(1_200L, recorder.currentTimelineMillis())
        assertEquals(4_200L, recorder.stats.value.outputDurationMillis)
        assertEquals(1_200L, recorder.segmentDurations().single().second)
        assertEquals(3_000L, withTimeout(1_000L) { closeOffset.await() })
    }

    @Test
    fun `failed live marker write never publishes a success or changes the live snapshot`() {
        val dir = File(temp.root, "removed-session")
        val active = session(dir)
        RecordingController.upsertSessionForTest(active)
        try {
            assertThrows(IOException::class.java) {
                runBlocking { RecordingController.addLiveMarker(active.key, capturedPositionMillis = 1_500L) }
            }
            assertEquals(active, RecordingController.session(active.key))
            assertFalse(dir.exists())
            assertTrue(SessionMarkerStore.read(dir).isEmpty())
        } finally {
            RecordingController.removeSessionForTest(active.key)
        }
    }
}
