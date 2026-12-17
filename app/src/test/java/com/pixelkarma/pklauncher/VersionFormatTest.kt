package com.pixelkarma.pklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VersionFormatTest {
    @Test fun matchesVersionCodesFromTheThreeAppBuilds() {
        assertEquals(31L, VersionFormat.MAJOR_MINOR.read("0.31\n"))
        assertEquals(2014L, VersionFormat.MAJOR_MINOR_PATCH.read("0.2.14"))
        assertEquals(1005L, VersionFormat.MAJOR_MINOR_PATCH.read("0.1.5"))
        assertEquals(42L, VersionFormat.CODE.read("42"))
    }

    @Test fun comparesNumericVersionsAcrossDigitBoundaries() {
        assertEquals(1_010_012L, VersionFormat.MAJOR_MINOR_PATCH.read("1.10.12"))
        assertEquals(100_003L, VersionFormat.MAJOR_MINOR.read("1.3"))
    }

    @Test fun rejectsInvalidOrOverflowingVersions() {
        assertThrows(IllegalArgumentException::class.java) { VersionFormat.CODE.read("0") }
        assertThrows(IllegalArgumentException::class.java) { VersionFormat.CODE.read("2147483648") }
        assertThrows(IllegalArgumentException::class.java) { VersionFormat.MAJOR_MINOR.read("2.100000") }
        assertThrows(IllegalArgumentException::class.java) { VersionFormat.MAJOR_MINOR_PATCH.read("1.2.1000") }
        assertThrows(IllegalArgumentException::class.java) { VersionFormat.MAJOR_MINOR_PATCH.read("1.2") }
    }
}
