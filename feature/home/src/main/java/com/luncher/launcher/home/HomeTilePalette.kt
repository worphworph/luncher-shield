package com.luncher.launcher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.animation.AccelerateDecelerateInterpolator
import com.luncher.domain.apps.AppImages
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.jobs.LatestRequest
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.tilePaletteSource

/** A quick frame hue blend, independent of wallpaper fades and the breathing pulse. */
internal const val ADAPTIVE_COLOR_TRANSITION_MS = 160L

/** Tile colors have their own focus debounce. Wallpaper changes never extract or override a palette. */
internal class HomeTilePalette(
    private val activity:Activity,
    private val pictures:PictureImages<Bitmap>?,
    private val apps:AppImages<Bitmap>?,
    jobs:Jobs?,
    private val manual:()->Int,
    private val onPalette:(Boolean)->Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val loader = jobs?.let { LatestRequest(it,JobPriority.PICTURE_SCREENS) { action -> handler.post(action) } }
    private var visible = false
    private var pending:Runnable? = null
    private var focused:AppTileView? = null
    private var lastTile:java.lang.ref.WeakReference<AppTileView>? = null
    private var waiting=false
    private var attemptedArtwork:Bitmap? = null
    private var request=0L
    private var current:PictureId? = null
    private var animation:ValueAnimator? = null
    private var transition:AdaptiveTheme.Transition? = null

    fun start() { visible = true; focused = null; current = null }
    fun stop() {
        visible = false
        cancelPending()
        // Menus opened over Home keep its last settled tile color.
        transition?.apply(1f)
        cancelAnimation()
        focused = null
        current = null
        attemptedArtwork=null
    }

    fun restore(tile:AppTileView?) {
        focused=null
        current=null
        focus(tile ?: lastTile?.get()?.takeIf { it.isAttachedToWindow })
    }
    fun refreshArtwork(tile:AppTileView?) {
        if(tile!=null && focused===tile && current==null && !waiting && pending==null && tile.paletteArtwork()?.let { it!==attemptedArtwork }==true) {
            focused=null
            focus(tile)
        }
    }
    fun focus(tile:AppTileView?) {
        if (tile != null) lastTile=java.lang.ref.WeakReference(tile)
        if (!visible || focused === tile) return
        focused=tile
        attemptedArtwork=null
        cancelPending()
        if(tile==null) transition?.let { it.apply(1f);onPalette(true) }
        cancelAnimation()
        current=null
        if (!AdaptiveTheme.uses(activity,AdaptiveTheme.Source.TILE)) {
            cancelAnimation()
            current = null
            return
        }
        // Header focus must not jump to a wallpaper or neutral color.
        if (tile == null) return
        val target=++request
        pending = Runnable {
            pending = null
            if (!visible || request!=target || focused!==tile || !AdaptiveTheme.uses(activity,AdaptiveTheme.Source.TILE)) return@Runnable
            if(tile.width<=0 || tile.height<=0) {
                focused=null
                tile.post { if(visible && tile.isAttachedToWindow && tile.isFocused) focus(tile) }
                return@Runnable
            }
            val source=tilePaletteSource(activity,tile.app,tile.width,tile.height)
            val artwork=tile.paletteArtwork()
            attemptedArtwork=artwork
            if (!AdaptiveTheme.hasPalette(activity,source.id) && loader != null) {
                waiting=true
                if(artwork!=null) AdaptiveTheme.retry(source.id)
                loader.load({ stopped -> source.prepare(activity,pictures,apps,artwork,stopped=stopped) }) { ok ->
                    waiting=false
                    if (visible && request==target && focused===tile) apply(source.id,ok)
                }
            } else apply(source.id,AdaptiveTheme.hasPalette(activity,source.id))
        }.also { handler.postDelayed(it,150L) }
    }

    private fun apply(id:PictureId,prepared:Boolean) {
        if (!visible || !AdaptiveTheme.uses(activity,AdaptiveTheme.Source.TILE)) return
        current = id.takeIf { prepared }
        cancelAnimation()
        val next = AdaptiveTheme.transition(activity,AdaptiveTheme.Source.TILE,id,manual(),visibleArt=true)
        if (next == null) { onPalette(true); return }
        transition = next
        animation = ValueAnimator.ofFloat(0f,1f).apply {
            duration = ADAPTIVE_COLOR_TRANSITION_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                next.apply(it.animatedValue as Float)
                onPalette(false)
            }
            addListener(object:AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation:Animator) {
                    next.apply(1f)
                    transition = null
                    this@HomeTilePalette.animation = null
                    if (visible) onPalette(true)
                }
            })
            start()
        }
    }

    private fun cancelPending() {
        request++
        waiting=false
        pending?.let(handler::removeCallbacks)
        pending = null
        loader?.stop()
    }
    private fun cancelAnimation() {
        animation?.removeAllListeners()
        animation?.removeAllUpdateListeners()
        animation?.cancel()
        animation = null
        transition = null
    }
}
