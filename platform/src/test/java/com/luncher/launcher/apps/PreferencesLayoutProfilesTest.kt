package com.luncher.launcher.apps

import android.database.sqlite.SQLiteDatabase
import com.luncher.domain.appearance.AppName
import com.luncher.domain.appearance.HorizontalAlignment
import com.luncher.domain.apps.AppArrangement
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.InstalledApp
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.LayoutProfile
import com.luncher.domain.apps.LayoutTile
import com.luncher.domain.apps.TilePlacement
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesLayoutProfilesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val a = LaunchableApp("example.a", ".A")
    private val b = LaunchableApp("example.b", ".B")
    private val c = LaunchableApp("example.c", ".C")

    @Test fun `profile survives reopening and portable encoding`() {
        val profiles = PreferencesLayoutProfiles(context)
        val profile = LayoutProfile(AppArrangement(listOf(a), listOf(b)), mapOf(a to LayoutTile("Films", TilePlacement(3,240,120,140,6,9,25,2,rowAppName = AppName.WHEN_FOCUSED, centerSection = true, sectionAlignment = com.luncher.domain.appearance.VerticalAlignment.BOTTOM),listOf(b))), 8, HorizontalAlignment.LEFT, AppName.OFF)
        profiles.save("Movies", profile)
        assertEquals(profile, PreferencesLayoutProfiles(context).read("Movies"))
        assertEquals(profile, profiles.decode(profiles.encode(profile)))
        assertEquals(AppCustomization(name = "Films", placement = TilePlacement(3,240,120,140,6,9,25,2,rowAppName = AppName.WHEN_FOCUSED, centerSection = true, sectionAlignment = com.luncher.domain.appearance.VerticalAlignment.BOTTOM), groupMembers = listOf(b)), profile.applyTo(emptyMap())[a])
    }

    @Test fun `reads only imported rows and installed app bindings from a database`() {
        val file = File.createTempFile("layout-test-", ".sqlite", context.cacheDir)
        try {
            SQLiteDatabase.openOrCreateDatabase(file,null).use { db ->
                db.execSQL("CREATE TABLE tblrow(_id INTEGER, RowOrder INTEGER, RowHeight INTEGER, PaddingTopBottom TEXT)")
                db.execSQL("CREATE TABLE tbltile(_id INTEGER, tblrow INTEGER, TileOrder INTEGER, Name TEXT, dimensions TEXT, PaddingLeftRight TEXT)")
                db.execSQL("CREATE TABLE tbltile_item(_id INTEGER,tbltile INTEGER,param TEXT,value TEXT)")
                db.execSQL("INSERT INTO tblrow VALUES(1,10,400,'80,4')")
                db.execSQL("INSERT INTO tbltile VALUES(1,1,1,'Films','rectangle','12,4')")
                db.execSQL("INSERT INTO tbltile_item VALUES(1,1,'app','example.a'), (2,1,'app','example.b'), (3,1,'action','ignored')")
            }
            val installed = listOf(a,b,c).map { InstalledApp(it,it.packageName,true,0) }
            val profile = file.inputStream().use { PreferencesLayoutProfiles(context).importSideload(it,960,installed) }
            assertEquals(listOf(a),profile.arrangement.order)
            assertEquals(listOf(b,c),profile.arrangement.hidden)
            assertEquals(listOf(b),profile.tiles.getValue(a).groupMembers)
            assertEquals(TilePlacement(1,178,100,100,3,1,20,1),profile.tiles.getValue(a).placement)
        } finally { file.delete() }
    }
    @Test fun `portable profile keeps focus wallpaper quality and dim independent`() {
        val profiles = PreferencesLayoutProfiles(context)
        val quality = com.luncher.domain.appearance.WallpaperQuality.SD
        val id = com.luncher.domain.pictures.PictureId("wall")
        val profile = LayoutProfile(AppArrangement(listOf(a), listOf(b)), mapOf(a to LayoutTile("Films", null,
            emptyList(), id, 80, quality)), 8, HorizontalAlignment.LEFT, AppName.OFF)
        val decoded = profiles.decode(profiles.encode(profile))
        assertEquals(profile, decoded)
        assertEquals(quality, decoded.applyTo(emptyMap())[a]?.focusWallpaperQuality)
    }

}
