package com.example.apkextractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class PendingExportTest {
    @Test
    fun failedWriteDiscardsOnlyTheNewExport() {
        val downloads = mutableMapOf("previous" to "valid APK")
        var published = false

        assertThrows(IOException::class.java) {
            writePendingExport(
                write = {
                    downloads["pending"] = "partial APK"
                    throw IOException("Disk full")
                },
                publish = { published = true },
                discard = { downloads.remove("pending") },
            )
        }

        assertEquals(mapOf("previous" to "valid APK"), downloads)
        assertFalse(published)
    }

    @Test
    fun failedPublicationKeepsTheCleanupErrorAsContext() {
        val publishError = IOException("Could not publish")
        val cleanupError = IOException("Could not delete pending row")

        val failure = assertThrows(IOException::class.java) {
            writePendingExport(
                write = {},
                publish = { throw publishError },
                discard = { throw cleanupError },
            )
        }

        assertSame(publishError, failure)
        assertSame(cleanupError, failure.suppressed.single())
    }

    @Test
    fun publishesOnlyAfterTheWriteFinishes() {
        val calls = mutableListOf<String>()

        val result = writePendingExport(
            write = { calls.add("complete") },
            publish = { calls.add("publish"); "saved.apk" },
            discard = { calls.add("discard") },
        )

        assertEquals("saved.apk", result)
        assertEquals(listOf("complete", "publish"), calls)
    }
}
