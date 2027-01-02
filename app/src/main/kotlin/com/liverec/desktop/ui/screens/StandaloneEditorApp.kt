package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.EditorHostRegistry
import com.liverec.desktop.editing.StandaloneEditorHost
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.WatermelonIcon
import com.liverec.desktop.ui.components.formatClock
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.io.File

/**
 * 独立剪辑工作台桌面启动参数（`MeloCap --editor ...`）。
 *
 * 特点：
 * - 不初始化 `MonitorHost`、不启动录播守护、不抢主应用 `app.lock`；
 * - 共用同一套 [ClipEditorScreen] 与草稿格式，日后可直接单独打包成独立软件。
 */
data class StandaloneEditorArgs(
    val workspaceDir: File,
    val recordingsDir: File? = null,
    val initialProjectId: String? = null,
    val ffmpegPath: String? = null,
)

internal fun parseStandaloneEditorArgs(args: Array<String>): StandaloneEditorArgs {
    fun valueAfter(flag: String): String? {
        val idx = args.indexOf(flag)
        return if (idx >= 0 && idx + 1 < args.size) args[idx + 1] else null
    }
    val home = System.getProperty("user.home") ?: "."
    val workspace = valueAfter("--editor-workspace")?.let(::File)
        ?: valueAfter("--workspace")?.let(::File)
        ?: File(home, "LiveRecEditing")
    val recordings = valueAfter("--editor-recordings")?.let(::File)
        ?: valueAfter("--recordings")?.let(::File)
    val projectId = valueAfter("--editor-project") ?: valueAfter("--project")
    val ffmpeg = valueAfter("--ffmpeg")
    return StandaloneEditorArgs(
        workspaceDir = workspace.absoluteFile,
        recordingsDir = recordings?.absoluteFile,
        initialProjectId = projectId?.takeIf { it.isNotBlank() },
        ffmpegPath = ffmpeg?.takeIf { it.isNotBlank() },
    )
}

fun launchStandaloneEditor(parsed: StandaloneEditorArgs) {
    val host = StandaloneEditorHost(
        workspaceDir = parsed.workspaceDir,
        customRecordingsRoot = parsed.recordingsDir,
        ffmpegPathOverride = parsed.ffmpegPath,
    )
    EditorHostRegistry.install(host)
    runCatching {
        val logDir = File(host.editingRoot(), ".logs").apply { mkdirs() }
        AppLog.attachFile(File(logDir, "standalone-editor.log"))
    }
    AppLog.i("StandaloneEditor", "启动独立剪辑工作台：workspace=${host.editingRoot().absolutePath}")

    application {
        val windowState = rememberWindowState(
            position = WindowPosition(Alignment.Center),
            size = DpSize(1360.dp, 860.dp),
        )
        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "西瓜剪辑 · MeloCap Editor (独立模式)",
            icon = WatermelonIcon.asPainter(),
        ) {
            LaunchedEffect(window) {
                window.minimumSize = java.awt.Dimension(980, 640)
            }
            LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                var activeProjectId by remember { mutableStateOf(parsed.initialProjectId) }
                val projectId = activeProjectId
                if (projectId == null) {
                    StandaloneProjectPicker(
                        host = host,
                        onOpenProject = { activeProjectId = it },
                    )
                } else {
                    ClipEditorScreen(
                        projectId = projectId,
                        onBack = { activeProjectId = null },
                        editorHost = host,
                    )
                }
            }
        }
    }
}

@Composable
private fun StandaloneProjectPicker(
    host: StandaloneEditorHost,
    onOpenProject: (String) -> Unit,
) {
    val store = remember(host) { host.projectsStore() }
    var refreshKey by remember { mutableLongStateOf(0L) }
    var entries by remember { mutableStateOf<List<ClipProjectEntry>>(emptyList()) }
    var newName by remember { mutableStateOf("") }

    LaunchedEffect(refreshKey) {
        entries = store.list()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EditorColors.Background)
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.Movie, contentDescription = null, tint = EditorColors.Accent, modifier = Modifier.size(28.dp))
            Column {
                Text(
                    text = "西瓜剪辑 · 独立工作台",
                    color = EditorColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "工作区：${host.editingRoot().absolutePath}",
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                placeholder = { Text("输入新草稿名称（如：高光混剪）", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val created = store.create(newName.ifBlank { "未命名剪辑" }, System.currentTimeMillis())
                    if (created != null) {
                        newName = ""
                        onOpenProject(created)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = EditorColors.Accent,
                    contentColor = Color.Black,
                ),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建草稿", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(EditorDimens.RadiusControl)
                    .background(EditorColors.Panel)
                    .border(1.dp, EditorColors.Divider, EditorDimens.RadiusControl),
                contentAlignment = Alignment.Center,
            ) {
                Text("还没有剪辑草稿，点击上方「新建草稿」即可开始", color = EditorColors.TextSecondary, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(EditorDimens.RadiusControl)
                            .background(EditorColors.Panel)
                            .border(1.dp, EditorColors.Divider, EditorDimens.RadiusControl)
                            .clickable { onOpenProject(entry.id) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(entry.project.name.ifBlank { "未命名剪辑" }, color = EditorColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "ID ${entry.id} · ${entry.project.segments.size} 段 · ${formatClock(entry.project.durationMillis)}",
                                color = EditorColors.TextSecondary,
                                fontSize = 11.sp,
                                style = TabularNumberStyle,
                            )
                        }
                        AppTooltip(tr("删除草稿")) {
                            IconButton(
                                onClick = {
                                    if (store.delete(entry.id)) refreshKey++
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除草稿", tint = EditorColors.TextTertiary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
    }
}
