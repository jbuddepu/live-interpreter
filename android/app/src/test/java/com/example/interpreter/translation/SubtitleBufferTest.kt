package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleBufferTest {

    @Test
    fun `keeps last 6 entries and updates simpleEnglish asynchronously`() {
        val buffer = SubtitleBuffer(maxLines = 6)

        val first = buffer.addFinal("Eins", "One")
        for (i in 2..8) {
            buffer.addFinal("DE $i", "EN $i")
        }

        val snap = buffer.snapshot()
        assertEquals(6, snap.size)
        assertEquals("EN 3", snap.first().english)
        assertEquals("EN 8", snap.last().english)

        // Updating an evicted entry is a safe no-op
        buffer.setSimplifiedEnglish(first.id, "1")
        assertEquals("EN 3", buffer.snapshot().first().english)

        // Updating an active entry populates simpleEnglish
        val lastId = snap.last().id
        val updated = buffer.setSimplifiedEnglish(lastId, "Simple 8")
        assertEquals("Simple 8", updated.last().simpleEnglish)
        assertNull(updated.first().simpleEnglish)
    }
}
