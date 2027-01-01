package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** One small card, static except for actual audio measurements if explicitly enabled. */
class NowPlayingCard(context: Context) : LinearLayout(context) {
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private val cover=ImageView(context).apply {
        scaleType=ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(0xff333333.toInt())
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val bars=AudioBars(context).apply { visibility=View.GONE;contentDescription="Audio visualizer" }
    private val art=LinearLayout(context).apply { orientation=VERTICAL; gravity=Gravity.CENTER_HORIZONTAL }
    private val titleView=TextView(context).apply {
        setTextColor(Color.WHITE); typeface=Typeface.DEFAULT_BOLD; isSingleLine=true
        ellipsize=TextUtils.TruncateAt.END; includeFontPadding=false
    }
    private val artistView=TextView(context).apply {
        setTextColor(0xffdddddd.toInt()); isSingleLine=true
        ellipsize=TextUtils.TruncateAt.END; includeFontPadding=false
    }
    val previous=button(android.R.drawable.ic_media_previous,"Previous track")
    val toggle=button(android.R.drawable.ic_media_pause,"Pause")
    val next=button(android.R.drawable.ic_media_next,"Next track")
    private val buttons=LinearLayout(context).apply {
        orientation=HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
    }
    private var alphaPercent=45
    private var accent=0xffffab91.toInt()
    init {
        orientation=HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
        layoutDirection=View.LAYOUT_DIRECTION_LTR
        isFocusable=false
        art.addView(cover, LayoutParams(dp(46),dp(46)))
        art.addView(bars, LayoutParams(dp(46),dp(12)))
        addView(art,LayoutParams(dp(46),LayoutParams.WRAP_CONTENT))
        val body=LinearLayout(context).apply {
            orientation=VERTICAL; gravity=Gravity.CENTER_VERTICAL
            addView(titleView)
            addView(artistView)
            addView(buttons,LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT))
        }
        for (b in listOf(previous,toggle,next)) buttons.addView(b,LayoutParams(dp(24),dp(24)))
        addView(body,LayoutParams(0,LayoutParams.MATCH_PARENT,1f).apply { leftMargin=dp(6) })
        scale(100)
        theme(accent,alphaPercent)
    }
    /** When entering the group, expose play/pause as the sole initial D-pad target (or the first supported action). */
    override fun addFocusables(views:ArrayList<View>,direction:Int,focusableMode:Int) {
        if(!hasFocus()) {
            val entry=listOf(toggle,previous,next).firstOrNull { it.isFocusable && it.visibility==View.VISIBLE }
            entry?.addFocusables(views,direction,focusableMode)
        } else super.addFocusables(views,direction,focusableMode)
    }
    private fun button(icon:Int,label:String)=ImageView(context).apply {
        setImageResource(icon)
        contentDescription=label
        id=View.generateViewId()
        scaleType=ImageView.ScaleType.FIT_CENTER
        isFocusable=false
        isClickable=false
        alpha=0.3f
        setOnFocusChangeListener { v,f ->
            v.background=if(f) GradientDrawable().apply {
                cornerRadius=dp(5).toFloat()
                setColor(0x55ffffff)
            } else null
        }
    }
    fun actions(previousAction:()->Unit,toggleAction:()->Unit,nextAction:()->Unit) {
        previous.setOnClickListener { previousAction() }
        toggle.setOnClickListener { toggleAction() }
        next.setOnClickListener { nextAction() }
    }
    private fun availability(b:ImageView,enabled:Boolean) {
        b.isFocusable=enabled; b.isClickable=enabled; b.alpha=if(enabled) 1f else .28f
    }
    fun scale(percent:Int) {
        val f=percent.coerceIn(75,150)/100f
        val coverSize=(dp(46)*f).toInt()
        art.layoutParams=art.layoutParams.apply { width=coverSize }
        cover.layoutParams=cover.layoutParams.apply { width=coverSize; height=coverSize }
        bars.layoutParams=bars.layoutParams.apply { width=coverSize; height=(dp(12)*f).toInt() }
        for (b in listOf(previous,toggle,next)) {
            val s=(dp(24)*f).toInt()
            b.layoutParams=b.layoutParams.apply { width=s;height=s }
            val p=(dp(3)*f).toInt()
            b.setPadding(p,p,p,p)
        }
        titleView.textSize=12f*f
        artistView.textSize=10f*f
        val p=(dp(4)*f).toInt()
        setPadding(p,p,p,p)
    }
    fun theme(color:Int,opacity:Int) {
        accent=color
        alphaPercent=opacity.coerceIn(0,100)
        background=GradientDrawable().apply {
            cornerRadius=dp(7).toFloat()
            setColor(Color.argb(alphaPercent*255/100,23,23,23))
        }
        bars.accent=color
    }
    fun show(title:String,artist:String,bitmap:Bitmap?,playing:Boolean,canPrevious:Boolean,canToggle:Boolean,canNext:Boolean) {
        if(titleView.text.toString()!=title)titleView.text=title
        if(artistView.text.toString()!=artist)artistView.text=artist
        cover.setImageBitmap(bitmap)
        if(bitmap==null)cover.setImageResource(android.R.drawable.ic_media_play)
        toggle.setImageResource(if(playing)android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        toggle.contentDescription=if(playing)"Pause" else "Play"
        availability(previous,canPrevious); availability(toggle,canToggle); availability(next,canNext)
    }
    fun meter(levels:FloatArray?) {
        bars.visibility=if(levels==null)View.GONE else View.VISIBLE
        bars.setLevels(levels)
    }
    fun clear() {
        cover.setImageDrawable(null); titleView.text=""; artistView.text=""
        for(b in listOf(previous,toggle,next))availability(b,false)
        meter(null)
    }
    private class AudioBars(context:Context):View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        private var levels:FloatArray?=null
        var accent:Int=Color.WHITE
        fun setLevels(value:FloatArray?) { levels=value?.copyOf(); invalidate() }
        override fun onDraw(c:Canvas) {
            val v=levels?:return
            paint.color=accent
            val step=width.toFloat()/v.size
            for(i in v.indices)c.drawRect(step*i+step*.18f,height*(1-v[i].coerceIn(0f,1f)),step*(i+1)-step*.18f,height.toFloat(),paint)
        }
    }
}
