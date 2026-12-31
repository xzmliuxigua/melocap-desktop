package com.liverec.desktop.export

import java.io.Closeable
import java.io.File
import java.nio.file.Path

/** 进程内媒体路径租约。目录与其子路径冲突，互不相关的文件不用等待对方的 I/O。 */
object MediaPathLeases {
    enum class Kind { EXPORT, SUBTITLE, EXCLUSIVE, CONVERSION, UPLOAD }

    private val held = mutableSetOf<Lease>()

    class Lease constructor(val kind: Kind, val paths: Set<Path>) : Closeable {
        override fun close() {
            synchronized(held) { held.remove(this) }
        }
    }

    fun key(file: File): Path = file.canonicalFile.toPath()

    private fun overlaps(a: Path, b: Path) = a.startsWith(b) || b.startsWith(a)

    fun tryAcquire(kind: Kind, files: Collection<File>): Lease? {
        val paths = files.mapTo(mutableSetOf(), ::key)
        return synchronized(held) {
            val conflict = held.any { other ->
                (kind == Kind.EXCLUSIVE || other.kind == Kind.EXCLUSIVE) &&
                    paths.any { path -> other.paths.any { overlaps(path, it) } }
            }
            if (conflict) null else Lease(kind, paths).also { held.add(it) }
        }
    }

    fun busy(kind: Kind, file: File): Boolean {
        val path = key(file)
        return synchronized(held) { held.any { it.kind == kind && it.paths.any { p -> overlaps(p, path) } } }
    }

    fun paths(kind: Kind): Set<String> = synchronized(held) {
        held.filter { it.kind == kind }.flatMapTo(mutableSetOf()) { lease -> lease.paths.map { it.toString() } }
    }
}
