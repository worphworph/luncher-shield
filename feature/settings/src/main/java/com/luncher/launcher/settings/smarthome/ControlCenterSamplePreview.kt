package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import com.luncher.domain.appearance.adaptiveForeground
import com.luncher.launcher.settings.R
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class SampleState { NORMAL, FOCUS, MOVING, MIXED }
internal enum class SampleColorRole {
    PANEL, BORDER, SURFACE, FOCUS, FRAME, MOVING, TEXT, ICON;
    fun sample(base:ControlCenterAppearance,color:Int?,alpha:Int,right:Int?,profile:HomeProfile):AppearanceSample {
        val a=when(this) {
            PANEL->base.copy(panel=color ?: base.panel,opacity=alpha)
            BORDER->base.copy(panelBorderColor=color,panelBorderOpacity=alpha,rightEdgeOpacity=right ?: base.rightEdgeOpacity)
            SURFACE->base.copy(surface=color ?: base.surface,surfaceOpacity=alpha)
            FOCUS->base.copy(accent=color ?: base.accent,focusOpacity=alpha)
            FRAME->base.copy(frameFocusColor=color ?: base.frameFocusColor,frameFocusOpacity=alpha,
                moveFocusColor=if(color!=null && color!=base.frameFocusColor) color else base.moveFocusColor)
            MOVING->base.copy(movingItemColor=color ?: base.movingItemColor,movingItemOpacity=alpha)
            TEXT->base.copy(textColor=color,textOpacity=alpha)
            ICON->base
        }
        val state=when(this) {
            FOCUS,FRAME->SampleState.FOCUS
            MOVING->SampleState.MOVING
            SURFACE,ICON->SampleState.NORMAL
            else->SampleState.MIXED
        }
        return AppearanceSample(a,state,if(this==ICON) profile.copy(iconColor=color,iconOpacity=alpha) else profile)
    }
}
internal data class AppearanceSample(
    val appearance:ControlCenterAppearance,val state:SampleState=SampleState.MIXED,
    val profile:HomeProfile=HomeProfile("Shortcut",emptyList()),val brightness:Int=100
)

/** Static local sample only: no panel, device clients, network, bitmap generation or persistence.
 * Colors, alpha, gradient stops, radius, icon and brightness math match the actual panel.
 * The miniature is fit-scaled only to remain legible in the dialog. */
internal class ControlCenterSamplePreview(context:Context):View(context) {
    private var sample=AppearanceSample(ControlCenterAppearance())
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    init {isFocusable=false;contentDescription="Live appearance preview"}
    fun show(value:AppearanceSample) {
        sample=value;invalidate()
    }
    private fun rgb(color:Int)=scalePanelRgb(color,sample.brightness.coerceAtMost(100))
    private fun dp(n:Float)=n*density
    private fun rounded(rect:RectF,radius:Float,color:Int,top:Int=color,stroke:Int?=null,line:Int=1):Drawable=
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(rgb(top),rgb(color))).apply {
            cornerRadius=radius
            if(stroke!=null)setStroke(line,rgb(stroke))
            setBounds(rect.left.roundToInt(),rect.top.roundToInt(),rect.right.roundToInt(),rect.bottom.roundToInt())
        }
    private fun colorMix(a:Int,b:Int,f:Float)=centerColorMix(a,b,f)
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        if(width<=0 || height<=0)return
        val a=sample.appearance
        canvas.drawColor(0xff3c4248.toInt())
        val metrics=resources.displayMetrics
        val baseWidth=smartHomePanelWidthPx(metrics.widthPixels,metrics.density,a.widthPercent)
        val maxWidth=smartHomePanelWidthPx(metrics.widthPixels,metrics.density,28)
        val fit=min(1f,(width-2*dp(6f)).coerceAtLeast(1f)/maxWidth.coerceAtLeast(1))
        val visual=screenVisualScale(metrics.widthPixels,metrics.density)*fit
        val panelW=baseWidth*fit
        val panel=RectF((width-panelW)/2f,dp(4f),(width+panelW)/2f,height-dp(4f))
        val radius=a.radius*density*fit
        val line=visual.roundToInt().coerceAtLeast(1)
        val boost=if(sample.brightness>100) {
            val filter=Paint().apply {colorFilter=ColorMatrixColorFilter(brightnessMatrix(sample.brightness))}
            canvas.saveLayer(panel,filter)
        } else canvas.save()
        val fill=uiColorOpacity(a.panel,a.opacity)
        val top=uiColorOpacity(colorMix(a.panel,0xff4b5c69.toInt(),.17f),a.opacity)
        val normal=rounded(panel,radius,fill,top,a.borderPaint(),line)
        val background=if(a.rightEdgeOpacity==100) normal else {
            val plain=rounded(panel,radius,fill,top)
            val edge=a.rightBorderPaint()
            val right=if(edge ushr 24==0) plain else rounded(panel,radius,fill,top,edge,line)
            PanelEdgeDrawable(normal,right,plain,radius,line).apply {
                setBounds(panel.left.roundToInt(),panel.top.roundToInt(),panel.right.roundToInt(),panel.bottom.roundToInt())
            }
        }
        background.draw(canvas)
        val inner=RectF(panel).apply {inset(7*visual,7*visual)}
        paint.color=rgb(a.separatorPaint());paint.strokeWidth=line.toFloat()
        canvas.drawLine(inner.left,inner.top+2*visual,inner.right,inner.top+2*visual,paint)
        inner.top+=8*visual
        val gap=5*visual
        val tileWidth=(inner.width()-gap)*.39f
        val desiredTileHeight=maxOf(80f,34f*a.shortcutIconPercent/100f+a.shortcutIconLabelGap+
            2*16f*a.shortcutTextPercent/100f*1.25f+2*a.shortcutVerticalPadding)*visual
        val tileHeight=min(inner.height(),desiredTileHeight)
        val tile=RectF(inner.left,inner.centerY()-tileHeight/2,inner.left+tileWidth,inner.centerY()+tileHeight/2)
        val desiredRowHeight=maxOf(38f,24f*a.listTextPercent/100f+8f)*visual
        val rowHeight=min(inner.height(),desiredRowHeight)
        val row=RectF(tile.right+gap,inner.centerY()-rowHeight/2,inner.right,inner.centerY()+rowHeight/2)
        val tileState=if(sample.state==SampleState.MIXED) SampleState.NORMAL else sample.state
        val rowState=if(sample.state==SampleState.MIXED) SampleState.FOCUS else sample.state
        drawItem(canvas,tile,radius,visual,line,tileState,true)
        drawItem(canvas,row,radius,visual,line,rowState,false)
        canvas.restoreToCount(boost)
    }
    private fun drawItem(canvas:Canvas,rect:RectF,radius:Float,scale:Float,line:Int,state:SampleState,tile:Boolean) {
        val a=sample.appearance
        if(rect.isEmpty)return
        val surfaceTop=uiColorOpacity(a.surface,a.surfaceOpacity)
        val surfaceBottom=uiColorOpacity(colorMix(a.surface,0xff10151b.toInt(),.25f),a.surfaceOpacity)
        val focusTop=colorMix(a.surface,a.accent,.24f)
        val focusBottom=colorMix(a.surface,a.accent,.12f)
        when(state) {
            SampleState.NORMAL,SampleState.MIXED -> rounded(rect,radius,surfaceBottom,surfaceTop).draw(canvas)
            SampleState.FOCUS -> {
                if(a.focusOpacity!=100) rounded(rect,radius,surfaceBottom,surfaceTop).draw(canvas)
                rounded(rect,radius,uiColorOpacity(focusBottom,a.focusOpacity),
                    uiColorOpacity(focusTop,a.focusOpacity),a.framePaint(false),line).draw(canvas)
            }
            SampleState.MOVING -> {
                if(a.movingItemOpacity!=100) rounded(rect,radius,surfaceBottom,surfaceTop).draw(canvas)
                rounded(rect,radius,a.movingFillPaint(),a.movingFillPaint(),a.framePaint(true),line).draw(canvas)
            }
        }
        val effective=when(state) {
            SampleState.FOCUS->if(a.focusOpacity<35) a.surface else focusTop
            SampleState.MOVING->colorMix(a.surface,a.movingItemColor,a.movingItemOpacity/100f)
            else->a.surface
        }
        val textColor=rgb(a.textPaint(a.textColor ?: adaptiveForeground(effective)))
        val profile=sample.profile
        val iconColor=if(tile) rgb(profile.iconPaint(profile.iconColor ?: profileColor(profile.icon))) else rgb(adaptiveForeground(a.surface))
        val icon=if(tile) MaterialIconCatalog.drawable(context,profile.materialIcon,iconColor)
            ?: context.getDrawable(profile.icon.drawable)?.mutate()?.apply {setTint(iconColor)}
            else context.getDrawable(R.drawable.smart_home_tune)?.mutate()?.apply {setTint(iconColor)}
        val label=if(tile) "Shortcut" else "Settings"
        val textPx=(if(tile) 16f*a.shortcutTextPercent/100f else 18f*a.listTextPercent/100f)*scale
        val iconPx=(if(tile) 34f*a.shortcutIconPercent/100f else 24f*a.listTextPercent/100f)*scale
        val spacing=(if(tile) a.shortcutIconLabelGap.toFloat() else 12f)*scale
        val outer=(if(tile) a.shortcutVerticalPadding.toFloat() else 4f)*scale
        paint.textSize=textPx.coerceAtLeast(1f)
        val textW=paint.measureText(label)
        val textH=paint.fontMetrics.descent-paint.fontMetrics.ascent
        val requiredW=if(tile) maxOf(iconPx,textW)+8*scale else iconPx+spacing+textW+24*scale
        val requiredH=if(tile) iconPx+spacing+textH+outer*2 else maxOf(iconPx,textH)+outer*2
        val fit=min(1f,min(rect.width()/requiredW.coerceAtLeast(1f),rect.height()/requiredH.coerceAtLeast(1f))).coerceAtLeast(.01f)
        paint.textSize=(textPx*fit).coerceAtLeast(1f);paint.color=textColor
        val h=paint.fontMetrics.descent-paint.fontMetrics.ascent
        val iconSize=(iconPx*fit).roundToInt().coerceAtLeast(1)
        val offset=spacing*fit
        if(tile) {
            val groupH=iconSize+offset+h
            val y=rect.centerY()-groupH/2
            val x=rect.centerX()-iconSize/2f
            icon?.setBounds(x.roundToInt(),y.roundToInt(),(x+iconSize).roundToInt(),(y+iconSize).roundToInt())
            icon?.draw(canvas)
            paint.textAlign=Paint.Align.CENTER
            canvas.drawText(label,rect.centerX(),y+iconSize+offset-paint.fontMetrics.ascent,paint)
        } else {
            val x=rect.left+12*scale*fit
            val y=rect.centerY()-iconSize/2f
            icon?.setBounds(x.roundToInt(),y.roundToInt(),(x+iconSize).roundToInt(),(y+iconSize).roundToInt())
            icon?.draw(canvas)
            paint.textAlign=Paint.Align.LEFT
            canvas.drawText(label,x+iconSize+offset,rect.centerY()-(paint.fontMetrics.ascent+paint.fontMetrics.descent)/2,paint)
        }
    }
}
