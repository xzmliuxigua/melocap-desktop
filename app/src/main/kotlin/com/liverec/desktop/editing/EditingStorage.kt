package com.liverec.desktop.editing

import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 剪辑专区的东西放在哪。
 *
 * ```
 * ~/LiveRecEditing/                 ← 和 ~/LiveRecRecordings 平级
 *   ├── projects/
 *   │   └── 20261007_213045/project.json     ← 一个草稿一个目录
 *   │                        /media/…            ← 导入素材的副本
 *   └── films/
 *       └── 20261007_214500_开场三分钟.mp4    ← 导出的成片，全平铺
 * ```
 *
 * ## ★ 必须是录制根目录的**兄弟目录**，绝不能放它里面
 *
 * `RecordingStorage.sessions()` 是这么扫的：把根目录下每个目录当成一个「房间」、
 * 再把它下面的每个目录当成一场录制。剪辑的东西一旦落到录制目录里面，
 * **每一个草稿、每一个项目名都会变成文件页里的一场录制**：用户会看到
 * 「房间 editing、房间 projects」这种从没录过的假房间，占用统计和清理配额也会把它们算进去 ——
 * 而 `RecordingCleaner` 会**真的去删**它们。
 */
object EditingStorage {

    private const val ROOT_NAME = "LiveRecEditing"
    private const val PROJECTS_DIR = "projects"
    private const val FILMS_DIR = "films"

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    internal fun notifyChanged() {
        _revision.update { it + 1L }
    }

    fun root(recordingsRoot: File = RecordingStorage.root()): File =
        recordingsRoot.absoluteFile.parentFile?.let { File(it, ROOT_NAME) }
            ?: File(System.getProperty("user.home") ?: ".", ".liverec/editing")

    /** 根据显式剪辑工作区根目录获取草稿目录（供独立模式、CLI 与 MCP 使用）。 */
    fun projectsRootOf(editingRoot: File): File = File(editingRoot.absoluteFile, PROJECTS_DIR)

    /** 根据显式剪辑工作区根目录获取成片目录（供独立模式、CLI 与 MCP 使用）。 */
    fun filmsRootOf(editingRoot: File): File = File(editingRoot.absoluteFile, FILMS_DIR)

    /** 根据显式剪辑工作区根目录获取单个草稿目录。 */
    fun projectDirOf(editingRoot: File, id: String): File = File(projectsRootOf(editingRoot), id)

    /** 草稿目录。里面一个项目一个子目录，见 [ClipProjectStore]。 */
    fun projectsRoot(recordingsRoot: File = RecordingStorage.root()): File =
        projectsRootOf(root(recordingsRoot))

    /** 成片目录。**全平铺**，一个项目可以往这里丢很多版，见 `listFilms`。 */
    fun filmsRoot(recordingsRoot: File = RecordingStorage.root()): File =
        filmsRootOf(root(recordingsRoot))

    private val projectStores = ConcurrentHashMap<String, ClipProjectStore>()

    /** 根据显式剪辑工作区根目录获取共享 WriteGate 的草稿库。 */
    fun projectsOf(editingRoot: File): ClipProjectStore {
        val dir = projectsRootOf(editingRoot)
        val key = runCatching { dir.canonicalFile.path }.getOrElse { dir.absoluteFile.path }
        return projectStores.computeIfAbsent(key) { ClipProjectStore(dir) }
    }

    /** 当前机器上的草稿库（按规范化路径缓存单实例，确保跨页面共享同一 WriteGate）。 */
    fun projects(recordingsRoot: File = RecordingStorage.root()): ClipProjectStore =
        projectsOf(root(recordingsRoot))

    /**
     * 一个项目自己的目录。导入的素材副本放这儿的 `media/` 下。
     *
     * **成片本身不放这儿**（成片进 [filmsRoot]，删草稿不该连成片一起删）。
     */
    fun projectDir(id: String, recordingsRoot: File = RecordingStorage.root()): File =
        projectDirOf(root(recordingsRoot), id)
}
