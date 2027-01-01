package com.luncher.launcher.ui

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.animation.ValueAnimator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.view.animation.DecelerateInterpolator
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.text.TextUtils
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.roundToLong

/** Exact reference proportions, vector/native shader rendering. One stable D-pad focus target. */
class NowPlayingCard(context:Context):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint=TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val normalTypeface=Typeface.create("sans-serif",Typeface.NORMAL)
    private val boldTypeface=Typeface.create("sans-serif",Typeface.BOLD)
    private val coverSource=Rect()
    private var cachedCover:Bitmap?=null
    private val rect=RectF()
    private val shape=Path()
    private var logicalWidth=288f
    private var unit=1f
    private var mainShader:LinearGradient?=null
    private var darkOuter:RadialGradient?=null
    private var darkInner:LinearGradient?=null
    private var brightOuter:RadialGradient?=null
    private var brightInner:LinearGradient?=null
    private var cornerRadius=19f
    private var focusColor=0xffb0b0b0.toInt()
    private var focusAlpha=36
    private var focusHalo=0xffeeeeee.toInt()
    private var previewFocus=false
    private var outerAlpha=255
    private var mainAlpha=255
    private var title=""
    private var artist=""
    private var album=""
    private var app=""
    private var statusLabel="Now playing"
    private var modeLabel="Music controls"
    private var visualizerLabel="Audio visualizer active"
    private var artwork:Bitmap?=null
    private var playing=false
    private var canPrevious=false
    private var canToggle=false
    private var canNext=false
    private var position=-1L
    private var duration=-1L
    private var updatedAt=0L
    private var speed=0f
    private var musicMode=false
    private var reveal=0f
    private var revealAnimator:ValueAnimator?=null
    private var pressedAt=-1L
    private var longTriggered=false
    private var feedback=0
    private var previousAction:()->Unit={}
    private var toggleAction:()->Unit={}
    private var nextAction:()->Unit={}
    private var target:FloatArray?=null
    private var displayed=FloatArray(20)
    private var tickPending=false
    private var lastFrame=0L
    private val longPress=Runnable {
        if(pressedAt>=0 && hasFocus() && !longTriggered && (canPrevious||canNext)) {
            longTriggered=true
            musicMode=true
            animateButtons(true)
            updateDescription()
            invalidate()
        }
    }
    private val clearFeedback=Runnable { feedback=0;invalidate() }
    private val clockTick=Runnable {
        tickPending=false
        if(isShown && playing && position>=0)invalidate()
    }
    private val frameTick=Runnable {
        tickPending=false
        if(!isShown||!playing||target==null)return@Runnable
        val now=SystemClock.uptimeMillis()
        val elapsed=(now-lastFrame).coerceIn(1,100).toFloat()
        lastFrame=now
        val levels=target?:return@Runnable
        var moving=false
        for(i in displayed.indices) {
            val end=levels.getOrElse(i){0f}
            val delta=end-displayed[i]
            val tau=if(delta>0)45f else 160f
            displayed[i]+=(delta*(elapsed/(tau+elapsed)))
            if(abs(delta)>.01f)moving=true
        }
        invalidate()
        if(moving)scheduleFrame()
    }
    init {
        isFocusable=false
        isClickable=false
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES
        setOnFocusChangeListener { _, focused ->
            if(!focused)exitMode()
            invalidate()
        }
    }

    fun actions(previous:()->Unit,toggle:()->Unit,next:()->Unit) {
        previousAction=previous;toggleAction=toggle;nextAction=next
    }
    fun labels(status:String,mode:String,visualizer:String) { statusLabel=status;modeLabel=mode;visualizerLabel=visualizer;updateDescription() }
    fun appearance(outer:Int,main:Int,focusColor:Int=0xffb0b0b0.toInt(),focusOpacity:Int=14,radius:Int=19) {
        outerAlpha=outer.coerceIn(0,100)*255/100
        mainAlpha=main.coerceIn(0,100)*255/100
        cornerRadius=radius.coerceIn(0,30).toFloat()
        this.focusColor=focusColor or 0xff000000.toInt()
        focusAlpha=(focusOpacity.coerceIn(0,100)*255+50)/100
        fun halo(c:Int)=(c+(255-c)*62/79).coerceIn(0,255)
        focusHalo=Color.rgb(halo(Color.red(this.focusColor)),halo(Color.green(this.focusColor)),halo(Color.blue(this.focusColor)))
        invalidate()
    }
    fun previewFocus(enabled:Boolean) { if(previewFocus!=enabled){previewFocus=enabled;invalidate()} }
    /** The visible main panel, excluding the hidden control-column slot, for directional focus geometry. */
    fun mainPanelScreenRect():Rect? {
        if(!isShown||!isFocusable||width<=0||height<=0)return null
        val r=Rect()
        if(!getGlobalVisibleRect(r))return null
        val visibleWidth=(width-52f*height/134f).toInt().coerceAtLeast(1)
        r.right=minOf(r.right,r.left+visibleWidth)
        return if(r.isEmpty)null else r
    }
    fun show(title:String,artist:String,bitmap:Bitmap?,playing:Boolean,canPrevious:Boolean,canToggle:Boolean,canNext:Boolean,
             album:String="",app:String="",position:Long=-1,duration:Long=-1,updatedAt:Long=0,speed:Float=0f) {
        this.title=title;this.artist=artist;this.artwork=bitmap;this.playing=playing
        this.album=album;this.app=app
        this.canPrevious=canPrevious;this.canToggle=canToggle;this.canNext=canNext
        this.position=position;this.duration=duration;this.updatedAt=updatedAt;this.speed=speed
        isFocusable=canPrevious||canToggle||canNext
        if(!isFocusable)exitMode()
        if(!playing)stopMeter()
        updateDescription()
        invalidate()
        scheduleProgress()
    }
    private fun updateDescription() {
        contentDescription=listOf(title,artist,app,if(musicMode)modeLabel else statusLabel,if(target!=null)visualizerLabel else "").filter{it.isNotBlank()}.joinToString(", ")
    }
    fun meter(levels:FloatArray?) {
        if(levels==null||!playing||!isShown) { stopMeter();return }
        val first=target==null
        target=FloatArray(displayed.size){levels.getOrElse(it){0f}.coerceIn(0f,1f)}
        if(first){removeCallbacks(clockTick);tickPending=false;lastFrame=SystemClock.uptimeMillis();updateDescription()}
        scheduleFrame()
    }
    private fun scheduleFrame() {
        if(tickPending)return
        tickPending=true
        postDelayed(frameTick,34)
    }
    private fun scheduleProgress() {
        if(!isShown||!playing||position<0||target!=null||tickPending)return
        tickPending=true
        postDelayed(clockTick,1000)
    }
    private fun stopMeter() {
        val had=target!=null
        target=null
        if(had)updateDescription()
        displayed.fill(0f)
        removeCallbacks(frameTick)
        removeCallbacks(clockTick)
        tickPending=false
        lastFrame=0L
        invalidate()
        scheduleProgress()
    }
    fun clear() {
        title="";artist="";album="";app="";artwork=null;cachedCover=null;playing=false;position=-1;duration=-1
        isFocusable=false
        exitMode()
        resetButtons()
        stopMeter()
        updateDescription()
    }
    fun exitMode():Boolean {
        val was=musicMode
        musicMode=false
        if(was)animateButtons(false)
        pressedAt=-1
        longTriggered=false
        feedback=0
        removeCallbacks(longPress);removeCallbacks(clearFeedback)
        updateDescription()
        invalidate()
        return was
    }
    private fun resetButtons() {
        revealAnimator?.cancel();revealAnimator=null;reveal=0f
    }
    private fun animateButtons(open:Boolean) {
        val end=if(open)1f else 0f
        if(reveal==end){revealAnimator?.cancel();revealAnimator=null;return}
        val from=reveal
        revealAnimator?.cancel()
        if(!isAttachedToWindow||!isShown){reveal=end;invalidate();return}
        revealAnimator=ValueAnimator.ofFloat(from,end).apply {
            duration=(175*abs(end-from)).toLong().coerceAtLeast(55)
            interpolator=if(open)DecelerateInterpolator(1.7f) else AccelerateDecelerateInterpolator()
            addUpdateListener { reveal=it.animatedValue as Float;invalidate() }
            addListener(object:AnimatorListenerAdapter(){override fun onAnimationEnd(animation:Animator){if(revealAnimator===animation)revealAnimator=null}})
            start()
        }
    }
    private fun ok(key:Int)=key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean {
        if(ok(keyCode)) {
            if(event.repeatCount==0) {
                pressedAt=event.eventTime
                longTriggered=false
                if(!musicMode)postDelayed(longPress,ViewConfiguration.getLongPressTimeout().toLong())
            }
            if(!musicMode&&!longTriggered&&pressedAt>=0&&(event.isLongPress||event.eventTime-pressedAt>=ViewConfiguration.getLongPressTimeout())&&(canPrevious||canNext))longPress.run()
            return true
        }
        if(musicMode) {
            when(keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if(event.repeatCount==0) {
                        if(keyCode==KeyEvent.KEYCODE_DPAD_LEFT&&canPrevious){previousAction();flash(-1)}
                        else if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT&&canNext){nextAction();flash(1)}
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN -> {exitMode();return false}
                KeyEvent.KEYCODE_BACK -> {exitMode();return true}
            }
        }
        return super.onKeyDown(keyCode,event)
    }
    override fun onKeyUp(keyCode:Int,event:KeyEvent):Boolean {
        if(ok(keyCode)) {
            removeCallbacks(longPress)
            if(pressedAt>=0&&!longTriggered&&!musicMode&&event.eventTime-pressedAt>=ViewConfiguration.getLongPressTimeout()&&(canPrevious||canNext))longPress.run()
            if(pressedAt>=0&&!longTriggered&&canToggle&&!event.isCanceled){toggleAction();flash(2)}
            pressedAt=-1L;longTriggered=false
            return true
        }
        if(musicMode&&keyCode in intArrayOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT))return true
        return super.onKeyUp(keyCode,event)
    }
    private fun flash(which:Int) {feedback=which;removeCallbacks(clearFeedback);postDelayed(clearFeedback,170);invalidate()}
    override fun onDetachedFromWindow(){exitMode();resetButtons();target=null;removeCallbacks(frameTick);removeCallbacks(clockTick);tickPending=false;super.onDetachedFromWindow()}
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        if(h<=0||w<=0)return
        unit=h/134f
        logicalWidth=w/unit
        mainShader=LinearGradient(0f,5f,0f,129f,intArrayOf(0xff262628.toInt(),0xff3a3a3c.toInt()),null,Shader.TileMode.CLAMP)
        darkOuter=RadialGradient(23.5f,13f,38f,intArrayOf(0xff252526.toInt(),0xff333334.toInt(),0xff3d3d3e.toInt(),0xff272728.toInt()),floatArrayOf(0f,.48f,.87f,1f),Shader.TileMode.CLAMP)
        darkInner=LinearGradient(0f,0f,0f,25f,0xff171718.toInt(),0xff3c3c3d.toInt(),Shader.TileMode.CLAMP)
        brightOuter=RadialGradient(23.5f,22f,33f,intArrayOf(0xffc9c9cb.toInt(),0xffeeeeef.toInt(),0xffffffff.toInt()),floatArrayOf(0f,.58f,1f),Shader.TileMode.CLAMP)
        brightInner=LinearGradient(0f,0f,0f,30f,0xffc9c9cb.toInt(),0xfffafafa.toInt(),Shader.TileMode.CLAMP)
    }
    private fun rr(c:Canvas,l:Float,t:Float,r:Float,b:Float,radius:Float,color:Int,alpha:Int=255,shader:Shader?=null) {
        rect.set(l,t,r,b)
        paint.color=color;paint.alpha=alpha;paint.shader=shader;paint.style=Paint.Style.FILL
        c.drawRoundRect(rect,radius,radius,paint)
        paint.shader=null;paint.alpha=255
    }
    private fun text(c:Canvas,value:String,x:Float,baseline:Float,size:Float,color:Int,maxWidth:Float,bold:Boolean=false) {
        if(value.isBlank()||maxWidth<=0)return
        textPaint.color=color;textPaint.textSize=size;textPaint.typeface=if(bold)boldTypeface else normalTypeface
        textPaint.textAlign=Paint.Align.LEFT
        val fit=TextUtils.ellipsize(value,textPaint,maxWidth,TextUtils.TruncateAt.END).toString()
        c.drawText(fit,x,baseline,textPaint)
    }
    private fun albumCover(c:Canvas) {
        val bitmap=artwork
        rect.set(12f,12f,92f,92f)
        shape.reset();shape.addRoundRect(rect,10f,10f,Path.Direction.CW)
        c.save();c.clipPath(shape)
        paint.shader=null;paint.color=0xff222224.toInt();paint.alpha=255
        c.drawRect(rect,paint)
        if(bitmap!=null&&!bitmap.isRecycled) {
            if(cachedCover!==bitmap){
                val size=minOf(bitmap.width,bitmap.height)
                coverSource.set((bitmap.width-size)/2,(bitmap.height-size)/2,(bitmap.width+size)/2,(bitmap.height+size)/2)
                cachedCover=bitmap
            }
            c.drawBitmap(bitmap,coverSource,rect,paint)
        } else {
            text(c,"♪",40f,61f,25f,0xffaaaaaa.toInt(),38f)
        }
        c.restore()
    }
    private fun button(c:Canvas,x:Float,y:Float,w:Float,h:Float,which:Int,enabled:Boolean,alpha:Int) {
        val light=which==2
        c.save();c.translate(x,y)
        rr(c,0f,0f,w,h,13f,Color.WHITE,alpha,if(light)brightOuter else darkOuter)
        val diameter=if(light)29f else 24f
        val cx=w/2;val cy=h/2
        rr(c,cx-diameter/2,cy-diameter/2,cx+diameter/2,cy+diameter/2,diameter/2,Color.WHITE,alpha,if(light)brightInner else darkInner)
        if(feedback==which||(musicMode&&light)||(hasFocus()&&light))rr(c,0f,0f,w,h,13f,if(light)Color.WHITE else 0xffe0e0e0.toInt(),(if(feedback==which)45 else 14)*alpha/255)
        val glyphColor=if(light)0xff1b1b1c.toInt() else Color.WHITE
        paint.color=glyphColor;paint.alpha=(if(enabled)255 else 85)*alpha/255;paint.style=Paint.Style.FILL;paint.shader=null
        if(light&&playing){
            rr(c,cx-5f,cy-6f,cx-1.5f,cy+6f,1f,glyphColor,(if(enabled)255 else 85)*alpha/255)
            rr(c,cx+1.5f,cy-6f,cx+5f,cy+6f,1f,glyphColor,(if(enabled)255 else 85)*alpha/255)
        } else {
            val dir=if(which==-1)-1 else 1
            shape.reset()
            shape.moveTo(cx-4f*dir,cy-4.5f);shape.lineTo(cx+3f*dir,cy);shape.lineTo(cx-4f*dir,cy+4.5f);shape.close()
            paint.pathEffect=CornerPathEffect(.7f);c.drawPath(shape,paint);paint.pathEffect=null
            if(which!=2)rr(c,cx+5f*dir-0.9f,cy-4.8f,cx+5f*dir+0.9f,cy+4.8f,.9f,glyphColor,(if(enabled)255 else 85)*alpha/255)
        }
        paint.alpha=255;c.restore()
    }
    private fun elapsed():Long {
        if(position<0)return -1
        val t=if(playing&&updatedAt>0)position+((SystemClock.elapsedRealtime()-updatedAt).coerceAtLeast(0)*speed).roundToLong() else position
        return if(duration>0)t.coerceIn(0,duration) else t.coerceAtLeast(0)
    }
    private fun time(ms:Long):String {
        if(ms<0)return ""
        val sec=ms/1000
        val minutes=sec/60
        val seconds=(sec%60).toString().padStart(2,'0')
        return if(minutes>=60)"${minutes/60}:${(minutes%60).toString().padStart(2,'0')}:$seconds" else "$minutes:$seconds"
    }
    private fun progress(c:Canvas,mainRight:Float) {
        val now=elapsed();val pos=if(now>=0&&duration>0)(now.toDouble()/duration).toFloat().coerceIn(0f,1f) else -1f
        val leftText=time(now);val rightText=time(duration)
        textPaint.typeface=boldTypeface;textPaint.textSize=15f
        val naturalLeft=textPaint.measureText(leftText)
        val naturalRight=textPaint.measureText(rightText)
        val gap=6f
        val available=mainRight-24f
        val factor=if(naturalLeft+naturalRight>0f)minOf(1f,((available-2*gap-22f).coerceAtLeast(1f))/(naturalLeft+naturalRight)) else 1f
        val size=(15f*factor).coerceAtLeast(9f)
        textPaint.textSize=size
        val leftWidth=textPaint.measureText(leftText)
        val rightWidth=textPaint.measureText(rightText)
        val left=12f+if(leftText.isEmpty())0f else leftWidth+gap
        val right=mainRight-12f-if(rightText.isEmpty())0f else rightWidth+gap
        text(c,leftText,12f,116f,size,Color.WHITE,leftWidth+1f,true)
        text(c,rightText,mainRight-12f-rightWidth,116f,size,0xfff0f0f0.toInt(),rightWidth+1f,true)
        if(right<=left+5f)return
        paint.strokeWidth=1.9f;paint.strokeCap=Paint.Cap.ROUND;paint.style=Paint.Style.STROKE;paint.shader=null
        val marker=if(pos>=0)left+(right-left)*pos else -1f
        val spacing=4.2f
        val n=((right-left)/spacing).toInt().coerceAtLeast(1)
        for(i in 0..n) {
            val x=left+spacing*i
            val live=target!=null&&(marker<0||x<=marker)
            val amp=if(live)displayed[(i*displayed.size/(n+1)).coerceIn(0,displayed.lastIndex)] else 0f
            val a=if(live)(amp*10f).coerceAtLeast(.55f) else .3f
            paint.color=if(marker>=0&&x<=marker)0xffeeeeee.toInt() else 0xff858587.toInt()
            c.drawLine(x,110f-a,x,110f+a,paint)
        }
        if(marker>=0) {
            paint.color=0xffff913a.toInt();paint.strokeWidth=1.35f
            c.drawLine(marker,98f,marker,121f,paint)
            paint.style=Paint.Style.FILL
        }
        paint.style=Paint.Style.FILL;paint.alpha=255
    }
    override fun onDraw(c:Canvas) {
        super.onDraw(c)
        if(unit<=0)return
        c.save();c.scale(unit,unit)
        val mainRight=logicalWidth-57f
        val alpha=(reveal*255).toInt().coerceIn(0,255)
        // Controls start under the main card and are revealed to its right, with unchanged final geometry.
        // Clip to the reveal slot; no visible black strip exists when the mode is closed.
        if(alpha>0) {
            c.save()
            c.clipRect(mainRight+5f,0f,logicalWidth,134f)
            val x=logicalWidth-52f-52f*(1f-reveal)
            button(c,x,5f,47f,34f,1,canNext,alpha)
            button(c,x,44f,47f,46f,2,canToggle,alpha)
            button(c,x,95f,47f,34f,-1,canPrevious,alpha)
            c.restore()
        }
        rr(c,0f,0f,mainRight+5f,134f,cornerRadius,Color.BLACK,outerAlpha)
        rr(c,5f,5f,mainRight,129f,(cornerRadius-4).coerceAtLeast(0f),Color.WHITE,mainAlpha,mainShader)
        // Independent focus layer: works with either background at 0 or 100 percent, no stroke/size change.
        if((hasFocus()||previewFocus)&&focusAlpha>0) {
            rr(c,1f,1f,mainRight+4f,133f,(cornerRadius-1).coerceAtLeast(0f),focusHalo,(focusAlpha*9+18)/36)
            rr(c,3f,3f,mainRight+2f,131f,(cornerRadius-3).coerceAtLeast(0f),focusHalo,(focusAlpha*10+18)/36)
            rr(c,5f,5f,mainRight,129f,(cornerRadius-4).coerceAtLeast(0f),focusColor,focusAlpha)
        }
        albumCover(c)
        val right=mainRight-10f
        text(c,title,102f,41.5f,20.8f,Color.WHITE,right-102f,true)
        text(c,artist,102f,61.8f,17.9f,0xffeeeeee.toInt(),right-102f)
        text(c,app,102f,84f,14.2f,0xffc9c9cb.toInt(),right-102f)
        progress(c,mainRight)
        c.restore()
        scheduleProgress()
    }
}
