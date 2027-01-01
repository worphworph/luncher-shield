package com.luncher.launcher.apps

import android.content.Context
import android.graphics.Bitmap
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.PreparedTile
import com.luncher.domain.apps.PreparedTiles
import com.luncher.domain.apps.ShapeMasks
import com.luncher.domain.apps.TileDrawing
import com.luncher.domain.apps.TileMask
import com.luncher.domain.apps.TilePreparing
import com.luncher.domain.apps.TileRead
import com.luncher.domain.pictures.PreparingCause
import com.luncher.domain.layout.TileSize
import com.luncher.launcher.images.PixelFiles
import com.luncher.launcher.pictures.FilePictureImages
import com.luncher.launcher.pictures.PictureFiles
import com.luncher.launcher.pictures.WorkingCopies
import com.luncher.launcher.ui.ScreenSize
import com.luncher.launcher.ui.TileShapes
import com.luncher.launcher.ui.color
import com.luncher.launcher.ui.screenSize
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import com.luncher.launcher.ui.R as UiR

/**
 * [PreparedTiles] on files: each app's tile's picture of the library, drawn directly from the original at the prepared size, falling back to the library's working copy
 * only where the original is unavailable, and kept in [folder],
 * one file per app, so the home screen's main thread only reads it. A see-through picture is drawn
 * over nothing, its transparent parts kept, any other over the background, as before; where the
 * tile's drawing asks for its shape ([TileDrawing.withShape]), its band and shadow ([TileShapes])
 * are kept with it, at half its scale. In filesDir: Android never deletes it, as it may a cache, so
 * a start never finds a tile missing that was prepared, and never shows a window for it.
 *
 * The file format: [PixelFiles], its header what the tile was made for (the picture, its framing,
 * the tile's size, [FilePictureImages.DRAWING] and the copies' [WorkingCopies.FORMAT]), whether
 * it's see-through, and whether its shape is kept, with its masks' sizes and places; then the
 * image, and the masks. One kept for anything else isn't prepared for it: another size is another
 * screen, the rest outdated. A copy found damaged as a tile is drawn is deleted, to be made again.
 *
 * Safe in any job: it keeps nothing, but the buffers [read] reuses on the main thread.
 */
class FilePreparedTiles(
    context: Context,
    private val folder: File = File(context.filesDir, FOLDER),
    copies: File = File(context.filesDir, WorkingCopies.FOLDER),
    private val externalSources: com.luncher.launcher.pictures.ExternalOriginalSources? = null,
    private val screen: () -> ScreenSize = { context.applicationContext.screenSize() },
) : PreparedTiles<Bitmap> {

    private val workingCopies = WorkingCopies(copies, context.color(UiR.color.background), screen)
    private val shapes = TileShapes(context)
    private val originals = File(context.filesDir, "pictures")
    private val background = context.color(UiR.color.background)

    /** For the main thread's reads, whose buffers it reuses; the jobs' writes allocate their own. */
    private val pixelFiles = PixelFiles(MAGIC, FORMAT)

    /** Where a mask of a tile's file goes on the tile, and its size, at half the tile's scale. */
    private class Placed(val width: Int, val height: Int, val left: Int, val top: Int)

    /** What a file's tile was made for, as its header says. */
    private class Made(
        val picture: String,
        val fit: Int,
        val position: Int,
        val width: Int,
        val height: Int,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val drawing: Int,
        val copies: Int,
        val quality: Int,
        val seeThrough: Boolean,
        /** The band's and the shadow's places, if the picture's shape is kept. */
        val band: Placed?,
        val shadow: Placed?,
    )

    /** What [prepare] and [make] draw: a tile, or why there's none. */
    private sealed interface Drawn {
        class Tile(val tile: PreparedTile<Bitmap>) : Drawn

        data object CopyMissing : Drawn

        data object CopyDamaged : Drawn
    }

    override fun whyPrepare(app: LaunchableApp, drawing: TileDrawing): PreparingCause? =
        whyPrepare(pixelFiles.header(fileOf(app), ::readMade), drawing)

    override fun actualSize(app: LaunchableApp, drawing: TileDrawing): TileSize? =
        pixelFiles.header(fileOf(app), ::readMade)?.takeIf { whyPrepare(it, drawing) == null }
            ?.let { TileSize(it.pixelWidth, it.pixelHeight) }

    override fun prepare(app: LaunchableApp, drawing: TileDrawing): TilePreparing {
        val tile = when (val drawn = draw(drawing)) {
            is Drawn.Tile -> drawn.tile
            Drawn.CopyMissing -> legacyTile(app, drawing) ?: return TilePreparing.COPY_MISSING
            Drawn.CopyDamaged -> legacyTile(app, drawing) ?: return TilePreparing.COPY_DAMAGED
        }
        val shape = tile.shape
        val images = if (shape == null) listOf(tile.image) else listOf(tile.image, shape.band.image, shape.shadow.image)
        try {
            val written = PixelFiles(MAGIC, FORMAT).writeAll(fileOf(app), images) { output -> writeMade(output, drawing, tile) }
            return if (written) TilePreparing.DONE else TilePreparing.NOT_WRITTEN
        } finally {
            for (image in images) image.recycle()
        }
    }

    override fun make(drawing: TileDrawing, stopped: () -> Boolean): PreparedTile<Bitmap>? {
        if (stopped()) return null
        val tile = (draw(drawing, stopped) as? Drawn.Tile)?.tile ?: return null
        if (!stopped()) return tile
        tile.image.recycle()
        tile.shape?.let {
            it.band.image.recycle()
            it.shadow.image.recycle()
        }
        return null
    }

    override fun read(app: LaunchableApp, drawing: TileDrawing): TileRead<Bitmap> {
        var made: Made? = null
        val images = try { pixelFiles.readAll(fileOf(app)) { input ->
            val header = readMade(input)
            if (whyPrepare(header, drawing) != null) return@readAll null
            made = header
            listOfNotNull(PixelFiles.Shape(header.pixelWidth, header.pixelHeight), header.band?.let(::maskShape), header.shadow?.let(::maskShape))
        } } finally { pixelFiles.releaseReadBuffers(2 * 1024 * 1024) }
        val header = made ?: return TileRead.NotPrepared
        if (images == null) return TileRead.Damaged
        val band = header.band
        val shadow = header.shadow
        val shape = if (band != null && shadow != null) ShapeMasks(TileMask(images[1], band.left, band.top), TileMask(images[2], shadow.left, shadow.top)) else null
        return TileRead.Ready(PreparedTile(images[0], header.seeThrough, shape))
    }

    override fun delete(app: LaunchableApp) {
        val file = fileOf(app)
        file.delete()
        file.parentFile?.delete()   // only if it's empty now
    }

    override fun deleteAllBut(apps: Set<LaunchableApp>) {
        for (packageFolder in folder.listFiles().orEmpty()) {
            for (file in packageFolder.listFiles().orEmpty()) {
                // A write that didn't finish too: its name isn't an app's.
                if (LaunchableApp(packageFolder.name, file.name) !in apps) file.delete()
            }
            packageFolder.delete()   // only if it's empty now
        }
    }

    /**
     * [drawing]'s tile, from its picture's working copy: none where the copy isn't made for this
     * screen; one that doesn't decode is deleted, here, as nothing else writes it meanwhile (the
     * jobs run one at a time).
     */
    private fun draw(drawing: TileDrawing, stopped: () -> Boolean = { false }): Drawn {
        val picture = drawing.picture.value
        val size = drawing.renderSize
        if (stopped()) return Drawn.CopyMissing
        val clear = workingCopies.seeThrough(picture)
        fun drawOriginal(file: File) = PictureFiles.drawBanner(file, size.width, size.height,
            drawing.framing, background, clear, stopped)
        val legacy = File(originals, picture)
        val original = if (externalSources == null) drawOriginal(legacy)
            else externalSources.readOriginal(drawing.picture, legacy, stopped, ::drawOriginal)
        if (original != null) {
            val image = original.image
            val shape = if (drawing.withShape(original.alpha)) makeShape(image, drawing) else null
            return Drawn.Tile(PreparedTile(image, original.alpha, shape))
        }
        if (stopped()) return Drawn.CopyMissing
        // The source may be unplugged or its grant revoked. Keep using the derivative, even if
        // it was prepared for the previous screen size; never overwrite or delete an original.
        return when (val tile = workingCopies.drawTile(picture, size.width, size.height, drawing.framing, allowPreviousSize = true)) {
            is WorkingCopies.Tile.Drawn -> {
                val shape = if (drawing.withShape(tile.seeThrough)) makeShape(tile.image, drawing) else null
                Drawn.Tile(PreparedTile(tile.image, tile.seeThrough, shape))
            }
            WorkingCopies.Tile.NotMade -> Drawn.CopyMissing
            WorkingCopies.Tile.Damaged -> {
                workingCopies.fileOf(picture).delete()
                Drawn.CopyDamaged
            }
        }
    }

    private fun makeShape(image: Bitmap, drawing: TileDrawing) =
        shapes.make(image, if (drawing.quality == com.luncher.domain.appearance.BannerQuality.FULL)
            image.width.toFloat() / drawing.size.width.coerceAtLeast(1) else 1f)

    /**
     * Why a tile [made] as its file's header says isn't prepared for [drawing], or null if it is:
     * another size is another screen; none, or another picture, framing, shape, drawing or copy, is
     * outdated. An opaque picture's shape is its tile's, so with it the focus asks for nothing.
     */
    private fun whyPrepare(made: Made?, drawing: TileDrawing): PreparingCause? {
        if (made == null || made.picture != drawing.picture.value || made.fit != drawing.framing.fit.ordinal ||
            made.position != drawing.framing.position.ordinal || made.drawing != FilePictureImages.DRAWING ||
            made.copies != WorkingCopies.FORMAT || (made.band != null) != drawing.withShape(made.seeThrough)
        ) {
            return PreparingCause.OUTDATED
        }
        val target = drawing.renderSize
        return if (made.width == drawing.size.width && made.height == drawing.size.height &&
            made.quality == drawing.quality.percent && made.pixelWidth in 1..target.width &&
            made.pixelHeight in 1..target.height) null else PreparingCause.SCREEN_CHANGED
    }

    /** Last resort for an offline original with no readable working copy: retain the previously
     * prepared v3 pixels only for exactly the same framing, dimensions and quality. */
    private fun legacyTile(app: LaunchableApp, drawing: TileDrawing): PreparedTile<Bitmap>? {
        val previous = PixelFiles(MAGIC, 3)
        var made: Made? = null
        val images = try {
            previous.readAll(fileOf(app)) { input ->
                val header = readMade(input, drawing.quality.percent)
                val oldSize = drawing.quality.size(drawing.size)
                if (whyPrepare(header, drawing) != null || header.pixelWidth != oldSize.width ||
                    header.pixelHeight != oldSize.height) return@readAll null
                made = header
                listOfNotNull(PixelFiles.Shape(header.pixelWidth, header.pixelHeight),
                    header.band?.let(::maskShape), header.shadow?.let(::maskShape))
            }
        } finally { previous.releaseReadBuffers() }
        val header = made ?: return null
        if (images == null) return null
        val band = header.band
        val shadow = header.shadow
        val shape = if (band != null && shadow != null)
            ShapeMasks(TileMask(images[1], band.left, band.top), TileMask(images[2], shadow.left, shadow.top)) else null
        return PreparedTile(images[0], header.seeThrough, shape)
    }

    private fun maskShape(placed: Placed) = PixelFiles.Shape(placed.width, placed.height, Bitmap.Config.ALPHA_8)

    private fun readMade(input: DataInputStream): Made = readMade(input, null)

    private fun readMade(input: DataInputStream, legacyQuality: Int?): Made {
        val picture = input.readUTF()
        val fit = input.readInt()
        val position = input.readInt()
        val width = input.readInt()
        val height = input.readInt()
        val pixelWidth = input.readInt()
        val pixelHeight = input.readInt()
        val drawing = input.readInt()
        val copies = input.readInt()
        val quality = legacyQuality ?: input.readInt()
        val seeThrough = input.readBoolean()
        val shape = input.readBoolean()
        val band = if (shape) readPlaced(input) else null
        val shadow = if (shape) readPlaced(input) else null
        return Made(picture, fit, position, width, height, pixelWidth, pixelHeight, drawing, copies, quality, seeThrough, band, shadow)
    }

    private fun readPlaced(input: DataInputStream) = Placed(input.readInt(), input.readInt(), input.readInt(), input.readInt())

    /** [readMade]'s header, of [tile] drawn for [drawing]. */
    private fun writeMade(output: DataOutputStream, drawing: TileDrawing, tile: PreparedTile<Bitmap>) {
        output.writeUTF(drawing.picture.value)
        output.writeInt(drawing.framing.fit.ordinal)
        output.writeInt(drawing.framing.position.ordinal)
        output.writeInt(drawing.size.width)
        output.writeInt(drawing.size.height)
        output.writeInt(tile.image.width)
        output.writeInt(tile.image.height)
        output.writeInt(FilePictureImages.DRAWING)
        output.writeInt(WorkingCopies.FORMAT)
        output.writeInt(drawing.quality.percent)
        output.writeBoolean(tile.seeThrough)
        val shape = tile.shape
        output.writeBoolean(shape != null)
        if (shape != null) {
            writePlaced(output, shape.band)
            writePlaced(output, shape.shadow)
        }
    }

    private fun writePlaced(output: DataOutputStream, mask: TileMask<Bitmap>) {
        output.writeInt(mask.image.width)
        output.writeInt(mask.image.height)
        output.writeInt(mask.left)
        output.writeInt(mask.top)
    }

    /** One folder per package, a file per activity: what [deleteAllBut] needs to find the app. */
    private fun fileOf(app: LaunchableApp) = File(File(folder, app.packageName), app.activityName)

    companion object {
        /** Their folder, in filesDir: Android doesn't delete it, as it may a cache. */
        const val FOLDER = "tile-pictures"

        /** "LTIL": a file of this class. */
        private const val MAGIC = 0x4C54494C

        /** The file format's version: another one isn't prepared, and is made again. */
        private const val FORMAT = 4
    }
}
