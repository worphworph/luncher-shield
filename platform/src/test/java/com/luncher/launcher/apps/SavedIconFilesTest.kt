package com.luncher.launcher.apps

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SavedIconFilesTest {
    @Test fun `snapshot survives source removal and is shared by all tiles`() {
        val context = RuntimeEnvironment.getApplication()
        val files = SavedIconFiles(context)
        val pkg = "test.example.pack"
        val name = "calendar_blue"
        assertTrue(files.save(pkg, name) { ColorDrawable(Color.BLUE) })
        assertTrue(files.save(pkg, name) { error("duplicate must not read original again") })
        assertEquals(1, files.list().count { it.packageName == pkg && it.drawable == name })
        assertNotNull(SavedIconFiles(context).drawable(pkg, name))
        assertNotNull(files.thumbnail(pkg, name, 48))
        assertTrue(files.delete(pkg, name))
        assertNull(files.drawable(pkg, name))
    }

    @Test fun `cannot save missing or invalid resources`() {
        val files = SavedIconFiles(RuntimeEnvironment.getApplication())
        assertFalse(files.save("test.invalid.pack", "missing") { null })
        assertFalse(files.save("../outside", "calendar") { ColorDrawable(Color.RED) })
        assertFalse(files.save("test.invalid.pack", "../outside") { ColorDrawable(Color.RED) })
    }
}
