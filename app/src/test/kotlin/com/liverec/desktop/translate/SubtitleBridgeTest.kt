package com.liverec.desktop.translate

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files

class SubtitleBridgeTest {
    private fun python() = File("E:/翻译/build_venv/Scripts/python.exe")
    @Test fun readsFinalCuesRatherThanPreliminaryEventsAndReportsProgress() = runBlocking {
        assumeTrue(python().isFile)
        val dir=Files.createTempDirectory("subtitle-protocol").toFile()
        try {
            val script=File(dir,"stub.py").apply { writeText("""
import json,sys
print(json.dumps({'kind':'progress','fraction':0.5,'stage':'识别中'}),flush=True)
print(json.dumps({'kind':'cue','s':100,'e':900,'x':'中文','y':'译文'}),flush=True)
print(json.dumps({'kind':'done','count':1}),flush=True)
""") }
            val updates=mutableListOf<Float>()
            val result=SubtitleBridge.runCommand(listOf(python().path,"-I","-u",script.path),5000) { _,p -> updates+=p }
            assertEquals(listOf(SubtitleCue(100,900,"中文","译文")),result.cues)
            assertTrue(updates.contains(0.5f))
        } finally {dir.deleteRecursively()}
    }
    @Test fun exitZeroWithoutCompletionIsFailure() = runBlocking {
        assumeTrue(python().isFile)
        val result=runCatching { SubtitleBridge.runCommand(listOf(python().path,"-I","-c","print('noise')"),5000) }
        assertTrue(result.isFailure)
    }
    @Test fun cancellationStopsChildPromptly() = runBlocking {
        assumeTrue(python().isFile)
        val start=System.nanoTime()
        val job=launch(Dispatchers.IO) { SubtitleBridge.runCommand(listOf(python().path,"-I","-c","import time;time.sleep(60)"),90000) }
        delay(300);job.cancelAndJoin()
        assertTrue((System.nanoTime()-start)/1000000<5000)
    }
}
