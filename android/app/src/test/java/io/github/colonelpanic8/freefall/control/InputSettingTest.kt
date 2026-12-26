package io.github.colonelpanic8.freefall.control

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputSettingTest {
    private val ids = setOf("app/app.control.Input", "app/.control.Input")

    @Test
    fun acceptsTheExactLongOrShortComponentWhileWaitingForBinding() {
        assertTrue(inputServiceListed("other/.Reader:app/app.control.Input:other/.Voice", ids))
        assertTrue(inputServiceListed("app/.control.Input", ids))
    }

    @Test
    fun missingDisabledOrUnrelatedServiceDoesNotEnableTyping() {
        assertFalse(inputServiceListed(null, ids))
        assertFalse(inputServiceListed("", ids))
        assertFalse(inputServiceListed("app.debug/app.control.Input:app/.control.InputOther:extra.app/app.control.Input", ids))
    }
}
