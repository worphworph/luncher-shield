package com.luncher.domain.appearance

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomAccentTest {
    @Test fun `custom color is exact on home and presets remain available`() {
        val color = 0xFF7C3E91.toInt()
        for (mode in ThemeMode.entries) {
            val theme = ThemeAppearance(mode = mode, customAccent = color)
            assertEquals(color, colorRoles(theme).homeAccent)
            val chosen = AppearanceOption.AccentColor.set(Appearance(theme = theme), AccentColor.BLUE)
            assertEquals(null, chosen.theme.customAccent)
            assertEquals(AccentColor.BLUE.vivid, colorRoles(chosen.theme).homeAccent)
        }
    }
}
