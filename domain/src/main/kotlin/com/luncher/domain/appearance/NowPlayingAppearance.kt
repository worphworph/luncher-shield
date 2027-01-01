package com.luncher.domain.appearance

/** Positions are quarter-percent units: 0..400. Independent scale/width and two background alphas. */
data class NowPlayingAppearance(
    val enabled:Boolean=false,
    val x:Int=26,
    val y:Int=102,
    val scale:Int=100,
    val width:Int=100,
    val opacity:Int=100,
    val visualizer:Boolean=false,
    val mainOpacity:Int=100,
    val focusColor:Int=0xffb0b0b0.toInt(),
    val focusOpacity:Int=14,
    val cornerRadius:Int=19,
) {
    fun normalized()=copy(x=x.coerceIn(0,400),y=y.coerceIn(0,400),scale=scale.coerceIn(75,150),
        width=width.coerceIn(85,200),opacity=opacity.coerceIn(0,100),mainOpacity=mainOpacity.coerceIn(0,100),focusColor=focusColor or 0xff000000.toInt(),focusOpacity=focusOpacity.coerceIn(0,100),cornerRadius=cornerRadius.coerceIn(0,30))
}

data class NowPlayingBounds(val left:Int,val top:Int,val width:Int,val height:Int)

/** The reference has 288×134 logical px on a 1280×720 viewport. Scale keeps all vertical proportions. */
fun nowPlayingBounds(viewportWidth:Int,viewportHeight:Int,density:Float,appearance:NowPlayingAppearance):NowPlayingBounds? {
    if(!appearance.enabled || viewportWidth<=0 || viewportHeight<=0 || density<=0f)return null
    val a=appearance.normalized()
    val reference=minOf(viewportWidth/1280f,viewportHeight/720f)
    val unit=reference*a.scale/100f
    val h=(134*unit).toInt().coerceIn(1,viewportHeight)
    // Keep room for cover, text and controls even at the largest size and narrowest width.
    val w=maxOf((288*reference*a.width/100f).toInt(),(246*unit).toInt()).coerceIn(1,viewportWidth)
    return NowPlayingBounds((viewportWidth-w)*a.x/400,(viewportHeight-h)*a.y/400,w,h)
}
