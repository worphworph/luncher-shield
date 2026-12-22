package com.luncher.launcher.settings

import android.view.KeyEvent
import android.widget.SeekBar
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GraphicDimSliderTest {
    @Test fun `slider has full range with independent live values and dpad steps`() {
        val slider = GraphicDimSlider(RuntimeEnvironment.getApplication())
        val seek = slider.getChildAt(1) as SeekBar
        var value = -1
        slider.changed = { value = it }
        slider.show(0)
        assertEquals(100, seek.max)
        assertEquals(0, slider.value)
        seek.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(5, slider.value)
        assertEquals(5, value)
        slider.show(100)
        assertEquals(100, slider.value)
        seek.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(95, value)
        slider.show(0)
        assertEquals(0, slider.value)
    }
}
