package com.example.mviapp.core.ui.display

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 显示设置是三态（自动 / 开 / 关），不是布尔开关。
 * 这些用例保证手动改过之后仍能回到「跟随设备识别」。
 */
class DisplayStateTest {

    @Test
    fun `auto follows device detection`() {
        assertTrue(DisplayState(preference = EInkPreference.AUTO, isEInkDevice = true).enabled)
        assertFalse(DisplayState(preference = EInkPreference.AUTO, isEInkDevice = false).enabled)
    }

    @Test
    fun `explicit on off override device detection`() {
        assertTrue(DisplayState(preference = EInkPreference.ON, isEInkDevice = false).enabled)
        assertFalse(DisplayState(preference = EInkPreference.OFF, isEInkDevice = true).enabled)
    }

    @Test
    fun `switching back to auto restores device default`() {
        val manual = DisplayState(preference = EInkPreference.OFF, isEInkDevice = true)
        assertFalse(manual.enabled)
        assertTrue(manual.copy(preference = EInkPreference.AUTO).enabled)
        assertTrue(manual.copy(preference = EInkPreference.ON).enabled)
    }
}
