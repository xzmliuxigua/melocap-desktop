package com.liverec.desktop.translate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
class SubtitlePartialEventTest {
 @Test fun eventSplitAcrossFlushesRetainsUtf8AndCompletion() = runBlocking {
  val python=File("E:/翻译/build_venv/Scripts/python.exe");assumeTrue(python.isFile)
  val dir=Files.createTempDirectory("subtitle-partial").toFile()
  try {
   val script=File(dir,"stub.py").apply {writeText("""
import sys,time,json
line=json.dumps({'kind':'cue','s':0,'e':1000,'x':'中文跨块','y':''},ensure_ascii=False).encode('utf-8')
sys.stdout.buffer.write(line[:15]);sys.stdout.buffer.flush()
time.sleep(0.4)
sys.stdout.buffer.write(line[15:]+b'\n');sys.stdout.buffer.flush()
print(json.dumps({'kind':'done','count':1}),flush=True)
""")}
   val result=SubtitleBridge.runCommand(listOf(python.path,"-I","-u",script.path),5000)
   assertEquals("中文跨块",result.cues.single().source)
  } finally {dir.deleteRecursively()}
 }
}
