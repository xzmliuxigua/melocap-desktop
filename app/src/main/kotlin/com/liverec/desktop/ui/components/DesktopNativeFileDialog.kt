package com.liverec.desktop.ui.components

import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.Dialog
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * 统一 Windows 现代原生文件 / 文件夹选择对话框（替换复古白底 Swing `JFileChooser`）：
 * - 单选/多选/保存文件：调用 `java.awt.FileDialog`（Windows 上直连现代 Explorer Common Item Dialog，带快速访问与原生主题）
 * - 文件夹选择：Windows 上通过 JNA COM 调用现代 `IFileOpenDialog(FOS_PICKFOLDERS)`，失败或非 Windows 自动回退系统观感 `JFileChooser`
 * - 文件与目录混选：由于 Windows 现代文件框不支持单次同时选文件与文件夹，优雅回退系统观感 `JFileChooser(FILES_AND_DIRECTORIES)` 并居中于当前主窗
 */
object DesktopNativeFileDialog {

    private val CLSID_FILE_OPEN_DIALOG = Guid.CLSID("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")
    private val IID_IFILE_OPEN_DIALOG = Guid.IID("D57C7288-D4AD-4768-BE02-9D969532D960")
    private val IID_ISHELL_ITEM = Guid.IID("43826D1E-E718-42EE-BC55-A1E261C37BFE")
    private const val CLSCTX_INPROC_SERVER = 0x1
    private const val FOS_PICKFOLDERS = 0x00000020
    private const val FOS_FORCEFILESYSTEM = 0x00000040
    private const val FOS_PATHMUSTEXIST = 0x00000800
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()
    private const val HRESULT_ERROR_CANCELLED = 0x800704C7.toInt()

    private fun resolveOwnerWindow(explicit: Window? = null): Window? {
        if (explicit != null && explicit.isDisplayable) return explicit
        val focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
        if (focused != null && focused.isDisplayable) return focused
        return Frame.getFrames().firstOrNull { it.isShowing }
    }

    private fun createAwtFileDialog(owner: Window?, title: String, mode: Int): FileDialog = when (owner) {
        is Frame -> FileDialog(owner, title, mode)
        is Dialog -> FileDialog(owner, title, mode)
        else -> FileDialog(null as Frame?, title, mode)
    }

    private fun buildWindowsWildcard(extensions: List<String>): String? {
        val cleaned = extensions
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleaned.isEmpty()) return null
        return cleaned.joinToString(";") { "*.$it" }
    }

    /** 打开单个文件（优先使用 Windows 现代原生文件选择框）。 */
    fun pickOpenFile(
        title: String,
        extensions: List<String> = emptyList(),
        filterDescription: String? = null,
        initialDirectory: File? = null,
        owner: Window? = null,
    ): File? {
        val resolvedOwner = resolveOwnerWindow(owner)
        if (Platform.isWindows()) {
            val result = runCatching {
                val dialog = createAwtFileDialog(resolvedOwner, title, FileDialog.LOAD)
                initialDirectory?.takeIf { it.isDirectory }?.let { dialog.directory = it.absolutePath }
                buildWindowsWildcard(extensions)?.let { dialog.file = it }
                dialog.isMultipleMode = false
                dialog.isVisible = true
                val dir = dialog.directory
                val file = dialog.file
                dialog.dispose()
                if (!dir.isNullOrBlank() && !file.isNullOrBlank()) File(dir, file) else null
            }
            if (result.isSuccess) return result.getOrNull()
        }
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.FILES_ONLY
            initialDirectory?.takeIf { it.isDirectory }?.let { currentDirectory = it }
            if (extensions.isNotEmpty()) {
                fileFilter = FileNameExtensionFilter(
                    filterDescription ?: extensions.joinToString(", ") { "*.$it" },
                    *extensions.toTypedArray(),
                )
            }
        }
        return if (chooser.showOpenDialog(resolvedOwner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    /** 打开多个文件（优先使用 Windows 现代原生多选文件框）。 */
    fun pickOpenFiles(
        title: String,
        extensions: List<String> = emptyList(),
        filterDescription: String? = null,
        initialDirectory: File? = null,
        owner: Window? = null,
    ): List<File> {
        val resolvedOwner = resolveOwnerWindow(owner)
        if (Platform.isWindows()) {
            val result = runCatching {
                val dialog = createAwtFileDialog(resolvedOwner, title, FileDialog.LOAD)
                initialDirectory?.takeIf { it.isDirectory }?.let { dialog.directory = it.absolutePath }
                buildWindowsWildcard(extensions)?.let { dialog.file = it }
                dialog.isMultipleMode = true
                dialog.isVisible = true
                val files = dialog.files?.toList().orEmpty()
                dialog.dispose()
                files
            }
            if (result.isSuccess) return result.getOrNull().orEmpty()
        }
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.FILES_ONLY
            isMultiSelectionEnabled = true
            initialDirectory?.takeIf { it.isDirectory }?.let { currentDirectory = it }
            if (extensions.isNotEmpty()) {
                isAcceptAllFileFilterUsed = false
                fileFilter = FileNameExtensionFilter(
                    filterDescription ?: extensions.joinToString(", ") { "*.$it" },
                    *extensions.toTypedArray(),
                )
            }
        }
        return if (chooser.showOpenDialog(resolvedOwner) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFiles?.toList().orEmpty().ifEmpty { listOfNotNull(chooser.selectedFile) }
        } else {
            emptyList()
        }
    }

    /** 保存文件对话框（优先使用 Windows 现代原生保存框，自动保留默认文件名与推荐扩展名）。 */
    fun pickSaveFile(
        title: String,
        defaultFileName: String,
        extensions: List<String> = emptyList(),
        filterDescription: String? = null,
        initialDirectory: File? = null,
        owner: Window? = null,
    ): File? {
        val resolvedOwner = resolveOwnerWindow(owner)
        if (Platform.isWindows()) {
            val result = runCatching {
                val dialog = createAwtFileDialog(resolvedOwner, title, FileDialog.SAVE)
                initialDirectory?.takeIf { it.isDirectory }?.let { dialog.directory = it.absolutePath }
                dialog.file = defaultFileName
                dialog.isVisible = true
                val dir = dialog.directory
                val file = dialog.file
                dialog.dispose()
                if (!dir.isNullOrBlank() && !file.isNullOrBlank()) File(dir, file) else null
            }
            if (result.isSuccess) return result.getOrNull()
        }
        val chooser = JFileChooser().apply {
            dialogTitle = title
            initialDirectory?.takeIf { it.isDirectory }?.let { currentDirectory = it }
            selectedFile = File(defaultFileName)
            if (extensions.isNotEmpty()) {
                fileFilter = FileNameExtensionFilter(
                    filterDescription ?: extensions.joinToString(", ") { "*.$it" },
                    *extensions.toTypedArray(),
                )
            }
        }
        return if (chooser.showSaveDialog(resolvedOwner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    /** 选择单个目录（Windows 上调用现代 Explorer `IFileOpenDialog(FOS_PICKFOLDERS)`）。 */
    fun pickDirectory(
        title: String,
        initialDirectory: File? = null,
        owner: Window? = null,
    ): File? {
        val resolvedOwner = resolveOwnerWindow(owner)
        if (Platform.isWindows()) {
            val winResult = pickDirectoryWindowsModern(title, initialDirectory, resolvedOwner)
            if (winResult.handled) return winResult.file
        }
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
            initialDirectory?.takeIf { it.isDirectory }?.let { currentDirectory = it }
        }
        return if (chooser.showOpenDialog(resolvedOwner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    /** 文件与目录混选（如选择离线引擎/模型安装包或已解压目录），使用已配置系统观感并锚定主窗的对话框。 */
    fun pickFileOrDirectory(
        title: String,
        extensions: List<String> = emptyList(),
        filterDescription: String? = null,
        initialDirectory: File? = null,
        owner: Window? = null,
    ): File? {
        val resolvedOwner = resolveOwnerWindow(owner)
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
            initialDirectory?.takeIf { it.isDirectory }?.let { currentDirectory = it }
            if (extensions.isNotEmpty()) {
                fileFilter = FileNameExtensionFilter(
                    filterDescription ?: extensions.joinToString(", ") { "*.$it" },
                    *extensions.toTypedArray(),
                )
            }
        }
        return if (chooser.showOpenDialog(resolvedOwner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    private data class NativePickOutcome(val handled: Boolean, val file: File?)

    private fun comInvoke(comPtr: Pointer, vtableIndex: Int, vararg args: Any?): WinNT.HRESULT {
        val vtable = comPtr.getPointer(0)
        val fnPtr = vtable.getPointer(vtableIndex.toLong() * Native.POINTER_SIZE)
        val fn = Function.getFunction(fnPtr, Function.ALT_CONVENTION)
        val allArgs = Array<Any?>(args.size + 1) { idx -> if (idx == 0) comPtr else args[idx - 1] }
        return WinNT.HRESULT(fn.invokeInt(allArgs))
    }

    private fun comRelease(comPtr: Pointer?) {
        if (comPtr == null) return
        runCatching {
            val vtable = comPtr.getPointer(0)
            val fnPtr = vtable.getPointer(2L * Native.POINTER_SIZE)
            Function.getFunction(fnPtr, Function.ALT_CONVENTION).invokeInt(arrayOf<Any?>(comPtr))
        }
    }

    private fun pickDirectoryWindowsModern(
        title: String,
        initialDirectory: File?,
        owner: Window?,
    ): NativePickOutcome {
        var comInitialized = false
        var dialogPtr: Pointer? = null
        var folderItemPtr: Pointer? = null
        var resultItemPtr: Pointer? = null
        var pathMemPtr: Pointer? = null
        return try {
            val initHr = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_APARTMENTTHREADED)
            if (COMUtils.SUCCEEDED(initHr)) {
                comInitialized = true
            }
            val dialogRef = PointerByReference()
            val createHr = Ole32.INSTANCE.CoCreateInstance(
                CLSID_FILE_OPEN_DIALOG,
                null,
                CLSCTX_INPROC_SERVER,
                IID_IFILE_OPEN_DIALOG,
                dialogRef,
            )
            if (COMUtils.FAILED(createHr) || dialogRef.value == null) {
                return NativePickOutcome(handled = false, file = null)
            }
            dialogPtr = dialogRef.value

            // IFileDialog::GetOptions (10) -> SetOptions (9)
            val optsRef = IntByReference()
            if (COMUtils.SUCCEEDED(comInvoke(dialogPtr, 10, optsRef))) {
                val nextOpts = optsRef.value or FOS_PICKFOLDERS or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST
                comInvoke(dialogPtr, 9, nextOpts)
            }

            // IFileDialog::SetTitle (17)
            if (title.isNotBlank()) {
                comInvoke(dialogPtr, 17, WString(title))
            }

            // 可选设置初始目录：SHCreateItemFromParsingName -> IFileDialog::SetFolder (12)
            initialDirectory?.takeIf { it.isDirectory }?.let { dir ->
                runCatching {
                    val shell32 = NativeLibrary.getInstance("shell32")
                    val fn = shell32.getFunction("SHCreateItemFromParsingName", Function.ALT_CONVENTION)
                    val itemRef = PointerByReference()
                    val hr = WinNT.HRESULT(
                        fn.invokeInt(arrayOf<Any?>(WString(dir.absolutePath), Pointer.NULL, Guid.REFIID(IID_ISHELL_ITEM), itemRef)),
                    )
                    if (COMUtils.SUCCEEDED(hr) && itemRef.value != null) {
                        folderItemPtr = itemRef.value
                        comInvoke(dialogPtr, 12, folderItemPtr)
                    }
                }
            }

            val hwndPtr = owner?.let {
                runCatching { Native.getComponentPointer(it) }.getOrNull()
            } ?: Pointer.NULL

            // IModalWindow::Show (3)
            val showHr = comInvoke(dialogPtr, 3, hwndPtr)
            if (showHr.toInt() == HRESULT_ERROR_CANCELLED) {
                return NativePickOutcome(handled = true, file = null)
            }
            if (COMUtils.FAILED(showHr)) {
                return NativePickOutcome(handled = false, file = null)
            }

            // IFileDialog::GetResult (20)
            val resultRef = PointerByReference()
            if (COMUtils.FAILED(comInvoke(dialogPtr, 20, resultRef)) || resultRef.value == null) {
                return NativePickOutcome(handled = true, file = null)
            }
            resultItemPtr = resultRef.value

            // IShellItem::GetDisplayName (5)
            val pathRef = PointerByReference()
            if (COMUtils.FAILED(comInvoke(resultItemPtr, 5, SIGDN_FILESYSPATH, pathRef)) || pathRef.value == null) {
                return NativePickOutcome(handled = true, file = null)
            }
            pathMemPtr = pathRef.value
            val selectedPath = pathMemPtr.getWideString(0)
            NativePickOutcome(handled = true, file = selectedPath.takeIf { it.isNotBlank() }?.let(::File))
        } catch (_: Throwable) {
            NativePickOutcome(handled = false, file = null)
        } finally {
            if (pathMemPtr != null) {
                runCatching { Ole32.INSTANCE.CoTaskMemFree(pathMemPtr) }
            }
            comRelease(resultItemPtr)
            comRelease(folderItemPtr)
            comRelease(dialogPtr)
            if (comInitialized) {
                runCatching { Ole32.INSTANCE.CoUninitialize() }
            }
        }
    }
}
