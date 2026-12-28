package io.github.colonelpanic8.freefall.control

import io.github.colonelpanic8.freefall.data.PhonePlan
import io.github.colonelpanic8.freefall.data.SettingsSnapshot
import io.github.colonelpanic8.freefall.data.phonePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentModeTest {
    @Test
    fun manualAndVoiceAlwaysUseMainScreenEvenAfterRestoringEnhancedPreferences() {
        val restored =
            SettingsSnapshot(virtualDisplay = true, assistantHandsFree = true, allowLockedAssistant = true, independentControl = true)
        for (assistant in listOf(true, false)) {
            for (virtualSupported in listOf(true, false)) {
                assertEquals(PhonePlan(true, false, false), restored.phonePlan(assistant, virtualSupported))
            }
        }
        val enhanced = restored.copy(independentControl = false)
        assertEquals(PhonePlan(false, true, false), enhanced.phonePlan(assistant = false, virtualSupported = true))
        assertEquals(PhonePlan(false, true, true), enhanced.phonePlan(assistant = true, virtualSupported = true))
        assertTrue(enhanced.allowLockedAssistant)
    }

    @Test
    fun upgradeDoesNotChangeTheDefaultOrTheOrderOfEnhancedRoutes() {
        val legacy = SettingsSnapshot()
        assertEquals(PhonePlan(false, false, false), legacy.phonePlan(assistant = false, virtualSupported = true))
        assertEquals(PhonePlan(false, true, true), legacy.phonePlan(assistant = true, virtualSupported = true))
        assertEquals(legacy.backends, legacy.copy(independentControl = true).backends)
    }

    @Test
    fun replacedServiceAndSameObjectReconnectCannotInheritAnOldCommand() {
        val first = Any()
        var live: Any? = first
        var epoch = 1L
        val binding = SessionBinding(first, { live }, { epoch })
        assertTrue(binding.valid())
        live = null
        assertFalse(binding.valid())
        live = Any()
        assertFalse(binding.valid())
        epoch++
        live = first
        assertFalse(binding.valid())
        assertTrue(SessionBinding(first, { live }, { epoch }).valid())
    }
}
