package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 从外面导进来的视频，在项目里叫什么名、放在哪儿。
 *
 * ## 为什么要**拷一份**进项目目录，而不是记住那个原路径
 *
 * 用户 2026-10-07：「可以从外面导入视频」。文件选择器给的是一个
 * 指向**别人管的**文件的路径：
 *
 * - 那份文件可以被用户挪走、删掉，而项目里存的是一个**几周后还要用**的东西
 *   —— 导出那一刻才发现打不开；
 * - `editing/` 整个目录要能被整体拷走，而一个外部路径跟不了 ——
 *   换台机器恢复出来的项目会指向一个不存在的位置。
 *
 * 所以：**导入时把内容拷进 `editing/projects/<id>/media/`**，项目从此自给自足，
 * 「删项目 = 删一个目录」这条也继续成立（不留孤儿）。
 *
 * ## 存进 project.json 的是**相对项目目录**的路径
 *
 * 绝对路径换机器、换个存储位置就对不上了，而 `media/xxx.mp4` 只要项目还在原地
 * 就还能用。读的时候走 [RecordingStorage.resolveRelative]那道安全检查，
 * 所以这里**不做任何路径判断** —— 拼路径和验路径各只有一处。
 *
 * 这一层不碰 AWT、不碰系统文件选择器，所以能在 JVM 上打表测。
 */

/** 项目目录下放导入素材的那一层。 */
const val MEDIA_DIR = "media"

/**
 * 一个项目的素材目录。**不建目录**（和 `nextFilmFile` 同一个约定：
 * 出路径的函数不产生副作用，建目录是拷贝那一步的事）。
 */
fun mediaDirOf(projectDir: File): File = File(projectDir, MEDIA_DIR)

/**
 * 导入的素材在盘上叫什么。判据和成片是同一套：`yyyyMMdd_HHmmss_洗过的原名.扩展名`。
 *
 * 时间戳取下**导入时刻**而不是原文件的 mtime：而「什么时候进的这个项目」是这个副本自己的属性。
 */
internal fun importedFileName(atMillis: Long, originalName: String): String =
    baseNameOf(atMillis, stemOf(originalName)) + extensionOf(originalName)

/**
 * 下一个可用的素材文件。**同一秒导入两个同名文件不会互相覆盖。**
 */
internal fun nextImportedFile(dir: File, atMillis: Long, originalName: String): File =
    uniqueFileIn(dir, baseNameOf(atMillis, stemOf(originalName)), extensionOf(originalName))

/**
 * 卡片上显示的名字：去掉我们自己的时间戳前缀和扩展名。
 *
 * **认不出时间戳就原样显示**：用户可能自己往 `media/` 里拷过文件。
 */
internal fun importedDisplayName(fileName: String): String {
    val stem = stemOf(fileName).takeIf { it.isNotBlank() } ?: fileName
    return stripStampPrefix(stem)?.second?.takeIf { it.isNotBlank() } ?: stem
}

// ───────────────────── 拷贝进来 ─────────────────────

/**
 * 拷贝中的临时后缀。
 *
 * `renameTo` 在同一个文件系统上是**原子**的：改名成功的那一刻，`media/` 里
 * 出现的就是一份**完整**的素材。直接写到最终名字的话，拷到一半被打断
 * 会留下一个 `.mp4`：它有几百 MB、看起来就是一份素材，而 FFmpeg 读它只会说
 * 「解不了这段流」。
 */
internal const val COPYING_SUFFIX = ".copying"

/** 拷贝中的临时文件：和落地文件**同目录**（跨目录改名就不是原子操作了）。 */
internal fun copyingFileFor(target: File): File = File(target.parentFile, target.name + COPYING_SUFFIX)

/**
 * 把一份外部素材拷进项目的 `media/`，成功返回落地的那个文件。
 *
 * ## 返回 `null` 的四种情形，一个都不含糊
 *
 * 源打不开、读到一半断了、拷出来是 0 字节、改名失败。
 * **四种都不留东西** —— 半截文件、0 字节文件都不留。
 *
 * ## 为什么要 `suspend`
 *
 * 拷一份视频是几秒到几十秒的事，中间**必须**能被取消。
 *
 * @param open 打开源。**由调用方给**（真机上是文件选择器那一套）——
 *   这样这一层只认 `InputStream`，整个拷贝流程能在 JVM 上打表测
 * @return 落地文件；拿不到时 `null`
 */
suspend fun importExternalMedia(
    projectDir: File,
    originalName: String,
    atMillis: Long,
    open: () -> InputStream?,
): File? = withContext(Dispatchers.IO) {
    val dir = mediaDirOf(projectDir).apply { mkdirs() }
    val target = nextImportedFile(dir, atMillis, originalName)
    val temp = copyingFileFor(target)

    try {
        val input = open()
        if (input == null) {
            AppLog.w(TAG, "导入的素材打不开：$originalName")
            return@withContext null
        }
        input.use { source -> temp.outputStream().use { sink -> pump(source, sink) } }

        // 0 字节的副本是一份**空**素材（源本身就是空的）
        if (temp.length() <= 0L) {
            AppLog.w(TAG, "导入的素材是空的：$originalName")
            return@withContext null
        }

        // 取消检查放在改名**之前**：一旦改名成功，它就已经是一份「项目可以引用的素材」了
        currentCoroutineContext().ensureActive()
        if (!moveAtomicIfAbsent(temp, target)) {
            AppLog.w(TAG, "素材改名失败：${temp.name}")
            return@withContext null
        }
        AppLog.i(TAG, "导入素材 ${target.name}（${RecordingStorage.formatSize(target.length())}）")
        target
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "导入素材失败：${e.message}", e)
        null
    } finally {
        // 成功时它已经被改名走了（不存在）；失败和取消时它就是那半截文件
        if (temp.exists()) temp.delete()
    }
}

private fun moveAtomicIfAbsent(temp: File, target: File): Boolean {
    if (target.exists()) return false
    if (temp.renameTo(target)) return true
    return try {
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        true
    } catch (_: AtomicMoveNotSupportedException) {
        runCatching {
            Files.move(temp.toPath(), target.toPath())
            true
        }.getOrDefault(false)
    } catch (_: Exception) {
        false
    }
}

/** 把源倒进目标。**每个块之间检查一次取消**。 */
private suspend fun pump(input: InputStream, sink: OutputStream) {
    val buffer = ByteArray(COPY_BUFFER_BYTES)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        sink.write(buffer, 0, read)
    }
}

/**
 * 清掉上次没拷完的素材，返回清出来的字节数。
 *
 * 走的是「项目目录 → media 目录」两层，不递归。**只认 [COPYING_SUFFIX] 这个完整后缀**，
 * 别的一律不碰 —— 同一层里躺着的是用户真正在用的素材，清错一个就是**删他的东西**。
 *
 * 这是启动路径上跑的，所以异常一律吞掉：一个清理动作不该让 App 起不来。
 */
fun sweepCopies(projectsRoot: File): Long = try {
    var freed = 0L
    for (projectDir in projectsRoot.listFiles().orEmpty()) {
        for (file in mediaDirOf(projectDir).listFiles().orEmpty()) {
            if (!file.isFile || !file.name.endsWith(COPYING_SUFFIX)) continue
            val size = file.length()
            if (file.delete()) {
                freed += size
                AppLog.i(TAG, "清掉没拷完的素材 ${file.name}（${RecordingStorage.formatSize(size)}）")
            } else {
                AppLog.w(TAG, "没拷完的素材删不掉：${file.absolutePath}")
            }
        }
    }
    freed
} catch (e: Exception) {
    AppLog.e(TAG, "清理导入残留失败：${e.message}", e)
    0L
}

// ───────────────────── 内部 ─────────────────────

/**
 * 认得出的扩展名。FFmpeg 是**按内容**认容器的，扩展名只是给别人看的。
 */
private val SAFE_EXTENSION = Regex("""\.[A-Za-z0-9]{1,5}""")

/**
 * 取扩展名。**只留一个形状可信的点后缀**，别的都退回 `.mp4`。
 *
 * 这里是文件名里最容易出事的一个口子：`"x./../y"` 最后那个点后面是 `./y`，
 * 直接拼进文件名就等于把一个**子目录**塞了进去。
 */
private fun extensionOf(originalName: String): String {
    val candidate = originalName.substringAfterLast('.', "")
    val ext = ".$candidate"
    return if (SAFE_EXTENSION.matches(ext)) ext.lowercase() else ".mp4"
}

/**
 * 去掉扩展名之后剩下的那一半，也就是「用户给这个名字起的部分」。
 *
 * `trimEnd('.')` 是配合 `cleanFilmName` 那条末尾句点规矩的。
 */
private fun stemOf(name: String): String = name.substringBeforeLast('.', name).trimEnd('.')

private const val TAG = "ExternalMedia"

/** 拷贝用的缓冲区。64 KiB：瓶颈是存储，块再大也不会更快。 */
private const val COPY_BUFFER_BYTES = 1 shl 16
