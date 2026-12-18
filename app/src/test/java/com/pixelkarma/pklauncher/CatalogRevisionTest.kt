package com.pixelkarma.pklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CatalogRevisionTest {
    @Test fun addingAnAppChangesTheCatalogCacheRevision() {
        val previous = """{"schema":1,"apps":[{"packageId":"com.pixelkarma.pklauncher"}]}"""
        val current = """{"schema":1,"apps":[{"packageId":"com.pixelkarma.pklauncher"},{"packageId":"com.pixelkarma.pkfiles"}]}"""

        assertEquals(catalogRevision(current.encodeToByteArray()), catalogRevision(current.encodeToByteArray().copyOf()))
        assertNotEquals(catalogRevision(previous.encodeToByteArray()), catalogRevision(current.encodeToByteArray()))
    }
}
