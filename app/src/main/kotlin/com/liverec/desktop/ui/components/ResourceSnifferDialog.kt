package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.Http
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.sniffer.ResourceSnifferEngine
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 资源嗅探与通用网络视频下载器。
 * 支持输入 M3U8、FLV、MP4、视频号嗅探直链，一键下载存盘为标准 MP4。
 */
@Composable
fun ResourceSnifferDialog(
    onDismissRequest: () -> Unit,
    onPlayDownloaded: ((File) -> Unit)? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("") }
    var isSniffing by remember { mutableStateOf(false) }
    var sniffResult by remember { mutableStateOf<String?>(null) }
    var isDownloadRunning by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    var completedFile by remember { mutableStateOf<File?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val activeProcess = remember { mutableStateOf<Process?>(null) }
    val isCancelled = remember { AtomicBoolean(false) }

    fun stopDownloadProcess(proc: Process?) {
        proc ?: return
        coroutineScope.launch(Dispatchers.IO) {
            runCatching {
                proc.outputStream.write("q\n".toByteArray(Charsets.US_ASCII))
                proc.outputStream.flush()
            }
            val exited = runCatching {
                proc.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)
            }.getOrDefault(false)
            if (!exited && proc.isAlive) {
                proc.destroyForcibly()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isCancelled.set(true)
            activeProcess.value?.let { proc ->
                if (proc.isAlive) {
                    runCatching {
                        proc.outputStream.write("q\n".toByteArray(Charsets.US_ASCII))
                        proc.outputStream.flush()
                    }
                    proc.destroy()
                }
            }
        }
    }

    Dialog(onDismissRequest = {
        if (!isDownloadRunning) onDismissRequest()
    }) {
        Surface(
            modifier = Modifier
                .width(620.dp)
                .clip(AppDimens.RadiusCard)
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            color = AppleColors.CardBackground,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 顶部标题
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = AppleColors.SystemGreen,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = "资源嗅探与视频下载",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                        )
                    }
                    if (!isDownloadRunning) {
                        AppTooltip("关闭") {
                            IconButton(onClick = onDismissRequest, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "关闭", tint = AppleColors.LabelSecondary)
                            }
                        }
                    }
                }

                Text(
                    text = "支持粘贴视频号嗅探流、M3U8 直播/回放流、FLV 直播流、以及 MP4 网络直链，一键无损存盘到本地导出目录。",
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                )

                // 链接输入与嗅探
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        errorMessage = null
                    },
                    label = { Text("视频或直播流媒体链接 (HTTP / HTTPS)") },
                    placeholder = { Text("例如 https://.../live.flv?sign=xxx 或 .m3u8 网址") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isDownloadRunning,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val target = urlInput.trim()
                            if (!ResourceSnifferEngine.isValidUrl(target)) {
                                errorMessage = "请输入合法的 http:// 或 https:// 协议网络链接"
                                return@OutlinedButton
                            }
                            isSniffing = true
                            errorMessage = null
                            sniffResult = null
                            coroutineScope.launch {
                                val (ok, info) = withContext(Dispatchers.IO) {
                                    val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/128.0.0.0 Safari/537.36"
                                    val headAttempt = runCatching {
                                        val req = Request.Builder().url(target).header("User-Agent", ua).head().build()
                                        Http.client.newCall(req).execute().use { resp ->
                                            val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                                            Triple(resp.code, resp.header("Content-Type"), len)
                                        }
                                    }.getOrNull()

                                    val finalAttempt = if (headAttempt == null || headAttempt.first in setOf(403, 405)) {
                                        runCatching {
                                            val getReq = Request.Builder()
                                                .url(target)
                                                .header("User-Agent", ua)
                                                .header("Range", "bytes=0-0")
                                                .get()
                                                .build()
                                            Http.client.newCall(getReq).execute().use { resp ->
                                                val totalFromRange = resp.header("Content-Range")
                                                    ?.substringAfterLast('/')
                                                    ?.trim()
                                                    ?.toLongOrNull()
                                                val len = totalFromRange ?: resp.header("Content-Length")?.toLongOrNull() ?: -1L
                                                Triple(resp.code, resp.header("Content-Type"), len)
                                            }
                                        }.getOrNull() ?: headAttempt
                                    } else {
                                        headAttempt
                                    }

                                    if (finalAttempt == null) {
                                        false to "探测请求失败：无法连接目标服务器（可直接尝试点击开始下载）"
                                    } else {
                                        ResourceSnifferEngine.formatProbeSummary(
                                            url = target,
                                            statusCode = finalAttempt.first,
                                            contentType = finalAttempt.second,
                                            contentLength = finalAttempt.third,
                                        )
                                    }
                                }
                                isSniffing = false
                                if (ok) sniffResult = info else errorMessage = info
                            }
                        },
                        enabled = !isSniffing && !isDownloadRunning && urlInput.isNotBlank(),
                        shape = AppDimens.RadiusControl,
                    ) {
                        if (isSniffing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("探测中…", fontSize = 12.sp)
                        } else {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("嗅探流格式", fontSize = 12.sp)
                        }
                    }
                }

                sniffResult?.let { info ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SurfaceElevated)
                            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(text = info, fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }
                }

                // 错误提示
                errorMessage?.let { err ->
                    Text(text = "⚠ $err", fontSize = 12.sp, color = AppleColors.SystemRed)
                }

                // 下载进度条与指标
                if (isDownloadRunning) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SurfaceElevated)
                            .padding(14.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        color = AppleColors.SystemGreen,
                                        strokeWidth = 2.dp,
                                    )
                                    Text("正在流式下载存盘中…", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.SystemGreen)
                                }
                                Text(
                                    text = "已耗时 ${elapsedSeconds}s · 已保存 ${Format.formatBytes(downloadedBytes)}",
                                    fontSize = 12.sp,
                                    style = TabularNumberStyle,
                                    color = AppleColors.LabelPrimary,
                                )
                            }
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                color = AppleColors.SystemGreen,
                                trackColor = AppleColors.HairlineBorder,
                            )
                        }
                    }
                }

                // 下载完成反馈
                completedFile?.let { file ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppDimens.RadiusControl)
                            .background(AppleColors.SystemGreen.copy(alpha = 0.12f))
                            .border(0.8.dp, AppleColors.SystemGreen.copy(alpha = 0.4f), AppDimens.RadiusControl)
                            .padding(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "✓ 下载完成：${file.name}（${Format.formatBytes(file.length())}）",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.SystemGreen,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { DesktopUtils.openDirectory(file.parentFile) },
                                    modifier = Modifier.height(28.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                ) {
                                    Text("打开文件目录", fontSize = 11.sp)
                                }
                                onPlayDownloaded?.let { play ->
                                    Button(
                                        onClick = { play(file); onDismissRequest() },
                                        modifier = Modifier.height(28.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                    ) {
                                        Text("立即播放", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 底部操作按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isDownloadRunning) {
                        Button(
                            onClick = {
                                isCancelled.set(true)
                                stopDownloadProcess(activeProcess.value)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemRed),
                            shape = AppDimens.RadiusControl,
                        ) {
                            Text("停止下载并保存")
                        }
                    } else {
                        TextButton(onClick = onDismissRequest) {
                            Text("关闭", color = AppleColors.LabelSecondary)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val target = urlInput.trim()
                                if (target.isBlank()) {
                                    errorMessage = "请先输入待下载的视频或直播流媒体链接"
                                    return@Button
                                }
                                if (!ResourceSnifferEngine.isValidUrl(target)) {
                                    errorMessage = "请输入合法的 http:// 或 https:// 协议网络链接"
                                    return@Button
                                }
                                isDownloadRunning = true
                                isCancelled.set(false)
                                completedFile = null
                                errorMessage = null
                                downloadedBytes = 0L
                                elapsedSeconds = 0L

                                coroutineScope.launch {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
                                    val (outputFile, tmpFile) = withContext(Dispatchers.IO) {
                                        val exportDir = ExportLibrary.root()
                                        exportDir.mkdirs()
                                        File(exportDir, "嗅探下载_${stamp}.mp4") to File(exportDir, ".嗅探下载_${stamp}.mp4.tmp")
                                    }

                                    // 轮询统计临时文件大小与已耗时
                                    val tracker = launch {
                                        val start = System.currentTimeMillis()
                                        while (isDownloadRunning) {
                                            delay(1000L)
                                            elapsedSeconds = (System.currentTimeMillis() - start) / 1000L
                                            downloadedBytes = withContext(Dispatchers.IO) {
                                                if (tmpFile.exists()) tmpFile.length() else downloadedBytes
                                            }
                                        }
                                    }

                                    var lastDiagnostic = ""
                                    val completed = withContext(Dispatchers.IO) {
                                        val ffmpegBin = FFmpegEngine.resolveFfmpegPath(MonitorHost.store.config.value.ffmpegPath)
                                        val cmd = listOf(ffmpegBin) + ResourceSnifferEngine.buildInteractiveFfmpegArgs(
                                            targetUrl = target,
                                            outputPath = tmpFile.absolutePath,
                                        )
                                        try {
                                            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
                                            activeProcess.value = proc
                                            val drainThread = Thread {
                                                runCatching {
                                                    proc.inputStream.bufferedReader().useLines { lines ->
                                                        lines.forEach { line ->
                                                            if (line.isNotBlank()) lastDiagnostic = line.trim()
                                                        }
                                                    }
                                                }
                                            }.apply {
                                                isDaemon = true
                                                start()
                                            }
                                            val code = proc.waitFor()
                                            drainThread.join(500)
                                            val okToPromote = (code == 0 || isCancelled.get()) &&
                                                tmpFile.exists() && tmpFile.length() > 0L
                                            if (okToPromote && AtomicFiles.promoteTemp(tmpFile, outputFile, replaceExisting = true)) {
                                                outputFile
                                            } else {
                                                runCatching { if (tmpFile.exists()) tmpFile.delete() }
                                                null
                                            }
                                        } catch (e: Exception) {
                                            if (lastDiagnostic.isBlank()) lastDiagnostic = e.message.orEmpty()
                                            runCatching { if (tmpFile.exists()) tmpFile.delete() }
                                            null
                                        } finally {
                                            activeProcess.value = null
                                        }
                                    }

                                    tracker.cancel()
                                    isDownloadRunning = false

                                    if (completed != null) {
                                        completedFile = completed
                                    } else {
                                        errorMessage = if (lastDiagnostic.isNotBlank()) {
                                            "下载失败：$lastDiagnostic"
                                        } else {
                                            "下载失败：流地址不可访问或网络中断"
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                            shape = AppDimens.RadiusControl,
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("开始嗅探下载")
                        }
                    }
                }
            }
        }
    }
}
