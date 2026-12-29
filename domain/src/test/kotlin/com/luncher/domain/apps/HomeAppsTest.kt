package com.luncher.domain.apps

import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeAppsTest {

    private val launcher = "com.luncher.launcher"

    private fun labels(apps: List<HomeApp>) = apps.map { it.name }

    private fun shown(
        installed: List<InstalledApp>,
        arrangement: AppArrangement = AppArrangement.NONE,
        locale: Locale = Locale.ENGLISH,
    ) = labels(homeApps(installed, launcher, arrangement, emptyMap(), locale).shown)

    /** An app for each of [labels], in that order. */
    private fun labeled(vararg labels: String) = labels.mapIndexed { i, label -> app("app$i").copy(label = label) }

    private fun hidden(installed: List<InstalledApp>, arrangement: AppArrangement) =
        labels(homeApps(installed, launcher, arrangement, emptyMap(), Locale.ENGLISH).hidden)

    private fun id(name: String) = app(name).launchable

    /** [name]'s app, as an update that renamed its launcher activity installs it. */
    private fun renamed(name: String) =
        app(name).copy(launchable = LaunchableApp("com.example.$name", "com.example.$name.ui.TvActivity"))

    @Test
    fun `static light is copied to a mixed row and on cross-row move without changing artwork`() {
        val light = TileLighting(true, 45, 32, 56, 75, 20)
        val source = AppCustomization(image = TileImage(null, lighting = light), placement = TilePlacement(1, 120, 60))
        val icon = TileImage(null, useAppIcon = true, iconPackage = "pack.example", iconDrawable = "music")
        val picture = TileImage(com.luncher.domain.pictures.PictureId("other"))
        val info = mapOf(id("news") to source, id("music") to AppCustomization(image = icon, placement = TilePlacement(1, 80, 80)),
            id("movies") to AppCustomization(image = picture, placement = TilePlacement(2, 200, 100)))
        val original = homeApps(listOf(app("news"), app("music"), app("movies")), launcher, AppArrangement.NONE, info, Locale.ENGLISH)
        val updated = original.withUniformRowStyle(original.shown.first { it.launchable == id("news") })
        assertEquals(icon.copy(lighting = light), updated.getValue(id("music")).image)
        assertEquals(info.getValue(id("movies")), updated.getValue(id("movies")))
        val moved = original.withMovedTiles(original.shown, mapOf(id("movies") to TilePlacement(1, 200, 100)),
            mapOf(id("movies") to source)).moveCustomizations()
        assertEquals(picture.copy(lighting = light), moved.getValue(id("movies")).image)
        val off = light.copy(enabled = false)
        val withOff = source.copy(image = source.image!!.copy(lighting = off))
        assertEquals(off, AppCustomization.NONE.withVisualStyleFrom(withOff).image!!.lighting)
    }

    @Test
    fun `lighting survives original banners picture changes and deleting chosen artwork`() {
        val light = TileLighting(true, 270, 50, 80, 25, 75)
        val idPicture = com.luncher.domain.pictures.PictureId("selected")
        val lit = TileImage(null, lighting = light)
        val apps = homeApps(listOf(app("news")), launcher, AppArrangement.NONE, emptyMap(), Locale.ENGLISH)
        assertEquals(lit, apps.withImage(apps.shown.single(), lit).getValue(id("news")).image)
        val selected = lit.starting(idPicture, lit.framing)
        assertEquals(light, selected.lighting)
        assertEquals(light, selected.restoring(TileImage(idPicture)).lighting)
        val withPicture = homeApps(listOf(app("news")), launcher, AppArrangement.NONE,
            mapOf(id("news") to AppCustomization(image = selected)), Locale.ENGLISH)
        assertEquals(lit, withPicture.withoutPictures(setOf(idPicture))!!.getValue(id("news")).image)
        assertEquals(false, light.toggled(icon = false).enabled)
        assertEquals(light, light.toggled(icon = false).toggled(icon = false))
        org.junit.Assert.assertTrue(TileLighting().toggled(icon = true).highlight < TileLighting().toggled(icon = false).highlight)
    }

    @Test
    fun `moving a row swaps every tile with the neighboring row without changing sizes`() {
        val installed = listOf(app("news"), app("movies"), app("music"))
        val info = mapOf(id("news") to AppCustomization(placement = TilePlacement(1, 120, 60)),
            id("music") to AppCustomization(placement = TilePlacement(1, 80, 80)),
            id("movies") to AppCustomization(placement = TilePlacement(5, 200, 100)))
        val original = homeApps(installed, launcher, AppArrangement.NONE, info, Locale.ENGLISH)
        val updated = original.moveRow(5, towardTop = true)!!
        assertEquals(TilePlacement(1, 200, 100), updated.getValue(id("movies")).placement)
        assertEquals(TilePlacement(5, 120, 60), updated.getValue(id("news")).placement)
        assertEquals(TilePlacement(5, 80, 80), updated.getValue(id("music")).placement)
        assertEquals(null, original.moveRow(1, towardTop = true))
    }

    @Test
    fun `groups contain selected installed apps including hidden members without changing their visibility`() {
        val installed = listOf(app("news"), app("movies"), app("music"))
        val group = AppCustomization(groupMembers = listOf(id("music"), id("missing"), id("news"), id("music")))
        val arranged = homeApps(installed, launcher, AppArrangement(null, listOf(id("music"))), mapOf(id("news") to group), Locale.ENGLISH)
        val tile = arranged.shown.first { it.launchable == id("news") }
        assertEquals(listOf(id("news"), id("music")), arranged.groupApps(tile).map { it.launchable })
        assertEquals(listOf(id("music")), arranged.withGroup(tile, listOf(id("music"), id("music"), id("news"))).getValue(id("news")).groupMembers)
        assertEquals(listOf(id("music")), arranged.hidden.map { it.launchable })
    }

    @Test
    fun `a standalone folder has no launchable app and can be empty`() {
        val folder = LaunchableApp.folder("test")
        val installed = listOf(app("news"), app("movies"))
        val arranged = homeApps(installed, launcher, AppArrangement.NONE, mapOf(folder to AppCustomization.NONE), Locale.ENGLISH)
        val tile = arranged.shown.single { it.launchable == folder }
        assertEquals(emptyList<HomeApp>(), arranged.groupApps(tile))
        val updated = arranged.withGroup(tile, listOf(id("movies"), folder))
        val next = homeApps(installed, launcher, AppArrangement.NONE, updated, Locale.ENGLISH)
        assertEquals(listOf(id("movies")), next.groupApps(next.shown.single { it.launchable == folder }).map { it.launchable })
        assertEquals(listOf(id("movies"), id("news")).toSet(), next.shown.filterNot { it.launchable.isFolder }.map { it.launchable }.toSet())
        assertEquals(AppCustomization.NONE, arranged.withGroup(tile, emptyList()).getValue(folder))
    }

    @Test
    fun `explicit rows are first and changing their height preserves other settings`() {
        val installed = listOf(app("news"), app("movies"), app("music"))
        val first = AppCustomization(name = "Cinema", placement = TilePlacement(1, 120, 60))
        val second = AppCustomization(placement = TilePlacement(1, 160, 80))
        val arranged = homeApps(installed, launcher, AppArrangement.NONE, mapOf(id("news") to first, id("music") to second), Locale.ENGLISH)
        assertEquals(listOf(id("news"), id("music"), id("movies")), arranged.shown.map { it.launchable })
        val tile = arranged.shown.first()
        val updated = arranged.withRowHeight(tile, first.placement!!.copy(rowHeightDp = 100))
        assertEquals("Cinema", updated.getValue(id("news")).name)
        assertEquals(100, updated.getValue(id("music")).placement!!.rowHeightDp)
        val names = arranged.withRowHeight(tile, first.placement.copy(rowAppName = com.luncher.domain.appearance.AppName.ALWAYS))
        assertEquals(com.luncher.domain.appearance.AppName.ALWAYS, names.getValue(id("music")).placement!!.rowAppName)
        assertEquals(com.luncher.domain.appearance.AppName.ALWAYS, names.getValue(id("news")).placement!!.rowAppName)
    }

    @Test
    fun `uniform row tile size and side gaps preserves groups row settings and other rows`() {
        val installed = listOf(app("news"), app("movies"), app("music"))
        val first = AppCustomization(placement = TilePlacement(1, 320, 192, beforeDp = 12, afterDp = 16))
        val second = AppCustomization(name = "Music", placement = TilePlacement(1, 80, 80, rowTopDp = 48, rowBottomDp = 24, rowLeftDp = 12, beforeDp = 36, afterDp = 44),
            groupMembers = listOf(id("movies")))
        val third = AppCustomization(placement = TilePlacement(2, 160, 90))
        val arranged = homeApps(installed, launcher, AppArrangement.NONE,
            mapOf(id("news") to first, id("music") to second, id("movies") to third), Locale.ENGLISH)
        val updated = arranged.withUniformRowTileSize(arranged.shown.first { it.launchable == id("news") })
        assertEquals(second.copy(placement = second.placement!!.copy(widthDp = 320, heightDp = 192, beforeDp = 12, afterDp = 16)), updated.getValue(id("music")))
        assertEquals(third, updated.getValue(id("movies")))
        assertEquals(first, updated.getValue(id("news")))
    }

    @Test
    fun `sorts apps by label`() {
        assertEquals(listOf("Games", "Movies", "News"), shown(listOf(app("news"), app("movies"), app("games"))))
    }

    @Test
    fun `sorts regardless of upper and lower case`() {
        val installed = listOf(app("b").copy(label = "b"), app("a").copy(label = "A"), app("c").copy(label = "C"))

        assertEquals(listOf("A", "b", "C"), shown(installed))
    }

    @Test
    fun `sorts by what the label shows, skipping invisible formatting characters`() {
        // As Google TV's Settings app reports its label: wrapped in text direction marks. And in
        // isolates, which the JDK's collation, unlike Android's, would sort after every letter.
        val settings = app("settings").copy(label = "\u200e\u200f\u200e\u200eSettings\u200e\u200f")
        val news = app("news").copy(label = "\u2068News\u2069")
        val installed = listOf(app("youtube").copy(label = "YouTube"), settings, news, app("play").copy(label = "Play Store"))

        assertEquals(listOf(news.label, "Play Store", settings.label, "YouTube"), shown(installed))
    }

    @Test
    fun `sorts an accented letter with its letter`() {
        assertEquals(listOf("Eagle", "Éclair", "Zoom"), shown(labeled("Zoom", "Éclair", "Eagle")))
    }

    // By character code, Greek's accented vowels come before or after every letter.
    @Test
    fun `sorts as the language sorts words`() {
        val greek = Locale.forLanguageTag("el")

        assertEquals(
            listOf("Αθήνα", "Άρης", "Βήτα", "Ήλιος", "Ωμέγα", "Ώρα"),
            shown(labeled("Ώρα", "Ωμέγα", "Ήλιος", "Βήτα", "Άρης", "Αθήνα"), locale = greek),
        )
    }

    @Test
    fun `a label that's a prefix of another sorts first`() {
        val installed = listOf(app("b").copy(label = "YouTube Music"), app("a").copy(label = "YouTube"))

        assertEquals(listOf("YouTube", "YouTube Music"), shown(installed))
    }

    @Test
    fun `leaves out the launcher itself`() {
        val self = InstalledApp(LaunchableApp(launcher, "$launcher.home.HomeActivity"), "Luncher", hasBanner = true, updated = 0)

        assertEquals(listOf("Movies"), shown(listOf(self, app("movies"))))
    }

    @Test
    fun `keeps a fixed order for apps with the same label`() {
        val first = app("a").copy(label = "Same")
        val second = app("b").copy(label = "Same")

        assertEquals(
            homeApps(listOf(first, second), launcher, AppArrangement.NONE, emptyMap(), Locale.ENGLISH).shown,
            homeApps(listOf(second, first), launcher, AppArrangement.NONE, emptyMap(), Locale.ENGLISH).shown,
        )
    }

    @Test
    fun `shows nothing when nothing is installed`() {
        assertEquals(emptyList<String>(), shown(emptyList()))
    }

    @Test
    fun `leaves out hidden apps, and lists them in their stored order`() {
        val installed = listOf(app("games"), app("movies"), app("music"), app("news"))
        val arrangement = AppArrangement(order = null, hidden = listOf(id("news"), id("games")))

        assertEquals(listOf("Movies", "Music"), shown(installed, arrangement))
        assertEquals(listOf("News", "Games"), hidden(installed, arrangement))
    }

    @Test
    fun `shows apps in the stored order`() {
        val installed = listOf(app("games"), app("movies"), app("news"))
        val arrangement = AppArrangement(order = listOf(id("news"), id("games"), id("movies")), hidden = emptyList())

        assertEquals(listOf("News", "Games", "Movies"), shown(installed, arrangement))
    }

    @Test
    fun `shows apps the stored order doesn't name after it, by label`() {
        val installed = listOf(app("zoo"), app("music"), app("news"), app("art"))
        val arrangement = AppArrangement(order = listOf(id("news"), id("music")), hidden = emptyList())

        assertEquals(listOf("News", "Music", "Art", "Zoo"), shown(installed, arrangement))
    }

    @Test
    fun `an app both hidden and in the order is hidden`() {
        val installed = listOf(app("movies"), app("news"))
        val arrangement = AppArrangement(order = listOf(id("news"), id("movies")), hidden = listOf(id("news")))

        assertEquals(listOf("Movies"), shown(installed, arrangement))
        assertEquals(listOf("News"), hidden(installed, arrangement))
    }

    @Test
    fun `recognizes an app whose update renamed its activity`() {
        val installed = listOf(app("movies"), renamed("news"))
        val arrangement = AppArrangement(order = null, hidden = listOf(id("news")))

        val arranged = homeApps(installed, launcher, arrangement, emptyMap(), Locale.ENGLISH)

        assertEquals(listOf("News"), labels(arranged.hidden))
        assertEquals(listOf(renamed("news").launchable), arranged.arrangement.hidden)
    }

    @Test
    fun `recognizes a renamed activity in the order too`() {
        val installed = listOf(app("movies"), renamed("news"))
        val arrangement = AppArrangement(order = listOf(id("news"), id("movies")), hidden = emptyList())

        assertEquals(listOf("News", "Movies"), shown(installed, arrangement))
    }

    @Test
    fun `doesn't guess when the package has several apps the arrangement doesn't name`() {
        val second = app("news").copy(launchable = LaunchableApp("com.example.news", "com.example.news.Kids"))
        val installed = listOf(renamed("news"), second)
        val arrangement = AppArrangement(order = null, hidden = listOf(id("news")))

        val arranged = homeApps(installed, launcher, arrangement, emptyMap(), Locale.ENGLISH)

        assertEquals(emptyList<HomeApp>(), arranged.hidden)
        assertEquals(emptyList<LaunchableApp>(), arranged.arrangement.hidden)
    }

    @Test
    fun `drops an entry whose package is installed but has no such app any more`() {
        // The package's one TV app is named in the arrangement already, so it isn't a rename.
        val installed = listOf(app("news"))
        val gone = LaunchableApp("com.example.news", "com.example.news.OldActivity")
        val arrangement = AppArrangement(order = listOf(gone, id("news")), hidden = emptyList())

        assertEquals(listOf(id("news")), homeApps(installed, launcher, arrangement, emptyMap(), Locale.ENGLISH).arrangement.order)
    }

    @Test
    fun `keeps the entries of apps that aren't installed`() {
        val arrangement = AppArrangement(order = listOf(id("games"), id("news")), hidden = listOf(id("music")))

        val arranged = homeApps(listOf(app("news")), launcher, arrangement, emptyMap(), Locale.ENGLISH)

        assertEquals(listOf("News"), labels(arranged.shown))
        assertEquals(emptyList<HomeApp>(), arranged.hidden)
        assertEquals(arrangement, arranged.arrangement)
    }

    @Test
    fun `an app that comes back gets its place back`() {
        val arrangement = AppArrangement(order = listOf(id("news"), id("games"), id("movies")), hidden = emptyList())
        val withoutGames = homeApps(listOf(app("movies"), app("news")), launcher, arrangement, emptyMap(), Locale.ENGLISH).arrangement

        assertEquals(listOf("News", "Games", "Movies"), shown(listOf(app("games"), app("movies"), app("news")), withoutGames))
    }

    @Test
    fun `a hidden app that comes back is still hidden`() {
        val arrangement = AppArrangement(order = null, hidden = listOf(id("games")))
        val withoutGames = homeApps(listOf(app("movies")), launcher, arrangement, emptyMap(), Locale.ENGLISH).arrangement

        assertEquals(listOf("Games"), hidden(listOf(app("games"), app("movies")), withoutGames))
    }

    // What the user set for each app: today its name.

    private fun named(vararg names: Pair<String, String>) =
        names.associate { (app, name) -> id(app) to AppCustomization(name = name) }

    private fun arranged(
        installed: List<InstalledApp>,
        customizations: Map<LaunchableApp, AppCustomization>,
        arrangement: AppArrangement = AppArrangement.NONE,
    ) = homeApps(installed, launcher, arrangement, customizations, Locale.ENGLISH)

    @Test
    fun `an app the user named has that name, and keeps the device's label`() {
        val arranged = arranged(listOf(app("movies"), app("news")), named("news" to "Headlines"))

        val news = arranged.shown.single { it.launchable == id("news") }
        assertEquals("Headlines", news.name)
        assertEquals("News", news.installed.label)
        assertEquals(AppCustomization(name = "Headlines"), news.customization)
    }

    @Test
    fun `an app the user didn't name has its label`() {
        val movies = arranged(listOf(app("movies"), app("news")), named("news" to "Headlines")).shown.single { it.launchable == id("movies") }

        assertEquals("Movies", movies.name)
        assertEquals(AppCustomization.NONE, movies.customization)
    }

    @Test
    fun `a name is the app's whether it's shown or hidden`() {
        val arrangement = AppArrangement(order = null, hidden = listOf(id("news")))

        val arranged = arranged(listOf(app("movies"), app("news")), named("news" to "Headlines"), arrangement)

        assertEquals(listOf("Headlines"), labels(arranged.hidden))
    }

    @Test
    fun `a name belongs to its activity, not to the other TV apps of its package`() {
        val kids = app("news").copy(launchable = LaunchableApp("com.example.news", "com.example.news.Kids"), label = "News Kids")

        val arranged = arranged(listOf(app("news"), kids), named("news" to "Headlines"))

        assertEquals(listOf("Headlines", "News Kids"), labels(arranged.shown))
    }

    @Test
    fun `an app whose update renamed its activity keeps its name`() {
        val arranged = arranged(listOf(app("movies"), renamed("news")), named("news" to "Headlines"))

        assertEquals(listOf("Headlines", "Movies"), labels(arranged.shown))
    }

    @Test
    fun `a renamed activity keeps its name and its place, matched apart`() {
        // The arrangement names the activity as it's now, the name the one before: each store is
        // matched on its own, so what one names doesn't keep the other from recognizing the app.
        val arrangement = AppArrangement(order = listOf(renamed("news").launchable, id("movies")), hidden = emptyList())

        val arranged = arranged(listOf(app("movies"), renamed("news")), named("news" to "Headlines"), arrangement)

        assertEquals(listOf("Headlines", "Movies"), labels(arranged.shown))
    }

    @Test
    fun `doesn't guess whose name it is when the package has several apps it doesn't name`() {
        val second = app("news").copy(launchable = LaunchableApp("com.example.news", "com.example.news.Kids"))

        val arranged = arranged(listOf(renamed("news"), second), named("news" to "Headlines"))

        assertEquals(listOf("News", "News"), labels(arranged.shown))
    }

    @Test
    fun `an app that comes back has its name back`() {
        val customizations = named("games" to "Play")
        assertEquals(listOf("Movies"), labels(arranged(listOf(app("movies")), customizations).shown))

        assertEquals(listOf("Movies", "Play"), labels(arranged(listOf(app("games"), app("movies")), customizations).shown))
    }

    @Test
    fun `sorts by the name the user gave`() {
        val installed = listOf(app("games"), app("movies"), app("news"))

        assertEquals(listOf("Games", "Headlines", "Movies"), labels(arranged(installed, named("news" to "Headlines")).shown))
    }

    @Test
    fun `sorts what the order doesn't name by the name the user gave`() {
        val installed = listOf(app("games"), app("movies"), app("news"), app("zoo"))
        val arrangement = AppArrangement(order = listOf(id("zoo")), hidden = emptyList())

        val arranged = arranged(installed, named("news" to "Arts"), arrangement)

        assertEquals(listOf("Zoo", "Arts", "Games", "Movies"), labels(arranged.shown))
    }
}
