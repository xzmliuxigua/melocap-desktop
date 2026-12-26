package com.liverec.desktop.editing

import com.liverec.desktop.core.FileNamingTemplate
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 成片库：**剪辑导出来的视频都集中在一个地方，日期也要标注上**（用户原话）。
 *
 * ## 为什么是平铺的一个目录，而不是按项目分树
 *
 * 用户找的是「我上周剪的那个」，不是「哪个草稿里导出的」。而且草稿删掉之后
 * 成片还得在 —— 成片才是他真正要留下的东西。所以成片落在 `editing/films/` 这个
 * **和项目目录平级**的地方，一个项目可以导出很多次、很多版。
 *
 * ## 名字里为什么钉着导出时刻
 *
 * 文件系统的 mtime 会被复制、同步、解压改掉，而**导出时刻是成片自己的属性**。
 * 钉进文件名之后，这个库搬去哪儿、被谁拷过，日期都还是对的 ——
 * 而「日期也要标注上」是这个功能被要求的一部分。
 */
data class FilmEntry(
    val file: File,
    /** 显示名：项目名，**不带时间戳前缀、不带扩展名**。 */
    val name: String,
    /** 导出时刻。文件名里那个时间戳；认不出来时退回文件的修改时间。 */
    val createdAtMillis: Long,
    /** 扫描构建时一次性快照的文件大小，避免组合期同步 `file.length()`。 */
    val sizeBytes: Long = file.length(),
    /** 扫描构建时一次性快照的最后修改时间，避免组合期同步 `file.lastModified()`。 */
    val lastModifiedMillis: Long = file.lastModified(),
    /** 扫描构建时一次性快照的规范路径，避免组合期同步 `file.canonicalPath`。 */
    val canonicalPath: String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath },
) {
    /**
     * 有内容才播得动。
     *
     * 0 字节的成片是**没导成**（进程被杀在建立文件和写入之间，或者磁盘满了）。
     * 它照样要列出来：藏起来的话用户看到的是「我导出的那个不见了」。
     */
    val isPlayable: Boolean get() = sizeBytes > 0L
}

/** 成片的扩展名。判据只认它 —— `.mp4.tmp`（写到一半）因此天然进不来。 */
const val FILM_SUFFIX = ".mp4"

/** 文件名里留给项目名的字符数。整条路径还要留给目录那一段。 */
private const val MAX_NAME_CHARS = 40

/**
 * 名字里不许出现的字符。
 *
 * `/` 和 `\\` 会把一个文件名变成**子目录**（导出会在最深那一层失败，而
 * `mkdirs` 从没建过中间目录），其余的要么在 Windows 上非法、要么会让
 * 「导出到电脑」那一步出各种怪事。项目名是用户自己敲的，什么都可能进来。
 */
private val UNSAFE_NAME_CHARS = Regex("[\\\\/:*?\"<>|]")

private const val STAMP_PATTERN = "yyyyMMdd_HHmmss"
private const val STAMP_LENGTH = 15

/** `20261007_213045_开场三分钟.mp4`。 */
fun filmFileName(
    atMillis: Long,
    name: String,
    fileNameTemplate: String = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
): String = baseNameOf(atMillis, name, fileNameTemplate) + FILM_SUFFIX

/**
 * 下一个可用的成片文件。**同一秒导两次不会互相覆盖。**
 *
 * 返回的是路径、不建文件（调用方写完才 rename 进去，全仓库一个写法）。
 */
fun nextFilmFile(
    dir: File,
    atMillis: Long,
    name: String,
    fileNameTemplate: String = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
): File =
    uniqueFileIn(dir, baseNameOf(atMillis, name, fileNameTemplate), FILM_SUFFIX)

/**
 * [dir] 里还没被占用的那个 `base + suffix`（撞了就往 `_2`、`_3` 排）。
 *
 * **只看这个名字此刻在不在，绝不建文件、绝不看大小** —— 调用方都是「先拿到路径，
 * 写完再 rename 进去」，中途那个半截文件不该被下一次调用当成「已占用」而让文件名跳号。
 */
internal fun uniqueFileIn(dir: File, base: String, suffix: String): File {
    var candidate = File(dir, base + suffix)
    var index = 2
    while (candidate.exists() && index <= MAX_COLLISION_ATTEMPTS) {
        candidate = File(dir, "${base}_$index$suffix")
        index++
    }
    return candidate
}

/**
 * 从文件名里读出导出时刻和项目名。**读不出来返回 `null`，不猜。**
 *
 * 判据是「前 15 个字符是一个合法的时间戳，紧跟一个下划线」。松一点
 * 会把 `2026_01_01_拍的开场.mp4` 这种用户自己命名的文件读成一个荒唐的日期。
 */
fun parseFilmName(fileName: String): Pair<Long, String>? {
    if (!fileName.endsWith(FILM_SUFFIX, ignoreCase = true)) return null
    return stripStampPrefix(fileName.dropLast(FILM_SUFFIX.length))
}

/**
 * [parseFilmName] 和 `importedDisplayName` 共用的那一半：只看**名字本身**
 *（已经去掉扩展名），剥掉我们自己的 `yyyyMMdd_HHmmss_` 前缀。
 *
 * @return 时刻 to 剩下的名字。名字可能是空的（时间戳后面什么都没有），
 *   那是合法的 —— 「有没有名字」由调用方决定怎么显示
 */
internal fun stripStampPrefix(stem: String): Pair<Long, String>? {
    if (stem.length < STAMP_LENGTH) return null
    val stamp = stem.substring(0, STAMP_LENGTH)
    // isLenient = false：不严的话 `20261301_000000`（13 月）会被它自己挪成明年 1 月，
    // 于是垃圾文件名的卡片上会显示一个像模像样的假日期
    val millis = runCatching {
        SimpleDateFormat(STAMP_PATTERN, Locale.US).apply { isLenient = false }.parse(stamp)?.time
    }.getOrNull() ?: return null

    val rest = stem.substring(STAMP_LENGTH)
    val name = when {
        rest.isEmpty() -> ""
        rest.startsWith("_") -> rest.substring(1)
        // 时间戳后面直接跟别的字符：这不是我们命名的，别把它当自己的文件读
        else -> return null
    }
    return millis to name
}

/** 目录里的所有成片，**最近导出的在最前面**。目录不存在时给空列表，不抛。 */
fun listFilms(dir: File): List<FilmEntry> {
    val files = dir.listFiles { f -> f.isFile && f.name.endsWith(FILM_SUFFIX, ignoreCase = true) }
        ?: return emptyList()
    return files
        .map { file ->
            val parsed = parseFilmName(file.name)
            val modified = file.lastModified()
            val size = file.length()
            val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            FilmEntry(
                file = file,
                // 没名字（时间戳后面什么都没有）时显示时间戳本身，
                // 而不是一行空白 —— 卡片上总得有东西能认出是哪一条
                name = parsed?.second?.takeIf { it.isNotBlank() }
                    ?: file.name.dropLast(FILM_SUFFIX.length),
                createdAtMillis = parsed?.first ?: modified,
                sizeBytes = size,
                lastModifiedMillis = modified,
                canonicalPath = canonical,
            )
        }
        .sortedWith(
            compareByDescending<FilmEntry> { it.createdAtMillis }.thenByDescending { it.file.name },
        )
}

// ───────────────────── 内部 ─────────────────────

/** [filmFileName] / [nextFilmFile] / `importedFileName` 三家共用的那一半：`时间戳_洗过的名字` 或用户自定义模板。 */
internal fun baseNameOf(
    atMillis: Long,
    name: String,
    fileNameTemplate: String = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
): String {
    if (fileNameTemplate != FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE) {
        return FileNamingTemplate.renderExportFileName(
            template = fileNameTemplate,
            name = name,
            anchorName = name,
            atMillis = atMillis,
        )
    }
    // 每次调用新建：`SimpleDateFormat` 不是线程安全的
    val stamp = SimpleDateFormat(STAMP_PATTERN, Locale.US).format(Date(atMillis))
    val clean = cleanFilmName(name)
    return if (clean.isEmpty()) stamp else "${stamp}_$clean"
}

/**
 * 把项目名洗成能进文件名的形状。
 *
 * 名字最后拼成的是 `名字 + 扩展名`，所以名字末尾的 `.` 会跟扩展名那个点
 * **拼出一个 `..`**（`x.` + `.mp4` ⇒ `x..mp4`）。它自己不是路径分隔符、
 * 也跳不出目录，但下一个拿 `contains("..")` 当安全检查的人会把一个**合法文件**
 * 判成非法。所以：连着的多个点并成一个，末尾的点全部去掉。
 */
internal fun cleanFilmName(name: String): String =
    name.replace(UNSAFE_NAME_CHARS, "-")
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex(" {2,}"), " ")
        .replace(Regex("\\.{2,}"), ".")
        .trim()
        .take(MAX_NAME_CHARS)
        .trim()
        .trimEnd('.')

/** 同一个名字撞了这么多次还没找到空位就放弃。现实中不会有第二次。 */
private const val MAX_COLLISION_ATTEMPTS = 1_000
