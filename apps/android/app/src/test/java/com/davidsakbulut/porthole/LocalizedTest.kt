package com.davidsakbulut.porthole

import com.davidsakbulut.porthole.i18n.Localized
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalizedTest {
    @Test
    fun emptyOrSystemFollowsThePhone() {
        assertEquals(Localized.SYSTEM, Localized.normalize(null))
        assertEquals(Localized.SYSTEM, Localized.normalize(""))
        assertEquals(Localized.SYSTEM, Localized.normalize("system"))
    }

    @Test
    fun turkishTagsMapToTurkish() {
        assertEquals(Localized.TURKISH, Localized.normalize("tr"))
        assertEquals(Localized.TURKISH, Localized.normalize("tr-TR"))
        assertEquals(Localized.TURKISH, Localized.normalize("tr-TR,en-US"))
    }

    @Test
    fun everythingElseIsEnglish() {
        assertEquals(Localized.ENGLISH, Localized.normalize("en"))
        assertEquals(Localized.ENGLISH, Localized.normalize("de-DE"))
        assertEquals(Localized.ENGLISH, Localized.normalize("en-GB,tr"))
    }

    @Test
    fun choicesStartWithSystemDefault() {
        assertEquals(listOf("system", "en", "tr"), Localized.choices)
    }
}
