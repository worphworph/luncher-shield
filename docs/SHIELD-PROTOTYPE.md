# Shield prototype

This experimental branch adds custom home rows to Luncher while keeping the automatic grid for apps without an explicit placement.

## Controls

Long-press OK on a tile. **Row and size** assigns it to an existing numbered row or creates the next row, changes width, height and row height, and moves an entire row up/down. Automatic layout removes the explicit placement. Move still reorders tiles within their row; use Row and size to transfer a tile into another row.

**Apps in tile** selects other installed TV apps (including hidden apps) for that tile. Press OK to choose one of the apps; a tile without additional available members launches directly. Additional apps may independently remain visible on the home screen; Hide can remove their standalone tiles without removing them from a group.

Custom rows scroll horizontally independently, without wrapping at their ends. Existing tile pictures and names remain usable. Empty rows are not separately created in this prototype.

## Acceptance

- Build the debug APK and run domain and preferences tests. 419 JVM domain tests passed using the project's Kotlin compiler and JUnit; the Android build and UI have not been verified yet.
- Install the debug application alongside the original app; do not replace the active launcher while testing.
- Test edits, moving whole rows, wide and square tiles, horizontal scrolling past the visible screen and its endpoints, group selection and app launching with the D-pad, Back, persistence after restart, and memory in idle and active states.
- Keep the prototype branch separate from main until the device test passes.

## Second prototype: profiles and VPN

The Settings panel offers **VPN shortcut** and **Layouts**. Select a visible launchable application for the shield icon next to Settings. Its filled green state means Android reports an accessible VPN transport, not that a particular remote service has been verified. No network connection is initiated by Luncher itself; selecting the icon opens the chosen app.

Layouts can be saved under names on the device, restored, and exported/imported as JSON. The importer for Sideload Channel Launcher 3 reads the user-selected `.slc3` database and matches app packages to installed TV-capable apps. It takes row height, tile dimensions, order, spacing and app memberships from the export. The format is interpreted in a 3840-coordinate reference space and scaled to the current TV's available width. Unmatched, non-app and widget tiles cannot be recreated; Luncher's own clock and top controls remain. Imported graphics are deliberately not copied. Loading an alternate layout keeps existing picture assignments, automatically saves a previous layout before making changes, and hides other installed apps without uninstalling them.

The second prototype uses a distinct test package (`com.luncher.launcher.shield`) so it can be installed alongside the first test APK without a signing collision. Production signing and migration remain separate release concerns.

Long-press a tile and choose **Tile wallpaper** to assign an existing library picture; Default wallpaper removes its override. Changing focus uses a debounced background image request and a 1500 ms eased crossfade. Pictures are rendered at up to 1920×1080 as a bounded preview rather than keeping one full-screen bitmap per tile. Existing global wallpaper remains the fallback. The layout profile stores picture identifiers, not picture file contents.

## Third prototype: wallpaper picker and layout controls

Tile wallpaper opens a list of thumbnails from the app media folder and existing library. Choosing a file imports it automatically and assigns it, without changing the global wallpaper. Default wallpaper clears the override.

Row and size now controls tile left/right extra gaps and whole-row top/bottom extra gaps and left margin. Profiles persist these values; moving a tile to a different existing row adopts that row’s geometry. Appearance > Time and date separately scales time and date, centers the clock block, places the date above or below the time, and sizes both action icons together. No build has yet been tested on a Shield.

## Fourth prototype: memory, navigation and appearance

Optimize wallpapers prepares lossless display-sized copies of imported pictures, Full HD / HD / native screen resolution. Original pictures stay intact. The disk cache is capped; the home screen never keeps every wallpaper decoded. Large tile banners use the original at their actual tile size; resizing automatically prepares a new banner. Temporary decode buffers are released after large reads. Returning to a row now accounts for its top gap. The VPN icon is monochrome, and a tile's width and height can be copied across its row while preserving its other settings. Theme offers a custom HSV accent, with independent focus-frame opacity and optional fade.

Version 1.0.2 uses the same package ID. CI builds a debug APK for testing; delivery copies are signed off-runner with the user's stable private key. Never add signing keys or passwords to this repository.
