package com.luncher.domain.appearance

/** Independent screen coordinates, size, width and alpha. Defaults position the card beneath the left logo. */
data class NowPlayingAppearance(
    val enabled: Boolean = false,
    val x: Int = 6,
    val y: Int = 24,
    val scale: Int = 100,
    val width: Int = 100,
    val opacity: Int = 45,
    val visualizer: Boolean = false,
) {
    fun normalized() = copy(x=x.coerceIn(0,100), y=y.coerceIn(0,100),
        scale=scale.coerceIn(75,150), width=width.coerceIn(75,175), opacity=opacity.coerceIn(0,100))
}

data class NowPlayingBounds(val left:Int,val top:Int,val width:Int,val height:Int)

/** A floating Home overlay: no space reserved, no layout side effects. Travel is clamped to the actual viewport. */
fun nowPlayingBounds(viewportWidth:Int,viewportHeight:Int,density:Float,appearance:NowPlayingAppearance):NowPlayingBounds? {
    if(!appearance.enabled || viewportWidth<=0 || viewportHeight<=0 || density<=0f) return null
    val a=appearance.normalized()
    val targetWidth=(190*density*a.width/100).toInt()
    val minimum=(145*density*a.scale/100).toInt()
    val defaultCap=(viewportWidth*0.20*a.width/100).toInt()
    val w=maxOf(minimum,minOf(targetWidth,defaultCap)).coerceIn(1,viewportWidth)
    val h=(76*density*a.scale/100).toInt().coerceIn(1,viewportHeight)
    return NowPlayingBounds((viewportWidth-w)*a.x/100,(viewportHeight-h)*a.y/100,w,h)
}
