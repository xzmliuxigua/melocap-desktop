package com.liverec.desktop.core

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.editing.baseNameOf
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import java.util.TimeZone

class FileNamingTemplateTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun fixedTimeMillis(): Long = Calendar.getInstance(utc).apply {
        clear()
        set(2026, Calendar.DECEMBER, 26, 21, 30, 45)
    }.timeInMillis

    @Test
    fun `default templates match legacy naming byte for byte`() {
        val ts = fixedTimeMillis()
        assertEquals(
            "20261226_213045",
            FileNamingTemplate.renderSessionDirName(
                template = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
                anchorName = "主播A",
                roomId = "12345",
                atMillis = ts,
                zone = utc,
            ),
        )
        assertEquals(
            "20261226_213045_主播A",
            FileNamingTemplate.renderExportFileName(
                template = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
                name = "主播A",
                atMillis = ts,
                zone = utc,
            ),
        )
        assertEquals(
            "20261226_213045",
            FileNamingTemplate.renderExportFileName(
                template = FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
                name = "",
                atMillis = ts,
                zone = utc,
            ),
        )
    }

    @Test
    fun `custom zh and en tokens render cleanly and collapse missing optional fields`() {
        val ts = fixedTimeMillis()
        assertEquals(
            "20261226_213045_B站_今晚冲分_原画",
            FileNamingTemplate.renderSessionDirName(
                template = "{日期}_{时间}_{平台}_{标题}_{画质}",
                anchorName = "小瓜",
                roomId = "21452505",
                title = "今晚冲分",
                platformName = "B站",
                qualityLabel = "原画",
                atMillis = ts,
                zone = utc,
            ),
        )
        // 空标题不会留下多余双下划线或尾部下划线
        assertEquals(
            "20261226_213045_B站",
            FileNamingTemplate.renderSessionDirName(
                template = "{date}_{time}_{title}_{platform}",
                title = null,
                platformName = "B站",
                atMillis = ts,
                zone = utc,
            ),
        )
        assertTrue(FileNamingTemplate.usesTitleToken("{日期}_{标题}"))
        assertTrue(FileNamingTemplate.usesTitleToken("{date}_{TITLE}"))
        assertFalse(FileNamingTemplate.usesTitleToken("{日期}_{时间}"))
    }

    @Test
    fun `sanitizes illegal Windows chars, slashes, traversal dots, reserved names and long strings`() {
        val ts = fixedTimeMillis()
        val rendered = FileNamingTemplate.renderSessionDirName(
            template = "../{主播名}/{标题}:*?\"<>|",
            anchorName = "a/b\\c",
            title = "foo..bar",
            atMillis = ts,
            zone = utc,
        )
        assertFalse(rendered.contains('/'))
        assertFalse(rendered.contains('\\'))
        assertFalse(rendered.contains(".."))
        assertFalse(rendered.contains(':'))
        assertFalse(rendered.contains('*'))
        assertEquals("a_b_c_foo_bar", rendered)

        // Windows 保留设备名保护（含带扩展名/尾空格情形）
        val reserved = FileNamingTemplate.renderExportFileName(
            template = "{名称}",
            name = "CON",
            atMillis = ts,
            zone = utc,
        )
        assertEquals("_CON", reserved)
        val reservedWithSpace = FileNamingTemplate.renderExportFileName(
            template = "{名称}",
            name = "CON .ext",
            atMillis = ts,
            zone = utc,
        )
        assertEquals("_CON .ext", reservedWithSpace)

        // Emoji UTF-16 代理对边界截断不残留孤立高代理
        val emojiTitle = "A".repeat(FileNamingTemplate.MAX_SESSION_DIR_LENGTH - 1) + "\uD83C\uDF49"
        val emojiClamped = FileNamingTemplate.renderSessionDirName(
            template = "{标题}",
            title = emojiTitle,
            atMillis = ts,
            zone = utc,
        )
        assertTrue(emojiClamped.length <= FileNamingTemplate.MAX_SESSION_DIR_LENGTH)
        assertFalse(Character.isHighSurrogate(emojiClamped.last()))

        // 长度限制
        val longTitle = "超长标题".repeat(60)
        val clamped = FileNamingTemplate.renderSessionDirName(
            template = "{日期}_{标题}",
            title = longTitle,
            atMillis = ts,
            zone = utc,
        )
        assertTrue(clamped.length <= FileNamingTemplate.MAX_SESSION_DIR_LENGTH)
    }

    @Test
    fun `RecordingStorage, ExportLibrary, FilmLibrary and ConfigCodec honor custom naming templates`() {
        val ts = fixedTimeMillis()
        val recRoot = temp.newFolder("rec")
        val dir1 = RecordingStorage.newSessionDir(
            platform = PlatformId.BILIBILI,
            roomId = "21452505",
            streamerName = "测试主播",
            rootDir = recRoot,
            roomTitle = "上分夜",
            qualityLabel = "原画",
            nameTemplate = "{日期}_{标题}_{画质}",
            atMillis = ts,
            zone = utc,
        )
        val dir2 = RecordingStorage.newSessionDir(
            platform = PlatformId.BILIBILI,
            roomId = "21452505",
            streamerName = "测试主播",
            rootDir = recRoot,
            roomTitle = "上分夜",
            qualityLabel = "原画",
            nameTemplate = "{日期}_{标题}_{画质}",
            atMillis = ts,
            zone = utc,
        )
        assertEquals("20261226_上分夜_原画", dir1.name)
        assertEquals("20261226_上分夜_原画_2", dir2.name)

        val exportRoot = temp.newFolder("export")
        val clip1 = File(temp.root, "c1.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val clip2 = File(temp.root, "c2.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val archived1 = ExportLibrary.importClip(
            source = clip1,
            sourceStartedAtMillis = ts,
            anchorName = "测试主播",
            rootDir = exportRoot,
            zone = utc,
            fileNameTemplate = "{平台}_{名称}_{日期}",
            platformName = "斗鱼",
        )
        val archived2 = ExportLibrary.importClip(
            source = clip2,
            sourceStartedAtMillis = ts,
            anchorName = "测试主播",
            rootDir = exportRoot,
            zone = utc,
            fileNameTemplate = "{平台}_{名称}_{日期}",
            platformName = "斗鱼",
        )
        assertNotNull(archived1)
        assertNotNull(archived2)
        assertEquals("斗鱼_测试主播_20261226.mp4", archived1!!.name)
        assertEquals("斗鱼_测试主播_20261226_2.mp4", archived2!!.name)

        // ExportLibrary 仍能正常解析自定义命名作品（不崩、保留展示名），且不把 8 位房号当未来日期进位
        val parsed = checkNotNull(ExportLibrary.parse(archived1, utc))
        assertEquals("斗鱼_测试主播_20261226", parsed.label)
        assertEquals(null, ExportLibrary.parseTimestamp("21452505", "213045", utc))
        val roomPrefixed = File(exportRoot, "21452505_213045.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val parsedRoomPrefixed = checkNotNull(ExportLibrary.parse(roomPrefixed, utc))
        assertEquals("21452505_213045", parsedRoomPrefixed.label)

        // FilmLibrary 自定义模板
        assertEquals(
            "成片_开场高光",
            baseNameOf(ts, "开场高光", fileNameTemplate = "成片_{名称}"),
        )

        // ConfigCodec 与 ConfigTransfer 往返保留自定义模板，且安全处理显式 JSON null
        val original = MonitorConfig(
            sessionDirNameTemplate = "{日期}_{时间}_{标题}",
            exportFileNameTemplate = "{主播名}_{日期}_{时间}",
        )
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(original))
        assertEquals("{日期}_{时间}_{标题}", decoded.sessionDirNameTemplate)
        assertEquals("{主播名}_{日期}_{时间}", decoded.exportFileNameTemplate)

        val nullJson = org.json.JSONObject()
            .put("sessionDirNameTemplate", org.json.JSONObject.NULL)
            .put("exportFileNameTemplate", org.json.JSONObject.NULL)
        val decodedNull = ConfigCodec.decodeConfig(nullJson)
        assertEquals(FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE, decodedNull.sessionDirNameTemplate)
        assertEquals(FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE, decodedNull.exportFileNameTemplate)

        val exportedText = ConfigTransfer.export(original, emptyList(), ts)
        val imported = checkNotNull(ConfigTransfer.parse(exportedText))
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), imported)
        assertEquals("{日期}_{时间}_{标题}", applied.sessionDirNameTemplate)
        assertEquals("{主播名}_{日期}_{时间}", applied.exportFileNameTemplate)
    }
}
