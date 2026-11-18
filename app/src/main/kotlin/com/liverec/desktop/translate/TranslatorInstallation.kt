package com.liverec.desktop.translate

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

enum class TranslatorStatus { CHECKING,MISSING,UNSUPPORTED,VERIFIED,DEPENDENCY_MISSING,READY,FAILED }
data class TranslatorState(
    val status: TranslatorStatus,
    val message: String,
    val executable: File?=null,
    val version: String="",
    val buildId: String="",
    val opensModels: Boolean=false,
    val modelSettings: TranslatorSettingsSnapshot? = null,
) {
    val ready get()=status==TranslatorStatus.READY
    val jobOverridesSupported get()=modelSettings?.jobOverridesVersion == 1
}

object TranslatorInstallation {
    internal fun parseModelSettings(event: JSONObject): TranslatorSettingsSnapshot? = try {
        parseTranslatorSettingsSnapshot(event)
    } catch (_: Exception) { error("西瓜翻译返回了无效的模型设置，请升级或重新检测") }
    fun inspect(exe: File): TranslatorState {
        if(!exe.isFile) return TranslatorState(TranslatorStatus.MISSING,"未找到电脑版西瓜翻译",exe)
        val unsupported=TranslatorState(TranslatorStatus.UNSUPPORTED,"已找到程序，字幕接口未验证，请更新兼容版本",exe)
        return runCatching {
            val file=File(exe.parentFile,"liverec-cli.json")
            check(file.isFile && file.length()<=65536)
            val m=JSONObject(file.readText(Charsets.UTF_8))
            check(m.getString("product")=="live-translator" && m.getInt("protocol")==1)
            val digest=MessageDigest.getInstance("SHA-256")
            exe.inputStream().buffered().use { input ->
                val buffer=ByteArray(128*1024)
                while(true) {val n=input.read(buffer);if(n<0) break;digest.update(buffer,0,n)}
            }
            val hash=digest.digest().joinToString(""){"%02x".format(it)}
            check(hash.equals(m.getString("sha256"),true))
            val version=m.getString("version");val build=m.getString("build_id")
            check(version.isNotBlank() && build.isNotBlank())
            TranslatorState(TranslatorStatus.VERIFIED,"已验证字幕接口，正在检测依赖",exe,version,build,m.optBoolean("open_settings_models"))
        }.getOrDefault(unsupported)
    }
    fun locate(options: SubtitleOptions): TranslatorState {
        if(options.executablePath.isNotBlank()) return inspect(File(options.executablePath))
        val roots=listOf(options.projectPath,System.getenv("LIVEREC_TRANSLATOR_HOME").orEmpty(),"E:/翻译","D:/翻译","C:/翻译").filter {it.isNotBlank()}
        val candidates=buildList {
            System.getenv("LIVEREC_TRANSLATOR_EXE")?.takeIf {it.isNotBlank()}?.let {add(File(it))}
            roots.forEach { root -> listOf("LiveTranslator.exe","dist_portable/LiveTranslator.exe","dist/LiveTranslator/LiveTranslator.exe").forEach {add(File(root,it))} }
        }.filter {it.isFile}.distinctBy {it.absolutePath}
        var found: TranslatorState?=null
        for(exe in candidates) {
            val state=inspect(exe)
            if(state.status==TranslatorStatus.VERIFIED) return state
            if(found==null) found=state
        }
        return found ?: TranslatorState(TranslatorStatus.MISSING,"请先下载安装电脑版西瓜翻译")
    }
    suspend fun detect(options: SubtitleOptions, refresh: Boolean=false): TranslatorState = withContext(Dispatchers.IO) {
        val state=locate(options)
        if(state.status!=TranslatorStatus.VERIFIED) return@withContext state
        // Settings are intentionally probed on every detection; executable readiness is not configuration freshness.
        try {
            val caps=SubtitleBridge.probe(state)
            val snapshot=parseModelSettings(caps)
            val selected=options.modelSettings?.localAsrModel
                ?: options.requestedAsrModel.takeIf {it.isNotBlank()} ?: snapshot?.settings?.localAsrModel
            val localReady=if(snapshot!=null) snapshot.asrModels.any {it.id==selected && it.available} else caps.optBoolean("local_asr")
            val missing=buildList {
                if(!localReady) add("所选本地识别模型")
                listOf("vad" to "VAD","ffmpeg" to "FFmpeg","ffprobe" to "ffprobe").filter {!caps.optBoolean(it.first)}.forEach {add(it.second)}
            }
            state.copy(status=if(missing.isEmpty()) TranslatorStatus.READY else TranslatorStatus.DEPENDENCY_MISSING,
                message=if(missing.isEmpty()) "已连接，本地字幕识别可用" else "缺少${missing.joinToString("、")}，请在西瓜翻译中配置",
                opensModels=caps.optBoolean("open_settings_models"),modelSettings=snapshot)
        } catch(e: CancellationException) {throw e}
        catch(e: Exception) {state.copy(status=TranslatorStatus.FAILED,message=e.message ?: "字幕接口检测失败")}
    }
    fun open(state: TranslatorState, models: Boolean=false): String? = runCatching {
        val exe=state.executable?.takeIf {it.isFile} ?: error("未找到电脑版西瓜翻译")
        check(!models || state.opensModels) {"此版本不支持直接打开模型设置，请先升级"}
        ProcessBuilder(buildList {add(exe.absolutePath);if(models) addAll(listOf("--open-settings","models"))})
            .directory(exe.parentFile).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        null
    }.getOrElse {it.message ?: "打开西瓜翻译失败"}
}
