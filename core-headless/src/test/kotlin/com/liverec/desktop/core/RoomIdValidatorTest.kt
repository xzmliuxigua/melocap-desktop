package com.liverec.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RoomIdValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun acceptsValidRoomIds() {
        assertTrue(RoomIdValidator.isValidRoomId("21452505"))
        assertTrue(RoomIdValidator.isValidRoomId("abc_123-xyz"))
        assertTrue(RoomIdValidator.isValidRoomId("web:12345678"))
        assertTrue(RoomIdValidator.isValidRoomId("room:987654321"))
        assertTrue(RoomIdValidator.isValidForPath("21452505"))
        assertTrue(RoomIdValidator.isValidForPath("kuaishou_user-01"))
    }

    @Test
    fun rejectsTraversalAndIllegalChars() {
        val bad = listOf(
            "",
            "   ",
            ".",
            "..",
            "../../etc/passwd",
            "..\\windows\\system32",
            "a/b",
            "a\\b",
            "room..1",
            "room.",
            "room\u0000id",
            "room*id",
            "room?id",
            "room\"id",
            "room<id>",
            "room|id",
            "a".repeat(129),
        )
        for (input in bad) {
            assertFalse("validateForPath should reject '$input'", RoomIdValidator.isValidForPath(input))
            assertFalse("validateRoomId should reject '$input'", RoomIdValidator.isValidRoomId(input))
        }
        assertFalse("validateForPath should reject trailing space", RoomIdValidator.isValidForPath("room "))
        assertFalse(RoomIdValidator.isValidForPath("web:12345"))
        assertFalse(RoomIdValidator.isValidRoomId("evil:12345"))
        assertFalse(RoomIdValidator.isValidRoomId("web:CON"))
    }

    @Test
    fun rejectsWindowsReservedDeviceNames() {
        val reserved = listOf(
            "CON", "con", "PRN", "AUX", "NUL",
            "COM1", "com9", "LPT1", "lpt9",
            "NUL.txt", "con.json", "COM3.bak",
        )
        for (name in reserved) {
            assertTrue("isWindowsReservedName should detect '$name'", RoomIdValidator.isWindowsReservedName(name))
            assertFalse("validateForPath should reject '$name'", RoomIdValidator.isValidForPath(name))
            assertFalse("validateRoomId should reject '$name'", RoomIdValidator.isValidRoomId(name))
        }
        assertEquals("_CON", RoomIdValidator.sanitizeForStorage("CON"))
        assertEquals("_nul", RoomIdValidator.sanitizeForStorage("nul"))
    }

    @Test
    fun checksCanonicalRootBoundary() {
        val root = tempFolder.newFolder("recordings")
        val inside = File(root, "bilibili/room1")
        val outside = File(tempFolder.root, "recordings_evil/room1")
        val traversal = File(root, "../outside")

        assertTrue(RoomIdValidator.isWithinRoot(root, inside))
        assertTrue(RoomIdValidator.isWithinRoot(root, root, allowRoot = true))
        assertFalse(RoomIdValidator.isWithinRoot(root, root, allowRoot = false))
        assertFalse(RoomIdValidator.isWithinRoot(root, outside))
        assertFalse(RoomIdValidator.isWithinRoot(root, traversal))
    }
}
