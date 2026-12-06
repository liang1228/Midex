package com.midex.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayProfileStoreTest {
    @Test
    fun builtInProfilesHaveValidParameters() {
        val builtIns = DisplayProfileStore.builtInProfiles
        assertEquals(3, builtIns.size)
        assertTrue(builtIns.all { it.builtIn })
        assertTrue(builtIns.any { it.width == 2560 && it.height == 1440 })
        assertTrue(builtIns.any { it.width == 3840 && it.height == 2160 })
        assertTrue(builtIns.any { it.width == 1920 && it.height == 1080 })
    }

    @Test
    fun sanitizeRejectsInvalidAndClampsBounds() {
        assertNull(DisplayProfileStore.sanitizeNewProfile("   ", 2560, 1440, 240, 120f))
        assertNull(DisplayProfileStore.sanitizeNewProfile("TooSmall", 320, 240, 240, 60f))
        assertNull(DisplayProfileStore.sanitizeNewProfile("TooHuge", 9000, 5000, 240, 60f))

        val clamped = DisplayProfileStore.sanitizeNewProfile("  办公副屏  ", 2560, 1600, 999, -5f)
        assertNotNull(clamped)
        assertEquals("办公副屏", clamped!!.name)
        assertEquals(480, clamped.dpi)
        assertEquals(0f, clamped.fps, 0.001f)
        assertFalse(clamped.builtIn)
    }

    @Test
    fun customProfileJsonRoundTripAndCorruptionResilience() {
        val sample = listOf(
            DisplayProfile("c1", "2K 120Hz", 2560, 1440, 240, 120f, builtIn = false),
            DisplayProfile("c2", "带鱼屏", 3440, 1440, 220, 100f, builtIn = false),
            DisplayProfile("b1", "IgnoredBuiltIn", 1920, 1080, 200, 60f, builtIn = true),
        )
        val json = DisplayProfileStore.serializeCustomProfiles(sample)
        val parsed = DisplayProfileStore.parseCustomProfiles(json)
        assertEquals(2, parsed.size)
        assertEquals("2K 120Hz", parsed[0].name)
        assertEquals(2560, parsed[0].width)
        assertEquals(120f, parsed[0].fps, 0.01f)
        assertEquals("带鱼屏", parsed[1].name)
        assertEquals(3440, parsed[1].width)

        assertTrue(DisplayProfileStore.parseCustomProfiles(null).isEmpty())
        assertTrue(DisplayProfileStore.parseCustomProfiles("not-json").isEmpty())
        assertTrue(DisplayProfileStore.parseCustomProfiles("[{\"width\":100}]").isEmpty())
    }
}
