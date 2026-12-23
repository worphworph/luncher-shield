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
import com.luncher.domain.apps.HomeApp
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.jobs.LatestRequest
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.tilePaletteSource

/** Tile colors have their own focus debounce. Wallpaper changes never extract or override a palette. */
internal class HomeTilePalette(
    private val activity:Activity,
    private val pictures:PictureImages<Bitmap>?,
    private val apps:AppImages<Bitmap>?,
    private val library:com.luncher.domain.pictures.Pictures?,
    jobs:Jobs?,
    private val manual:()->Int,
    private val onPalette:(Boolean)->Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val loader = jobs?.let { LatestRequest(it,JobPriority.PICTURE_SCREENS) { action -> handler.post(action) } }
    private var visible = false
    private var pending:Runnable? = null
    private var focused:HomeApp? = null
    private var lastApp:HomeApp? = null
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
    }

    fun restore(app:HomeApp?) {
        focused = null
        current = null
        focus(app ?: lastApp)
    }
    fun focus(app:HomeApp?) {
        if (app != null) lastApp = app
        if (!visible || focused == app) return
        focused = app
        cancelPending()
        if (!AdaptiveTheme.uses(activity,AdaptiveTheme.Source.TILE)) {
            cancelAnimation()
            current = null
            return
        }
        // Header focus must not jump to a wallpaper or neutral color.
        if (app == null) return
        pending = Runnable {
            pending = null
            if (!visible || focused != app || !AdaptiveTheme.uses(activity,AdaptiveTheme.Source.TILE)) return@Runnable
            val source = tilePaletteSource(activity,app)
            if (current == source.id) return@Runnable
            if (AdaptiveTheme.shouldPrepare(activity,source.id) && loader != null) {
                val info = if (source.banner is com.luncher.domain.apps.Banner.Picture) library?.read()?.firstOrNull { it.id == source.id } else null
                loader.load({ stopped -> source.prepare(activity,pictures,apps,info?.let { it.width to it.height },stopped) }) {
                    if (visible && focused == app) apply(source.id)
                }
            } else apply(source.id)
        }.also { handler.postDelayed(it,150L) }
    }

    private fun apply(id:PictureId) {
        if (!visible || !AdaptiveTheme.uses(activity,AdaptiveTheme.Source.TILE)) return
        current = id
        cancelAnimation()
        val next = AdaptiveTheme.transition(activity,AdaptiveTheme.Source.TILE,id,manual())
        if (next == null) { onPalette(true); return }
        transition = next
        animation = ValueAnimator.ofFloat(0f,1f).apply {
            duration = 1500L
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
