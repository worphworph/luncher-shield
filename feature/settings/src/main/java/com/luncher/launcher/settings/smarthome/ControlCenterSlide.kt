package com.luncher.launcher.settings.smarthome

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.roundToLong

/** The default Android accelerate/decelerate interpolator, retained in both directions. */
internal fun panelSlideOffset(width:Float,progress:Float):Float =
    width*(1f-(cos((progress.coerceIn(0f,1f)+1f)*PI)/2.0+0.5).toFloat())
internal fun panelSlideTravelDuration(refreshRate:Float,from:Float,to:Float):Long =
    (panelSlideDuration(refreshRate)*abs(to.coerceIn(0f,1f)-from.coerceIn(0f,1f))).roundToLong().coerceAtLeast(1L)

/** Main-thread-only, reversible slide. Progress is linear in time; the existing
 * accelerate/decelerate curve maps it to position in either direction. Reversing
 * partway preserves both the current position and the remaining travel time. */
internal class ControlCenterSlide(
    private val panel: SmartHomePanel,
    private val width: Float,
    private val refreshRate: () -> Float,
    private val onClosed: () -> Unit
) {
    private var progress=0f
    private var animator:ValueAnimator?=null
    private var generation=0L
    private var started=false
    private var disposed=false
    private var targetOpen=true
    val isClosing get()=!targetOpen && !disposed

    init { panel.translationX=width }

    fun start() {
        if(disposed || started) return
        started=true
        move(targetOpen)
    }

    fun toggle() {
        if(disposed) return
        move(!targetOpen)
    }

    fun open() {
        if(!disposed && !targetOpen) move(true)
    }

    private fun move(open:Boolean) {
        targetOpen=open
        panel.setSlideClosing(!open)
        val request=++generation
        animator?.let { old ->
            old.removeAllListeners()
            old.removeAllUpdateListeners()
            old.cancel()
        }
        animator=null
        val end=if(open) 1f else 0f
        if(!started && open) return // first layout still owns the opening start
        if(progress==end) {
            if(!open) onClosed()
            return
        }
        val travelDuration=panelSlideTravelDuration(refreshRate(),progress,end)
        val animation=ValueAnimator.ofFloat(progress,end).apply {
            duration=travelDuration
            interpolator=LinearInterpolator()
            addUpdateListener {
                if(!disposed && request==generation) {
                    progress=(it.animatedValue as Float).coerceIn(0f,1f)
                    panel.translationX=panelSlideOffset(width,progress)
                }
            }
            addListener(object:AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation:Animator) {
                    if(disposed || request!=generation) return
                    animator=null;progress=end
                    panel.translationX=if(open) 0f else width
                    if(!open) onClosed()
                }
            })
        }
        animator=animation
        animation.start()
    }

    fun cancel() {
        if(disposed) return
        disposed=true;generation++
        animator?.let { old ->
            old.removeAllListeners()
            old.removeAllUpdateListeners()
            old.cancel()
        }
        animator=null
    }
}
