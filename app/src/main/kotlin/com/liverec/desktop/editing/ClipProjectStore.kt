package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 剪辑项目的落盘：**一个项目一个目录，目录里一份 `project.json`**。
 *
 * ## 目录里为什么只有这一份文件
 *
 * 将来要往项目里放的东西（用到的外部素材的副本）都落进**这同一个目录** ——
 * 用户删一个项目就是删一个目录，不会留下孤儿文件。
 *
 * ## 为什么读不懂就当这个项目不存在
 *
 * 半截 JSON 说明上次写到一半被打断（进程被杀），此时**没有**任何一版内容是能信的 ——
 * 猜一版出来会让用户以为草稿还在。丢掉它，别的项目照常。
 */
data class ClipProjectEntry(val id: String, val project: ClipProject, val updatedAtMillis: Long)

class ClipProjectStore(private val root: File) {

    private val canonicalRootPath: String =
        runCatching { root.toPath().toAbsolutePath().normalize().toString() }.getOrElse { root.absoluteFile.path }

    /** Reserved-write outcome so callers distinguish IO failure from superseded/deleted skips. */
    enum class WriteResult {
        WRITTEN,
        SKIPPED_STALE,
        FAILED,
        ;

        val ok: Boolean get() = this != FAILED
    }

    private fun gateFor(id: String): WriteGate {
        val key = "$canonicalRootPath${File.separator}$id"
        return sharedWriteGates.computeIfAbsent(key) { WriteGate() }
    }

    /** 读不到 / 读不懂一律 `null`。绝不猜。 */
    fun read(id: String): ClipProject? {
        if (!isValidId(id)) return null
        val file = fileOf(id)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return decodeClipProject(text)
    }

    /**
     * Reserve the next monotonic write version for [id].
     * Any older in-flight write or subsequent `delete` invalidates earlier versions.
     */
    fun reserveWrite(id: String): Long? {
        if (!isValidId(id)) return null
        return gateFor(id).version.incrementAndGet()
    }

    /**
     * Atomically write [project] only if [version] is still the latest reservation for [id]
     * and the project has not been deleted or overwritten in the meantime.
     */
    fun writeReserved(id: String, project: ClipProject, version: Long): WriteResult {
        if (!isValidId(id)) {
            AppLog.w(TAG, "项目 id 不合法，拒绝写入：$id")
            return WriteResult.FAILED
        }
        val gate = gateFor(id)
        return synchronized(gate.lock) {
            if (gate.version.get() != version) {
                return@synchronized WriteResult.SKIPPED_STALE
            }
            val file = fileOf(id)
            runCatching {
                val text = encodeClipProject(project)
                AtomicFiles.writeTextAtomic(file, text)
                EditingStorage.notifyChanged()
                WriteResult.WRITTEN
            }.getOrElse {
                AppLog.w(TAG, "项目写不进去（不影响已经录好的东西）：$id：${it.message}")
                WriteResult.FAILED
            }
        }
    }

    /**
     * 写一个项目。目录不存在就建。
     *
     * @return 是否写成功。**失败不抛** —— 编辑器是边改边存的，为一次几十字节的
     *   写入把用户正在编辑的界面崩掉，代价完全不成比例。
     */
    fun write(id: String, project: ClipProject): Boolean {
        if (!isValidId(id)) {
            AppLog.w(TAG, "项目 id 不合法，拒绝写入：$id")
            return false
        }
        val gate = gateFor(id)
        return synchronized(gate.lock) {
            gate.version.incrementAndGet()
            val file = fileOf(id)
            runCatching {
                val text = encodeClipProject(project)
                AtomicFiles.writeTextAtomic(file, text)
                EditingStorage.notifyChanged()
                true
            }.getOrElse {
                AppLog.w(TAG, "项目写不进去（不影响已经录好的东西）：$id：${it.message}")
                false
            }
        }
    }

    /**
     * 新建一个空项目，返回它的 id；建不出来返回 `null`。
     *
     * [nowMillis] 显式传进来而不是内部取当前时间，是为了能在 JVM 上钉住
     * 「同一秒建两个」这条边界。
     */
    fun create(name: String, nowMillis: Long): String? {
        val base = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMillis))
        for (suffix in 1..MAX_ID_ATTEMPTS) {
            val id = if (suffix == 1) base else "${base}_$suffix"
            val dir = dirOf(id)
            // mkdirs 的返回值就是「这个 id 归我了」的凭据：目录已经存在时它返回 false，
            // 于是同一秒里的第二次新建会自动落到 _2 上，而不是覆盖前一个草稿
            if (!dir.mkdirs()) continue
            val ok = write(
                id,
                ClipProject(
                    name = cleanProjectName(name),
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                ),
            )
            if (!ok) {
                runCatching { dir.deleteRecursively() }
                return null
            }
            return id
        }
        AppLog.w(TAG, "同一秒里建了太多项目，放弃：$base")
        return null
    }

    /** 所有读得出来的项目，最近改过的在前。 */
    fun list(): List<ClipProjectEntry> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        val entries = ArrayList<ClipProjectEntry>(dirs.size)
        for (dir in dirs) {
            val id = dir.name
            val project = read(id) ?: continue
            entries += ClipProjectEntry(id, project, File(dir, FILE_NAME).lastModified())
        }
        // 文件系统的修改时间精度只到秒甚至两秒，同一批建的项目会打平 ——
        // 用 id（建的时间戳）当第二判据，顺序才是稳定的
        return entries.sortedWith(
            compareByDescending<ClipProjectEntry> { it.updatedAtMillis }.thenByDescending { it.id },
        )
    }

    /**
     * 删掉一个项目（连同它的整个目录）。不存在返回 `false`。
     *
     * 先删 `media/` 等除 `project.json` 外的全部子项，全部成功后最后再删 `project.json` 与目录本身，
     * 避免 Windows 下媒体文件仍被占用时先删掉 `project.json` 造成列表不可见的孤儿媒体目录。
     */
    fun delete(id: String): Boolean {
        if (!isValidId(id)) return false
        val gate = gateFor(id)
        return synchronized(gate.lock) {
            gate.version.incrementAndGet()
            val dir = dirOf(id)
            if (!dir.exists()) return@synchronized false
            val projectFile = fileOf(id)
            for (child in dir.listFiles().orEmpty()) {
                if (child.name == FILE_NAME) continue
                val ok = if (child.isDirectory) child.deleteRecursively() else child.delete()
                if (!ok && child.exists()) {
                    AppLog.w(TAG, "删除草稿子项失败（可能正被占用），保留 project.json 以防残留孤儿目录：${child.absolutePath}")
                    return@synchronized false
                }
            }
            if (projectFile.exists() && !projectFile.delete() && projectFile.exists()) {
                AppLog.w(TAG, "删除 project.json 失败：${projectFile.absolutePath}")
                return@synchronized false
            }
            dir.delete()
            val removed = !dir.exists()
            if (removed) EditingStorage.notifyChanged()
            removed
        }
    }

    fun dirOf(id: String): File = File(root, id)

    fun fileOf(id: String): File = File(dirOf(id), FILE_NAME)

    /**
     * id 只允许我们自己生成的那套字符。
     *
     * 白名单而不是黑名单：这个 id 会被直接当成**目录名**拼进路径，而 `../`、
     * `a/b`、`a\\b`（Windows）都能跳出 [root]。白名单漏不了。
     */
    private fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)

    private class WriteGate {
        val lock = Any()
        val version = java.util.concurrent.atomic.AtomicLong(0L)
    }

    companion object {
        private const val TAG = "ClipProjectStore"

        /** 进程级按规范目录路径共享写门控，即使直接 new ClipProjectStore 也不会互相绕过。 */
        private val sharedWriteGates = java.util.concurrent.ConcurrentHashMap<String, WriteGate>()

        /** 项目文件的固定名字。 */
        const val FILE_NAME = "project.json"

        private const val MAX_ID_ATTEMPTS = 500
        private val ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
