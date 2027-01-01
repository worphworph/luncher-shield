package com.luncher.launcher.home

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import com.luncher.domain.appearance.NowPlayingAppearance
import com.luncher.domain.appearance.nowPlayingBounds
import com.luncher.launcher.ui.NowPlayingCard

/** A floating sibling of the main Home layout, whose measurement never changes the header or tiles. */
internal class NowPlayingOverlay(context:Context, private val recoverFocus:()->Unit):FrameLayout(context) {
    val card=NowPlayingCard(context)
    private var realTrack:PlayingTrack?=null
    private var sample=false
    private var accent=0xffffab91.toInt()
    var config=NowPlayingAppearance()
        set(value) {
            val normalized=value.normalized()
            if(field==normalized)return
            field=normalized
            card.scale(field.scale)
            card.theme(accent,field.opacity)
            render()
            requestLayout()
        }
    init {
        visibility=View.GONE
        isClickable=false
        isFocusable=false
        addView(card,LayoutParams(0,0))
    }
    fun track(track:PlayingTrack?) {
        realTrack=track
        render()
    }
    fun preview(enabled:Boolean) {
        sample=enabled
        render()
    }
    fun theme(color:Int) { accent=color; card.theme(color,config.opacity) }
    fun meter(levels:FloatArray?)=card.meter(levels)
    private fun render() {
        val value=realTrack ?: if(sample)PlayingTrack("Sample track","Sample artist",null,false,false) else null
        if(!config.enabled || value==null) {
            if(card.hasFocus())recoverFocus()
            visibility=View.GONE
            card.clear()
            return
        }
        if((card.previous.hasFocus()&&!value.previous)||(card.toggle.hasFocus()&&!value.toggle)||(card.next.hasFocus()&&!value.next))recoverFocus()
        visibility=View.VISIBLE
        card.show(value.title,value.artist,value.artwork,value.playing,value.previous,value.toggle,value.next)
    }
    override fun onMeasure(w:Int,h:Int) {
        val width=MeasureSpec.getSize(w)
        val height=MeasureSpec.getSize(h)
        val b=nowPlayingBounds(width,height,resources.displayMetrics.density,config)
        if(b!=null)card.measure(MeasureSpec.makeMeasureSpec(b.width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(b.height,MeasureSpec.EXACTLY))
        else card.measure(MeasureSpec.makeMeasureSpec(0,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.EXACTLY))
        setMeasuredDimension(width,height)
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        val bounds=nowPlayingBounds(width,height,resources.displayMetrics.density,config) ?: return
        card.layout(bounds.left,bounds.top,bounds.left+bounds.width,bounds.top+bounds.height)
    }
}
