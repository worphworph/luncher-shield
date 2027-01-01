package com.luncher.launcher.apps

import android.content.Context
import android.content.SharedPreferences
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.TileBackdrop
import com.luncher.domain.apps.TileFocusShape
import com.luncher.domain.apps.TileImage
import com.luncher.domain.apps.TileLighting
import com.luncher.domain.apps.TileLook
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.pictures.Fit
import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PicturePosition
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesAppCustomizationsTest {

    private val context = RuntimeEnvironment.getApplication()

    // The file the adapter keeps what the user set in, named here as the stored format below is.
    private val preferences: SharedPreferences = context.getSharedPreferences("app_customizations", Context.MODE_PRIVATE)

    private val movies = LaunchableApp("com.example.movies", "com.example.movies.MainActivity")
    private val news = LaunchableApp("com.example.news", ".NewsActivity")
    private val music = LaunchableApp("com.example.music", ".Music")

    private val beach = TileImage(PictureId("3f9a"), Framing(Fit.FILL, PicturePosition.LEFT), TileLook(TileBackdrop.FROSTED, TileFocusShape.SHAPE))

    // The stored format, written out: once released, a TV keeps it across updates, so a change of
    // it has to read this one too. The other tests save and read back, which a change of both
    // sides would pass. (Not released yet: until then it may change without a migration.)
    private val stored = mapOf(
        "com.example.movies/com.example.movies.MainActivity" to """{"name":"Cinema"}""",
        "com.example.news/.NewsActivity" to """{"name":"Täglich \/ News\nΝέα ☀"}""",
        "com.example.music/.Music" to """{"name":"Songs","image":{"picture":"3f9a","fit":"FILL","position":"LEFT","backdrop":"FROSTED","focus":"SHAPE"}}""",
        "com.example.movies/.Trailers" to """{"image":{"picture":"77c0","fit":"STRETCH","position":"CENTER","backdrop":"LIGHT_GLASS","focus":"TILE"}}""",
    )

    /** What [stored] holds. */
    private val customizations = mapOf(
        movies to AppCustomization(name = "Cinema"),
        news to AppCustomization(name = "Täglich / News\nΝέα ☀"),
        music to AppCustomization(name = "Songs", image = beach),
        LaunchableApp("com.example.movies", ".Trailers") to AppCustomization(image = TileImage(PictureId("77c0"), Framing(Fit.STRETCH))),
    )

    @Test
    fun `all static lighting parameters survive restart for plain banners pictures and icons`() {
        val light = TileLighting(true, 140, 70, 40, 22, 95)
        val changed = mapOf(
            movies to AppCustomization(image = TileImage(null, lighting = light)),
            music to AppCustomization(image = beach.copy(lighting = light.copy(direction = 190, enabled = false))),
            news to AppCustomization(image = TileImage(null, useAppIcon = true, lighting = light.copy(highlight = 90))),
        )
        PreferencesAppCustomizations(context).save(changed)
        assertEquals(changed, PreferencesAppCustomizations(context).read())
        preferences.edit().clear().putString("com.example.news/.NewsActivity", """{"image":{"appIcon":false,"lighting":{"enabled":true,"direction":-10,"highlight":200,"shadow":-1,"softness":120,"depth":16}}}""").commit()
        assertEquals(TileLighting(true, 0, 100, 0, 100, 16), PreferencesAppCustomizations(context).read().getValue(news).image!!.lighting)
    }

    @Test
    fun `independent banner and focus wallpaper dim survive restart including native icon`() {
        val changed = mapOf(
            movies to AppCustomization(image = TileImage(null, useAppIcon = true, dim = 35), focusWallpaper = PictureId("wall"), focusWallpaperDim = 72),
            music to AppCustomization(image = beach.copy(dim = 17)),
            news to AppCustomization(image = TileImage(null, dim = 85)),
        )
        PreferencesAppCustomizations(context).save(changed)
        assertEquals(changed, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `pack selection and optional icon background survive restart`() {
        val changed = mapOf(movies to AppCustomization(image = TileImage(null, useAppIcon = true,
            iconPackage = "example.icons", iconDrawable = "cinema_blue", iconBackgroundColor = 0xff123456.toInt())))
        PreferencesAppCustomizations(context).save(changed)
        assertEquals(changed, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `keeps custom row and group through a new preferences reader`() {
        val changed = mapOf(movies to AppCustomization(name = "Cinema", image = beach,
            groupMembers = listOf(news, music), placement = TilePlacement(2, 240, 120, 150, rowAppName = com.luncher.domain.appearance.AppName.ALWAYS, centerSection = true, sectionAlignment = com.luncher.domain.appearance.VerticalAlignment.TOP)))
        PreferencesAppCustomizations(context).save(changed)
        assertEquals(changed, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `malformed placement leaves the original app customization available`() {
        preferences.edit().putString("com.example.movies/com.example.movies.MainActivity",
            """{"name":"Cinema","placement":{"row":-1,"width":240,"height":120,"rowHeight":150}}""").commit()
        assertEquals(AppCustomization(name = "Cinema"), PreferencesAppCustomizations(context).read()[movies])
    }

    @Test
    fun `reads the stored format`() {
        preferences.edit().apply { stored.forEach { (key, value) -> putString(key, value) } }.commit()

        assertEquals(customizations, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `saves in the stored format`() {
        PreferencesAppCustomizations(context).save(customizations)

        assertEquals(stored, preferences.all)
    }

    @Test
    fun `stores every backdrop and focus by its name`() {
        val keys = mapOf(
            TileBackdrop.NONE to "NONE",
            TileBackdrop.LIGHT_GLASS to "LIGHT_GLASS",
            TileBackdrop.DARK_GLASS to "DARK_GLASS",
            TileBackdrop.FROSTED to "FROSTED",
        )
        for ((backdrop, key) in keys) {
            for ((focus, focusKey) in mapOf(TileFocusShape.TILE to "TILE", TileFocusShape.SHAPE to "SHAPE")) {
                val customizations = mapOf(movies to AppCustomization(image = TileImage(PictureId("3f9a"), look = TileLook(backdrop, focus))))
                PreferencesAppCustomizations(context).save(customizations)

                assertEquals(
                    """{"image":{"picture":"3f9a","fit":"FILL","position":"CENTER","backdrop":"$key","focus":"$focusKey"}}""",
                    preferences.getString("com.example.movies/com.example.movies.MainActivity", null),
                )
                assertEquals(customizations, PreferencesAppCustomizations(context).read())
            }
        }
    }

    @Test
    fun `an image stored without a look, as before the look was stored, has the default look`() {
        preferences.edit()
            .putString("com.example.music/.Music", """{"name":"Songs","image":{"picture":"3f9a","fit":"FILL","position":"LEFT"}}""")
            .commit()

        assertEquals(
            mapOf(music to AppCustomization(name = "Songs", image = TileImage(PictureId("3f9a"), Framing(Fit.FILL, PicturePosition.LEFT), TileLook()))),
            PreferencesAppCustomizations(context).read(),
        )
    }

    @Test
    fun `has nothing before something is saved`() {
        assertEquals(emptyMap<LaunchableApp, AppCustomization>(), PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `reads back what was saved after the process restarts, any character in a name`() {
        val customizations = mapOf(
            movies to AppCustomization(name = "Line\nbreak, slash / and \"quotes\" \\ {}"),
            news to AppCustomization(name = "أخبار ⁦News⁩ 📺"),
        )

        PreferencesAppCustomizations(context).save(customizations)

        assertEquals(customizations, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `a save replaces everything stored before`() {
        val customizations = PreferencesAppCustomizations(context)
        customizations.save(mapOf(movies to AppCustomization(name = "Cinema"), news to AppCustomization(name = "Headlines")))

        customizations.save(mapOf(news to AppCustomization(name = "Daily")))

        assertEquals(mapOf(news to AppCustomization(name = "Daily")), customizations.read())
        assertEquals(mapOf(news to AppCustomization(name = "Daily")), PreferencesAppCustomizations(context).read())
        assertEquals(setOf("com.example.news/.NewsActivity"), preferences.all.keys)
    }

    @Test
    fun `keeps nothing for an app with nothing set`() {
        PreferencesAppCustomizations(context).save(mapOf(movies to AppCustomization.NONE, news to AppCustomization(name = "Daily")))

        assertEquals(setOf("com.example.news/.NewsActivity"), preferences.all.keys)
    }

    @Test
    fun `skips what it can't read, and a value it doesn't know`() {
        preferences.edit()
            .putString("com.example.movies/com.example.movies.MainActivity", """{"name":"Cinema"}""")
            .putString("not an app", """{"name":"Nobody"}""")
            .putString("com.example.broken/.Main", "{not json")
            .putString("com.example.number/.Main", """{"name":42}""")
            .putString("com.example.newer/.Main", """{"picture":"abc"}""")
            .putInt("com.example.int/.Main", 3)
            .commit()

        assertEquals(mapOf(movies to AppCustomization(name = "Cinema")), PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `an image without a picture it can read is none, and a value it doesn't know the default`() {
        preferences.edit()
            .putString("com.example.movies/com.example.movies.MainActivity", """{"name":"Cinema","image":{"fit":"FILL"}}""")
            .putString("com.example.news/.NewsActivity", """{"name":"Daily","image":"beach"}""")
            .putString("com.example.music/.Music", """{"image":{"picture":"3f9a","fit":"TILE","position":"MIDDLE","backdrop":"MIRROR","focus":3}}""")
            .commit()

        assertEquals(
            mapOf(
                movies to AppCustomization(name = "Cinema"),
                news to AppCustomization(name = "Daily"),
                music to AppCustomization(image = TileImage(PictureId("3f9a"))),
            ),
            PreferencesAppCustomizations(context).read(),
        )
    }

    @Test
    fun `an image without a picture isn't stored`() {
        PreferencesAppCustomizations(context).save(mapOf(movies to AppCustomization(name = "Cinema", image = TileImage(null))))

        assertEquals(mapOf("com.example.movies/com.example.movies.MainActivity" to """{"name":"Cinema"}"""), preferences.all)
    }

    @Test
    fun `explicit app icon survives storage without a picture`() {
        val value = mapOf(movies to AppCustomization(image = TileImage(null, useAppIcon = true)))
        PreferencesAppCustomizations(context).save(value)
        assertEquals(value, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `icon background color and scale survive storage`() {
        val value = mapOf(movies to AppCustomization(image = TileImage(null, useAppIcon = true,
            iconCorner = 30, iconBackgroundColor = 0x80336699.toInt(), iconScale = 145, iconBackgroundCorner = 40, bareIconScale = 145)))
        PreferencesAppCustomizations(context).save(value)
        assertEquals(value, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `an empty standalone folder survives a restart`() {
        val folder = LaunchableApp.folder("example")
        val value = mapOf(folder to AppCustomization.NONE)
        PreferencesAppCustomizations(context).save(value)
        assertEquals(value, PreferencesAppCustomizations(context).read())
    }

    @Test
    fun `reads the storage once`() {
        val customizations = PreferencesAppCustomizations(context)
        customizations.read()
        preferences.edit().putString("com.example.movies/com.example.movies.MainActivity", """{"name":"Cinema"}""").commit()

        assertEquals(emptyMap<LaunchableApp, AppCustomization>(), customizations.read())
    }

    @Test
    fun `tells its listeners after each save, and no longer once removed`() {
        val customizations = PreferencesAppCustomizations(context)
        var told = 0
        val listener: () -> Unit = { told++ }
        customizations.addListener(listener)

        customizations.save(mapOf(movies to AppCustomization(name = "Cinema")))
        customizations.removeListener(listener)
        customizations.save(emptyMap())

        assertEquals(1, told)
    }
    @Test
    fun `independent image quality survives restart and defaults are backward compatible`() {
        val banner = com.luncher.domain.appearance.BannerQuality.ECONOMY
        val wallpaper = com.luncher.domain.appearance.WallpaperQuality.SD
        val changed = mapOf(movies to AppCustomization(image = beach.copy(qualityOverride = banner),
            focusWallpaper = PictureId("wall"), focusWallpaperDim = 72, focusWallpaperQuality = wallpaper),
            music to AppCustomization(image = beach))
        PreferencesAppCustomizations(context).save(changed)
        assertEquals(changed, PreferencesAppCustomizations(context).read())
        preferences.edit().putString("com.example.music/.Music", """{"image":{"picture":"3f9a","quality":"UNKNOWN"}}""").commit()
        assertEquals(null, PreferencesAppCustomizations(context).read()[music]?.image?.qualityOverride)
    }

}
