package com.luncher.launcher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.view.animation.AccelerateDecelerateInterpolator
import com.luncher.domain.appearance.Background
import com.luncher.domain.appearance.WallpaperQuality
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.jobs.LatestRequest
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureStyle
import com.luncher.domain.wallpaper.Wallpaper
import com.luncher.domain.wallpaper.WallpaperFrost
import com.luncher.launcher.ui.TileFrost
import com.luncher.launcher.ui.color
import com.luncher.launcher.ui.screenSize
import com.luncher.launcher.ui.R as UiR

/** The stored normal background, with an optional transient focused tile wallpaper. */
internal class HomeWallpaper(
    private val activity: Activity,
    private val wallpaper: Wallpaper<Bitmap>,
    private val focusImages: PictureImages<Bitmap>?,
    focusJobs: Jobs?,
    private val focusFrost: WallpaperFrost<Bitmap>?,
    private val onPicture: (Boolean) -> Unit,
    private val manualAccent: () -> Int = { 0xffee8844.toInt() },
    private val onPalette: (Boolean) -> Unit = {},
    private val onFrost: (TileFrost?) -> Unit,
) {
    private data class FocusFrame(val image: Bitmap, val frost: Bitmap?)
    private data class FocusKey(val picture: PictureId, val width: Int, val height: Int, val dim: Int)
    // Reuse the two most recent distinct pictures, independent of how many tiles name them.
    private val recent = com.luncher.domain.pictures.RecentImages<FocusKey, FocusFrame>(2)
    private var baseBackground: Background? = null
    private val plain = ColorDrawable(activity.color(UiR.color.background))
    private val handler = Handler(Looper.getMainLooper())
    private val loader = focusJobs?.let { LatestRequest(it, JobPriority.PICTURE_SCREENS) { action -> handler.post(action) } }
    private val adaptive = com.luncher.launcher.ui.AdaptiveTheme
    private val paletteLoader = focusJobs?.let { LatestRequest(it, JobPriority.PICTURE_SCREENS) { action -> handler.post(action) } }
    private var waitingImage: Bitmap? = null
    private var waitingKey:PictureId? = null
    private var paletteTransition: com.luncher.launcher.ui.AdaptiveTheme.Transition? = null
    private var paletteAnimation: ValueAnimator? = null
    private var basePicture: PictureId? = null
    private var baseStyle=PictureStyle()
    private var displayGeneration=0L
    private var pending: Runnable? = null
    private var focused: PictureId? = null
    private var focusedDim = 0
    private var visible = false
    private var quality = WallpaperQuality.FULL_HD
    private var baseImage: Bitmap? = null
    private var baseFrost: Bitmap? = null
    private var foreground: FocusFrame? = null
    private var shown: Bitmap? = null
    private var shownPicture:PictureId? = null
    private var shownStyle=PictureStyle()
    private var shownDrawable: Drawable = plain
    private var shownFrost: Bitmap? = null
    private var animation: ValueAnimator? = null
    private var applied = false
    private val follow: () -> Unit = { apply(wallpaper.state) }

    fun start() {
        visible = true
        wallpaper.addListener(follow)
        apply(wallpaper.state)
    }

    fun stop() {
        finishAnimation(settlePalette=true)
        visible = false
        wallpaper.removeListener(follow)
        cancelPending()
        focused = null
        focusedDim = 0
        foreground = null
        recent.clear()
        display(baseImage, baseFrost, animate = false)
    }

    fun show(background: Background, quality: WallpaperQuality = WallpaperQuality.FULL_HD) {
        val changed = this.quality != quality
        val backgroundChanged = baseBackground != background
        baseBackground = background
        this.quality = quality
        if (changed) recent.clear()
        val screen = activity.screenSize()
        val (w, h) = quality.size(screen.width, screen.height)
        wallpaper.show(background, w, h)
        if (foreground == null && wallpaper.readyFor(background) != null && baseImage != null) {
            display(baseImage,baseFrost,animate=false)
        }
        if ((changed || backgroundChanged) && focused != null) {
            val picture = focused
            focused = null
            focus(picture, focusedDim)
        }
    }

    /** Debounce rapid moves; share the bounded recent cache across tiles by picture identity. */
    fun focus(picture: PictureId?, dim: Int = 0) {
        if (!visible || (focused == picture && focusedDim == dim)) return
        focused = picture
        focusedDim = dim
        cancelPending()
        if (picture == null || loader == null || focusImages == null) {
            foreground = null
            display(baseImage, baseFrost, animate = true)
            return
        }
        val base = baseBackground
        if (base != null && base.picture == picture && base.style == PictureStyle(dim = dim) && baseImage != null) {
            foreground = null
            display(baseImage, baseFrost, animate = true)
            return
        }
        val screen = activity.screenSize()
        val (width,height) = quality.size(screen.width, screen.height)
        val key = FocusKey(picture, width, height, dim)
        recent[key]?.let {
            foreground = it
            display(it.image,it.frost,animate=true,picture=picture,style=PictureStyle(dim=dim))
            return
        }
        pending = Runnable {
            loader.load({ stopped ->
                val image = focusImages.render(picture, width, height, PictureStyle(dim = dim), stopped)
                if (image == null) null else if (stopped()) { image.recycle(); null } else {
                    val result = FocusFrame(image, focusFrost?.frost(image))
                    if (stopped()) { discard(result); null } else result
                }
            }, { result -> discard(result) }) { result ->
                if (!visible || focused != picture || focusedDim != dim) { discard(result); return@load }
                if (result != null) {
                    recent[key] = result
                }
                foreground = result
                display(result?.image ?: baseImage,if(result==null) baseFrost else result.frost,animate=true,
                    picture=if(result==null) basePicture else picture,style=if(result==null)baseStyle else PictureStyle(dim=dim))
            }
        }.also { handler.postDelayed(it, 150) }
    }

    // Only frames that were never displayed may be recycled explicitly.
    private fun discard(frame: FocusFrame?) {
        frame ?: return
        if (frame.frost !== frame.image) frame.frost?.recycle()
        frame.image.recycle()
    }

    private fun cancelPending() {
        displayGeneration++
        paletteLoader?.stop()
        waitingImage = null
        waitingKey=null
        pending?.let(handler::removeCallbacks)
        pending = null
        loader?.stop()
    }

    private fun apply(state: Wallpaper.State<Bitmap>) {
        val ready = state as? Wallpaper.State.Ready
        baseImage = ready?.image
        baseFrost = ready?.frost
        val drawing = wallpaper.readyDrawing()
        basePicture = drawing?.picture
        baseStyle = drawing?.style ?: PictureStyle()
        val base = baseBackground
        if (ready != null && focused != null && base != null && base.picture == focused && base.style == PictureStyle(dim = focusedDim)) {
            cancelPending()
            foreground = null
            display(baseImage, baseFrost, animate = false)
        } else if (foreground == null) display(baseImage, baseFrost, animate = false)
    }

    /** Settings can be a translucent window; onResume restores a changed palette source. */
    fun restorePalette() {
        if (wallpaperColors()) display(shown,shownFrost,false,shownPicture,shownStyle)
    }
    private fun wallpaperColors() = visible && adaptive.uses(activity, com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER)
    private fun display(image:Bitmap?,frost:Bitmap?,animate:Boolean,picture:PictureId?=basePicture,style:PictureStyle=baseStyle) {
        val id=picture.takeIf { image!=null }
        val key=if(wallpaperColors() && id!=null && image!=null) adaptive.pictureKey(com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER,id,image.width,image.height,style) else null
        if(wallpaperColors() && image!=null && key!=null && adaptive.shouldPrepare(activity,key) && paletteLoader!=null) {
            if(waitingImage===image && waitingKey==key) return
            val request=++displayGeneration
            waitingImage=image
            waitingKey=key
            // The cache miss is measured from the exact prepared frame about to be displayed,
            // not from another unframed original or the previous wallpaper.
            paletteLoader.load({ stopped -> adaptive.prepareVisible(activity,key,image,stopped) }) {
                if(request!=displayGeneration || !visible || waitingImage!==image || waitingKey!=key) return@load
                waitingImage=null
                waitingKey=null
                displayReady(image,frost,animate,id,style,key)
            }
            return
        }
        displayGeneration++
        paletteLoader?.stop()
        waitingImage=null
        waitingKey=null
        displayReady(image,frost,animate,id,style,key)
    }
    private fun displayReady(image:Bitmap?,frost:Bitmap?,animate:Boolean,id:PictureId?,style:PictureStyle,key:PictureId?) {
        shownPicture=id
        shownStyle=style
        if (applied && image === shown && frost === shownFrost) {
            if (!animate) finishAnimation()
            if (wallpaperColors() && animation == null) {
                adaptive.transition(activity,com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER,key,manualAccent(),image!=null)?.apply(1f)
                onPalette(true)
            }
            return
        }
        finishAnimation(settlePalette=false)
        val pictureChanged = !applied || (image == null) != (shown == null)
        val previous = shownDrawable
        val next = if (image == null) ColorDrawable(activity.color(UiR.color.background)) else BitmapDrawable(activity.resources, image)
        val fade = animate && applied && previous !== next
        applied = true
        shown = image
        shownFrost = frost
        shownDrawable = next
        if (pictureChanged) onPicture(image != null)
        onFrost(if (image != null && frost != null) activity.screenSize().let { TileFrost(frost, it.width, it.height) } else null)
        paletteTransition = if (wallpaperColors()) adaptive.transition(activity,com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER,key,manualAccent(),image!=null) else null
        if (!fade) {
            activity.window.setBackgroundDrawable(next)
            paletteTransition?.apply(1f)
            paletteTransition = null
            if (wallpaperColors()) onPalette(true)
            return
        }
        next.alpha = 0
        val layers = LayerDrawable(arrayOf(previous, next))
        activity.window.setBackgroundDrawable(layers)
        animatePalette()
        animation = ValueAnimator.ofInt(0,255).apply {
            duration = 1500L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val alpha = it.animatedValue as Int
                next.alpha = alpha

            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    next.alpha = 255
                    activity.window.setBackgroundDrawable(next)
                    this@HomeWallpaper.animation = null
                }
            })
            start()
        }
    }

    /** Blend only the frame/accent in 160ms; the wallpaper retains its own 1500ms fade. */
    private fun animatePalette() {
        val target=paletteTransition ?: return
        paletteAnimation=ValueAnimator.ofFloat(0f,1f).apply {
            duration=ADAPTIVE_COLOR_TRANSITION_MS
            interpolator=AccelerateDecelerateInterpolator()
            addUpdateListener {
                target.apply(it.animatedValue as Float)
                if(wallpaperColors()) onPalette(false)
            }
            addListener(object:AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation:Animator) {
                    target.apply(1f)
                    paletteTransition=null
                    paletteAnimation=null
                    if(wallpaperColors()) onPalette(true)
                }
            })
            start()
        }
    }

    private fun finishAnimation(settlePalette:Boolean=true) {
        animation?.removeAllListeners()
        animation?.removeAllUpdateListeners()
        animation?.cancel()
        animation = null
        // Cancel callbacks before retargeting: AdaptiveTheme.transition starts from current RGB.
        paletteAnimation?.removeAllListeners()
        paletteAnimation?.removeAllUpdateListeners()
        paletteAnimation?.cancel()
        paletteAnimation=null
        if(settlePalette) paletteTransition?.let { it.apply(1f); if(wallpaperColors()) onPalette(true) }
        paletteTransition = null
        shownDrawable.alpha = 255
        activity.window.setBackgroundDrawable(shownDrawable)
    }
}
