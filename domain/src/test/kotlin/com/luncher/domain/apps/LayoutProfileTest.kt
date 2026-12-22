package com.luncher.domain.apps

import com.luncher.domain.appearance.AppName
import com.luncher.domain.appearance.HorizontalAlignment
import com.luncher.domain.pictures.PictureId
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutProfileTest {
    @Test fun `applying a layout preserves current tile artwork without copying it`() {
        val a = LaunchableApp("example.a", ".A")
        val b = LaunchableApp("example.b", ".B")
        val image = TileImage(PictureId("existing"))
        val p = TilePlacement(3,200,100,110,10,20,30,40)
        val profile = LayoutProfile(AppArrangement(listOf(a),listOf(b)), mapOf(a to LayoutTile("Films",p,listOf(b))),8,HorizontalAlignment.LEFT,AppName.OFF)
        val applied = profile.applyTo(mapOf(a to AppCustomization(image=image), b to AppCustomization(name="old", image=image)))
        assertEquals(AppCustomization("Films",image,listOf(b),p),applied[a])
        assertEquals(AppCustomization(image=image),applied[b])
    }
}
