package com.luncher.launcher.pictures

import android.graphics.Color
import com.luncher.domain.pictures.PictureId
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OptimizedWallpaperImagesTest {
    @Test fun `report reads real cache dimensions and clearing preserves the original`() {
        val context = RuntimeEnvironment.getApplication()
        val id = PictureId("report-test")
        val original = File(File(context.filesDir, "pictures").apply { mkdirs() }, id.value)
        val bytes = TestPictureFiles.png(TestPictureFiles.halves(400, 200, Color.RED, Color.BLUE))
        original.writeBytes(bytes)
        val images = OptimizedWallpaperImages(context)
        assertNull(images.copyInfo(id, 100, 50))
        assertTrue(images.prepare(id, 100, 50) { false })
        val report = requireNotNull(images.copyInfo(id, 100, 50))
        assertEquals(100, report.width)
        assertEquals(50, report.height)
        assertTrue(report.bytes > 0)
        assertNull(images.copyInfo(id, 50, 25))
        images.clearCopies(id)
        assertNull(images.copyInfo(id, 100, 50))
        assertArrayEquals(bytes, original.readBytes())
    }
}
