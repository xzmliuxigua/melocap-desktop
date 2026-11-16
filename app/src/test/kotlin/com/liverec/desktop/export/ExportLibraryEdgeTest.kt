package com.liverec.desktop.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.TimeZone

class ExportLibraryEdgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parse recognizes trailing timestamp from sniffer downloads while preserving date-only stem`() {
        val dir = tempFolder.newFolder("exports")
        val tz = TimeZone.getTimeZone("Asia/Shanghai")

        val snifferFile = File(dir, "嗅探下载_20261114_120000.mp4").apply { writeText("x") }
        val snifferItem = ExportLibrary.parse(snifferFile, tz)
        assertNotNull(snifferItem)
        assertEquals("嗅探下载", snifferItem!!.label)
        assertTrue(snifferItem.atMillis > 0L)

        val dateOnlyFile = File(dir, "20261022_143950.mp4").apply { writeText("y") }
        val dateOnlyItem = ExportLibrary.parse(dateOnlyFile, tz)
        assertNotNull(dateOnlyItem)
        assertEquals("", dateOnlyItem!!.label)
    }

    @Test
    fun `root handles path with no parent cleanly`() {
        val driveRoot = File(if (File.separatorChar == '\\') """C:\""" else "/")
        val resolved = ExportLibrary.root(driveRoot)
        assertEquals("LiveRecExport", resolved.name)
    }
}
