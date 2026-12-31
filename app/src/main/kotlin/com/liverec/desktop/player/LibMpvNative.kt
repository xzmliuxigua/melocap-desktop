package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.PointerByReference
import java.io.File

/**
 * `libmpv-2`（mpv 0.42+ C ABI）最小安全 JNA 映射：
 * - 显式指定 UTF-8 字符编码，严格对齐官方 `include/mpv/client.h` 与 `include/mpv/render.h` ABI；
 * - 覆盖实例创建/初始化/安全销毁、选项与异步属性/命令、事件轮询及 `MPV_RENDER_API_TYPE_SW` 离屏渲染接口。
 */
internal interface LibMpvApi : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_set_property_async(ctx: Pointer, replyUserdata: Long, name: String, format: Int, data: Pointer): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_unobserve_property(ctx: Pointer, registeredReplyUserdata: Long): Int
    fun mpv_free(data: Pointer)
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): MpvEvent?
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_error_string(error: Int): String?

    fun mpv_render_context_create(res: PointerByReference, mpv: Pointer, params: MpvRenderParam): Int
    fun mpv_render_context_set_update_callback(ctx: Pointer, callback: MpvRenderUpdateCallback?, callbackCtx: Pointer?)
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_render(ctx: Pointer, params: MpvRenderParam): Int
    fun mpv_render_context_report_swap(ctx: Pointer)
    fun mpv_render_context_free(ctx: Pointer)

    interface MpvRenderUpdateCallback : Callback {
        fun invoke(ctx: Pointer?)
    }

    @Structure.FieldOrder("type", "data")
    class MpvRenderParam : Structure() {
        @JvmField var type: Int = 0
        @JvmField var data: Pointer? = null
    }

    @Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
    class MpvEvent : Structure() {
        @JvmField var event_id: Int = 0
        @JvmField var error: Int = 0
        @JvmField var reply_userdata: Long = 0L
        @JvmField var data: Pointer? = null
    }

    @Structure.FieldOrder("name", "format", "data")
    class MpvEventProperty : Structure {
        @JvmField var name: Pointer? = null
        @JvmField var format: Int = 0
        @JvmField var data: Pointer? = null

        constructor() : super()
        constructor(peer: Pointer?) : super(peer) {
            read()
        }
    }
}

internal object LibMpvConst {
    const val MPV_FORMAT_NONE = 0
    const val MPV_FORMAT_STRING = 1
    const val MPV_FORMAT_FLAG = 3
    const val MPV_FORMAT_INT64 = 4
    const val MPV_FORMAT_DOUBLE = 5

    const val MPV_EVENT_NONE = 0
    const val MPV_EVENT_SHUTDOWN = 1
    const val MPV_EVENT_COMMAND_REPLY = 5
    const val MPV_EVENT_START_FILE = 6
    const val MPV_EVENT_END_FILE = 7
    const val MPV_EVENT_FILE_LOADED = 8
    const val MPV_EVENT_SEEK = 20
    const val MPV_EVENT_PLAYBACK_RESTART = 21
    const val MPV_EVENT_PROPERTY_CHANGE = 22

    const val MPV_END_FILE_REASON_EOF = 0
    const val MPV_END_FILE_REASON_STOP = 2
    const val MPV_END_FILE_REASON_QUIT = 3
    const val MPV_END_FILE_REASON_ERROR = 4
    const val MPV_END_FILE_REASON_REDIRECT = 5

    const val MPV_RENDER_PARAM_INVALID = 0
    const val MPV_RENDER_PARAM_API_TYPE = 1
    const val MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME = 12
    const val MPV_RENDER_PARAM_SKIP_RENDERING = 13
    const val MPV_RENDER_PARAM_SW_SIZE = 17
    const val MPV_RENDER_PARAM_SW_FORMAT = 18
    const val MPV_RENDER_PARAM_SW_STRIDE = 19
    const val MPV_RENDER_PARAM_SW_POINTER = 20

    const val MPV_RENDER_UPDATE_FRAME = 1L
    const val MPV_RENDER_API_TYPE_SW = "sw"
}

/**
 * `libmpv` 动态库懒定位与单次加载器（仅应在后台 IO 线程触发，避免阻塞 Swing EDT）：
 * - 按“显式配置 → 安装/运行目录 → FFmpeg 同级目录 → 开发态工具链 → 系统 PATH”顺序发现 `libmpv-2.dll`；
 * - 任一环境缺失或加载失败时安全返回 `null`，由调用方无缝回退内置 FFmpeg 管线。
 */
internal object LibMpvRuntime {
    private const val TAG = "LibMpv"
    private val lock = Any()
    private val jnaOptions = mapOf<String, Any>(Library.OPTION_STRING_ENCODING to "UTF-8")

    @Volatile private var loaded = false
    @Volatile private var cachedApi: LibMpvApi? = null
    @Volatile private var cachedSource: String? = null

    val isAvailable: Boolean
        get() = loadOrNull() != null

    val resolvedLibraryPath: String?
        get() = cachedSource

    fun loadOrNull(ffmpegPath: String? = null): LibMpvApi? {
        if (loaded) return cachedApi
        synchronized(lock) {
            if (loaded) return cachedApi
            if (System.getProperty("melocap.disableLibmpv").equals("true", ignoreCase = true)) {
                loaded = true
                AppLog.i(TAG, "已通过 melocap.disableLibmpv=true 禁用 libmpv，将使用 FFmpeg 回退管线")
                return null
            }
            val candidates = discoverCandidates(ffmpegPath)
            for (candidate in candidates) {
                val api = runCatching { Native.load(candidate, LibMpvApi::class.java, jnaOptions) }.getOrNull()
                if (api != null) {
                    cachedApi = api
                    cachedSource = candidate
                    loaded = true
                    AppLog.i(TAG, "libmpv 进程内播放引擎加载成功：$candidate")
                    return api
                }
            }
            loaded = true
            AppLog.i(TAG, "未检测到 libmpv 动态库，监控室将自动回退 FFmpeg 解码管线")
            return null
        }
    }

    internal fun discoverCandidates(
        ffmpegPath: String? = null,
        isWindows: Boolean = Platform.isWindows(),
        explicitProp: String? = System.getProperty("melocap.libmpv"),
        explicitEnv: String? = System.getenv("MELOCAP_LIBMPV"),
        userDir: String? = System.getProperty("user.dir"),
        jpackageAppPath: String? = System.getProperty("jpackage.app-path"),
    ): List<String> {
        val result = LinkedHashSet<String>()
        fun addIfFile(path: String?) {
            val clean = path?.trim().orEmpty()
            if (clean.isEmpty()) return
            val f = File(clean)
            if (f.isFile) result += f.absolutePath
        }

        val libNames = if (isWindows) {
            listOf("libmpv-2.dll", "mpv-2.dll")
        } else if (Platform.isMac()) {
            listOf("libmpv.2.dylib", "libmpv.dylib")
        } else {
            listOf("libmpv.so.2", "libmpv.so")
        }

        addIfFile(explicitProp)
        addIfFile(explicitEnv)

        val dirs = LinkedHashSet<File>()
        val isPackagedInstall = !jpackageAppPath.isNullOrBlank()
        jpackageAppPath?.trim()?.takeIf { it.isNotEmpty() }?.let { exe ->
            File(exe).parentFile?.let { dirs += it }
        }
        runCatching {
            LibMpvRuntime::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { uri ->
                val jarFile = File(uri)
                jarFile.parentFile?.let { p ->
                    dirs += p
                    p.parentFile?.let { dirs += it }
                }
            }
        }
        userDir?.trim()?.takeIf { it.isNotEmpty() }?.let { ud ->
            val root = File(ud)
            dirs += root
            dirs += File(root, "app")
            dirs += File(root, "packaging/libmpv")
        }
        ffmpegPath?.trim()?.takeIf { it.isNotEmpty() }?.let { ff ->
            File(ff).parentFile?.let { dirs += it }
        }
        // 仅在非 jpackage 安装态（本地开发调试/单测）才兜底探测开发工具链，避免正式安装版探测不存在的盘符
        if (isWindows && !isPackagedInstall) {
            dirs += File("E:\\AI\\toolchain\\libmpv")
        }

        for (dir in dirs) {
            if (!dir.isDirectory) continue
            for (name in libNames) {
                val f = File(dir, name)
                if (f.isFile) result += f.absolutePath
            }
        }

        for (name in libNames) {
            result += name
        }
        return result.toList()
    }

    internal fun resetForTest() {
        synchronized(lock) {
            loaded = false
            cachedApi = null
            cachedSource = null
        }
    }
}
