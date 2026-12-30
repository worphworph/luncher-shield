package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.content.Intent
import android.graphics.Color
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.settings.AppearanceActivity
import com.luncher.launcher.settings.DeviceStatusActivity
import com.luncher.launcher.settings.HideAppsActivity
import com.luncher.launcher.ui.R as UiR
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.text.TextUtils
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors
import com.luncher.launcher.settings.R
import com.luncher.domain.appearance.ThemeAppearance
import com.luncher.domain.appearance.colorRoles
import com.luncher.domain.appearance.adaptiveForeground

/** Stable row-major two-column neighbors, including an odd final row. No horizontal wrap. */
internal fun shortcutGridNeighbor(index:Int,count:Int,key:Int):Int? {
    if(index !in 0 until count) return null
    return when(key) {
        KeyEvent.KEYCODE_DPAD_LEFT -> if(index%2==1) index-1 else null
        KeyEvent.KEYCODE_DPAD_RIGHT -> if(index%2==0 && index+1<count) index+1 else null
        KeyEvent.KEYCODE_DPAD_UP -> if(index>=2) index-2 else null
        KeyEvent.KEYCODE_DPAD_DOWN -> if(index+2<count) index+2 else if(index%2==1 && index+1<count) index+1 else null
        else -> null
    }
}
internal const val SHORTCUT_PAGE_SIZE=8
private const val ROOT_ROW_ORDER="root-quick-actions"
/** A user may customize the quick list without losing the only route to launcher settings. */
internal val launcherPrimaryActions=listOf(QuickAction.SYSTEM_SETTINGS,QuickAction.DEVICE_STATUS,
    QuickAction.RESTART_SHIELD,QuickAction.FIND_REMOTE,QuickAction.APPEARANCE)
internal val launcherSetupActions=listOf(QuickAction.HIDE_APPS,QuickAction.FOLDERS,QuickAction.LAYOUTS,
    QuickAction.GRAPHICS,QuickAction.SMART_HOME)
internal fun launcherQuickActions(actions:List<QuickAction>,enabled:Boolean):List<QuickAction> =
    (actions.filter { enabled || it!=QuickAction.DEVICE_CONTROLS }+QuickAction.LAUNCHER_SETUP).distinct()
internal fun launcherSetupEntries(quick:List<QuickAction>,launcherEntry:Boolean):List<QuickAction> =
    launcherSetupActions+(if(launcherEntry) launcherPrimaryActions.filter { it !in quick } else emptyList())

internal fun cycleModeTitle(mode:String?):String?=when(mode) {
    "STANDARD"->"Standard"
    "SURROUND"->"Surround"
    "ADAPTIVE"->"Adaptive"
    "GAME"->"Game Pro"
    else->null
}
/** Verified actions and expected asynchronous Hue scene/fade requests are quiet.
 * Readback mismatches and genuine failures remain visible; no protocol semantics change. */
internal fun ActionResult.needsUserFeedback():Boolean =
    if(action.kind==ActionKind.HUE_TOGGLE && message=="Partial · unavailable lights skipped") false else !success ||
    !(message=="Verified" || message.startsWith("Verified · ") ||
        (action.kind.area==DeviceArea.LIGHTING && (message=="Accepted · scene recall" || message=="Accepted · transition requested")))
internal fun HomeProfile.isSingleModeCycle()=actions.size==1 && actions[0].kind==ActionKind.SOUNDBAR_NEXT_MODE
internal fun shortcutPageCount(count:Int)=maxOf(1,(count+SHORTCUT_PAGE_SIZE-1)/SHORTCUT_PAGE_SIZE)
internal fun pagedMoveNeighbor(index:Int,count:Int,key:Int):Int? {
    if(index !in 0 until count) return null
    val start=(index/SHORTCUT_PAGE_SIZE)*SHORTCUT_PAGE_SIZE
    val local=index-start
    shortcutGridNeighbor(local,minOf(SHORTCUT_PAGE_SIZE,count-start),key)?.let { return start+it }
    return when {
        key==KeyEvent.KEYCODE_DPAD_RIGHT && local%2==1 && start+SHORTCUT_PAGE_SIZE<count ->
            minOf(start+SHORTCUT_PAGE_SIZE+local-1,count-1)
        key==KeyEvent.KEYCODE_DPAD_LEFT && local%2==0 && start>0 ->
            start-SHORTCUT_PAGE_SIZE+local+1
        else -> null
    }
}
internal data class CenterRowSizes(val tile:Int,val action:Int)
/** Fit a uniform row grid to the real viewport, keeping text/icon minima and sensible caps. */
internal fun centerRowSizes(viewport:Int,scale:Float,gridRows:Int,actions:Int,a:ControlCenterAppearance,measuredTileMin:Int=0,measuredActionMin:Int=0):CenterRowSizes {
    fun px(n:Float)=(n*scale+.5f).toInt().coerceAtLeast(1)
    val gap=2*px(3f)
    val divider=if(gridRows>0 && actions>0) px(1f)+2*px(6f) else 0
    val free=(viewport-gap*(gridRows+actions)-divider).coerceAtLeast(0)
    val minTile=maxOf(measuredTileMin,px(34f*a.shortcutIconPercent/100f+a.shortcutIconLabelGap+2*16f*a.shortcutTextPercent/100f*1.25f+2*a.shortcutVerticalPadding))
    val minAction=maxOf(measuredActionMin,px(maxOf(24f*a.listTextPercent/100f,18f*a.listTextPercent/100f*1.25f)+8f))
    val maxTile=maxOf(minTile,px(108f));val maxAction=maxOf(minAction,px(76f))
    fun tile(u:Float)=(u*1.38f+2*(a.shortcutVerticalPadding-4)*scale+.5f).toInt().coerceIn(minTile,maxTile)
    fun row(u:Float)=(u+.5f).toInt().coerceIn(minAction,maxAction)
    if(minTile*gridRows+minAction*actions>free) return CenterRowSizes(minTile,minAction)
    var low=0f;var high=maxOf(maxTile/1.38f,maxAction.toFloat())+1f
    repeat(16) {
        val mid=(low+high)/2f
        if(tile(mid)*gridRows+row(mid)*actions<=free) low=mid else high=mid
    }
    return CenterRowSizes(tile(low),row(low))
}
/** One Control Center with a paged eight-tile grid, fixed quick actions, and nested device pages. */
internal class SmartHomePanel(
    context:Context,private val store:SmartHomeStore,private val close:()->Unit,
    initialPlaybackMode:PanelPlaybackMode=PanelPlaybackMode.UNKNOWN,
    private val launcherEntry:Boolean=false,
    private val screenOffAvailable:()->Boolean={true},
    private val localRoute:(QuickAction)->Boolean={false},
    private val screenState:(Boolean)->Unit
):LinearLayout(context) {
    private enum class Category(val title:String,val icon:Int) {
        SHORTCUTS("Shortcuts",R.drawable.smart_home_star), LIGHTING("Lighting",R.drawable.smart_home_lightbulb),
        TV("TV",R.drawable.smart_home_tv), SOUNDBAR("Soundbar",R.drawable.smart_home_speaker)
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private val palette=colorRoles(ThemeAppearance())
    // Screen/DPI scale is independent of the width setting. Width only adds horizontal space.
    private val visualScale=resources.displayMetrics.let { screenVisualScale(it.widthPixels,it.density) }
    private val contents=LinearLayout(context).apply { orientation=VERTICAL;clipChildren=false;clipToPadding=false }
    private val sectionTitle=Button(context).apply {
        id=View.generateViewId();isAllCaps=false;setTypeface(null,Typeface.BOLD);visualText(22f)
        gravity=Gravity.CENTER;minimumHeight=0;minHeight=0;setPadding(dp(8),dp(3),dp(8),dp(3))
    }
    private val status=TextView(context).apply { visualText(14f);setTextColor(palette.onSurfaceVariant) }
    private val scroll=ScrollView(context).apply { isFillViewport=true;addView(contents) }
    private var rootGridRows:List<LinearLayout> = emptyList()
    private var rootGridArea:LinearLayout?=null
    private var rootGridCount=0
    private var rootActionRows:List<Button> = emptyList()
    private data class MenuRow(val menu:String,val id:String,val view:Button,val icon:Int)
    private data class RowMove(val row:MenuRow,val session:MenuRowMoveSession,
        val title:CharSequence,val titleSize:Float,val titleFocusable:Boolean,
        val titleDescription:CharSequence?,val description:CharSequence?)
    private val menuRows=mutableListOf<MenuRow>()
    private var menuId:String?=null
    private var menuOrderApplied=false
    private var rowMove:RowMove?=null
    private var rowPressed:MenuRow?=null
    private var rowHoldAction:Runnable?=null
    private var rowLongPress=false
    private var shortcutPage=0
    private var lastGridIndex=0
    private var lastDevice:Category?=null
    private var active=Category.SHORTCUTS
    private var disposed=false
    private var busy=false
    
    private var first:View?=null
    private var backPage:(()->Unit)?=null
    private var request=0
    private var fade=0
    private var hueCache:HueInventory?=null
    private var tvCache:TvSnapshot?=null
    private var soundbarCache:SoundbarSnapshot?=null
    private var cycleMode:String?=null
    @Volatile private var modeReadGeneration=0
    private val cycleTiles=mutableListOf<Pair<Button,HomeProfile>>()
    private val hueCoordinator by lazy { HueFadeCoordinator.app(context) }
    private val toggleStatus=HueToggleStatus()
    private val toggleTiles=mutableListOf<Pair<Button,HomeProfile>>()
    private var toggleBridge=""
    private var toggleTargets: Set<String> = emptySet()
    private var toggleReadGeneration=0L
    private var stopHueObservation:(()->Unit)?=null
    private var moveOriginal:List<HomeProfile>?=null
    private var moveDraft:MutableList<HomeProfile>?=null
    private var movingIndex:Int?=null
    private var moveOriginalIndex:Int?=null
    private var centerHeld=false
    private var moveStartedByHold=false
    private var holdAction:Runnable?=null
    private val cfg get()=store.read()
    // Smart Home has a stable default Luncher palette, independent of adaptive wallpaper/tile colors.
    private val appearance=store.read().appearance
    private val playbackPercent=appearance.brightnessFor(initialPlaybackMode)
    private val directDimPercent=playbackPercent.takeIf {it<100} ?: 100
    private fun rgb(color:Int)=scalePanelRgb(color,directDimPercent)
    private val transparentClip=android.graphics.Path()
    private val accent=appearance.accent
    private val panelColor=appearance.panel
    private val rowColor=appearance.surface
    
    private fun mix(a:Int,b:Int,f:Float)=Color.argb(255,(Color.red(a)*(1-f)+Color.red(b)*f).toInt(),
        (Color.green(a)*(1-f)+Color.green(b)*f).toInt(),(Color.blue(a)*(1-f)+Color.blue(b)*f).toInt())
    private val focusTop=mix(rowColor,accent,.24f)
    private val focusBottom=mix(rowColor,accent,.12f)
    private val rowText=appearance.textColor ?: adaptiveForeground(rowColor)
    private val focusText=appearance.textColor ?: adaptiveForeground(focusTop)
    private fun opacityColor(color:Int,percent:Int)=uiColorOpacity(color,percent)
    private fun textRgb(color:Int)=rgb(appearance.textPaint(color))
    private fun iconRgb(profile:HomeProfile,color:Int)=rgb(profile.iconPaint(color))
    private fun surfaceDrawable()=rounded(opacityColor(mix(rowColor,0xff10151b.toInt(),.25f),appearance.surfaceOpacity),top=opacityColor(rowColor,appearance.surfaceOpacity))
    private fun focusDrawable():android.graphics.drawable.Drawable {
        val a=appearance.focusOpacity
        val layer=rounded(opacityColor(focusBottom,a),stroke=appearance.framePaint(false),top=opacityColor(focusTop,a))
        return if(a==100) layer else LayerDrawable(arrayOf(surfaceDrawable(),layer))
    }
    private fun movingDrawable(focused:Boolean):android.graphics.drawable.Drawable {
        val layer=rounded(appearance.movingFillPaint(),stroke=if(focused) appearance.framePaint(true) else null)
        return if(appearance.movingItemOpacity==100) layer else LayerDrawable(arrayOf(surfaceDrawable(),layer))
    }
    private fun rounded(color:Int,radius:Int=appearance.radius,stroke:Int?=null,top:Int=color)=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(rgb(top),rgb(color))).apply {
        cornerRadius=radius*resources.displayMetrics.density;if(stroke!=null) setStroke(dp(1),rgb(stroke))
    }
    private fun decorate(button:Button,icon:Int,tab:Boolean=false,tile:Boolean=false,moving:Boolean=false,profile:HomeProfile?=null) {
        val movingEffective=mix(rowColor,appearance.movingItemColor,appearance.movingItemOpacity/100f)
        val movingText=appearance.textColor ?: adaptiveForeground(movingEffective)
        val colors=if(moving) intArrayOf(movingText,movingText)
            else intArrayOf(if(appearance.focusOpacity<35) rowText else focusText,rowText)
        button.setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),intArrayOf()),
            intArrayOf(textRgb(colors[0]),textRgb(colors[1]))))
        button.backgroundTintList=null
        button.background=StateListDrawable().apply {
            if(moving) {
                addState(intArrayOf(android.R.attr.state_focused),movingDrawable(true))
                addState(intArrayOf(),movingDrawable(false))
            } else {
                addState(intArrayOf(android.R.attr.state_focused),focusDrawable())
                addState(intArrayOf(),surfaceDrawable())
            }
        }
        button.stateListAnimator=null;button.elevation=if(appearance.surfaceOpacity==0 && !moving) 0f else dp(2).toFloat()
        if(appearance.surfaceOpacity<35 && !moving) button.setShadowLayer(dp(2).toFloat(),0f,0f,textRgb(if(Color.red(rowText)>128) Color.BLACK else Color.WHITE))
        else button.setShadowLayer(0f,0f,0f,Color.TRANSPARENT)
        val size=px(if(tile) 34f*appearance.shortcutIconPercent/100f else if(tab)26f else 24f*appearance.listTextPercent/100f)
        val toggle=profile?.singleHueToggleTarget()?.let(toggleStatus::state)
        val custom=if(toggle!=null) toggleDrawable(toggle,size,checkNotNull(profile)) else profile?.let { MaterialIconCatalog.drawable(context,it.materialIcon,iconRgb(it,it.iconColor ?: profileColor(it.icon))) }
        val graphic=(custom ?: (if(icon!=0) context.getDrawable(icon)?.mutate() else null))?.apply {
            setBounds(0,0,size,size)
            if(custom==null) setTint(profile?.let { iconRgb(it,it.iconColor ?: profileColor(it.icon)) } ?: rgb(adaptiveForeground(rowColor)))
        }
        if(tab || tile) {
            button.setCompoundDrawables(null,graphic,null,null);button.compoundDrawablePadding=dp(if(tile)appearance.shortcutIconLabelGap else 0)
            button.gravity=Gravity.CENTER;button.includeFontPadding=false
            button.visualText(if(tile) 16f*appearance.shortcutTextPercent/100f else 13f)
        } else {
            button.setCompoundDrawablesRelative(graphic,null,null,null);button.compoundDrawablePadding=dp(12)
            button.gravity=Gravity.START or Gravity.CENTER_VERTICAL;button.includeFontPadding=false
            button.visualText(18f*appearance.listTextPercent/100f)
            button.setPadding(dp(12),dp(4),dp(12),dp(4));button.minHeight=dp(38)
        }
        button.minimumHeight=0
    }
    init {
        orientation=VERTICAL;setPadding(dp(7),dp(7),dp(7),dp(7))
        val border=appearance.borderPaint()
        val fill=opacityColor(panelColor,appearance.opacity)
        val top=opacityColor(mix(panelColor,0xff4b5c69.toInt(),.17f),appearance.opacity)
        val normal=rounded(fill,stroke=border,top=top)
        background=if(appearance.rightEdgeOpacity==100) normal else {
            val rightBorder=appearance.rightBorderPaint()
            val plain=rounded(fill,top=top)
            val right=if(rightBorder ushr 24==0) plain else rounded(fill,stroke=rightBorder,top=top)
            PanelEdgeDrawable(normal,right,plain,appearance.radius*resources.displayMetrics.density,dp(1))
        }
        // A fully transparent background must not provide the hardware outline for its children.
        // At zero opacity use the same geometric round-rect clip directly instead.
        clipToOutline=appearance.opacity!=0;isFocusable=false
        status.setTextColor(textRgb(appearance.textColor ?: adaptiveForeground(panelColor)))
        decorate(sectionTitle,0)
        sectionTitle.setCompoundDrawables(null,null,null,null)
        sectionTitle.gravity=Gravity.CENTER;sectionTitle.visualText(23f)
        sectionTitle.setOnKeyListener { _,key,event ->
            if(key!=KeyEvent.KEYCODE_DPAD_LEFT && key!=KeyEvent.KEYCODE_DPAD_RIGHT) false
            else if(active!=Category.SHORTCUTS || backPage!=null || moveDraft!=null) false
            else {
                if(event.action==KeyEvent.ACTION_DOWN && !busy) {
                    val next=shortcutPage+(if(key==KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                    if(next in 0 until shortcutPageCount(cfg.profiles.size)) {
                        shortcutPage=next;shortcuts(headerFocus=true)
                    }
                }
                true
            }
        }
        addView(sectionTitle,LayoutParams(-1,dp(54)).apply { bottomMargin=dp(3) })
        addView(separator().apply { tag="control_center_header_separator" },separatorParams())
        addView(status,LayoutParams(-1,-2));status.visibility=View.GONE
        addView(scroll,LayoutParams(-1,0,1f))
        scroll.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_-> resizeRootRows() }
        shortcuts()
        applyPlaybackBoost()
        refreshCycleModeOnOpen()
        refreshHueToggleStatus()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        if(appearance.opacity==0) {
            transparentClip.reset()
            val radius=appearance.radius*resources.displayMetrics.density
            transparentClip.addRoundRect(0f,0f,w.toFloat(),h.toFloat(),radius,radius,android.graphics.Path.Direction.CW)
        }
    }
    override fun dispatchDraw(canvas:android.graphics.Canvas) {
        if(appearance.opacity!=0) {super.dispatchDraw(canvas);return}
        val saved=canvas.save()
        try {canvas.clipPath(transparentClip);super.dispatchDraw(canvas)}
        finally {canvas.restoreToCount(saved)}
    }
    private fun applyPlaybackBoost() {
        // Linear dimming was applied to the existing paint colors before layout. Keep the
        // whole-panel filter only for >100%: saturating after blend differs from pre-saturation.
        val percent=playbackPercent
        if(percent<=100) {
            if(layerType!=View.LAYER_TYPE_NONE) setLayerType(View.LAYER_TYPE_NONE,null)
            return
        }
        val paint=android.graphics.Paint().apply {
            colorFilter=android.graphics.ColorMatrixColorFilter(brightnessMatrix(percent))
        }
        setLayerType(View.LAYER_TYPE_HARDWARE,paint)
        invalidate()
    }
    private fun px(n:Float)=(n*visualScale+.5f).toInt().coerceAtLeast(1)
    private fun dp(n:Int)=if(n==0) 0 else px(n.toFloat())
    private fun separator()=View(context).apply { setBackgroundColor(rgb(appearance.separatorPaint())) }
    private fun separatorParams()=LayoutParams(-1,dp(1)).apply {
        topMargin=dp(6);bottomMargin=dp(6);marginStart=dp(5);marginEnd=dp(5)
    }
    private fun rowSizes(gridRows:Int,actions:Int,measure:Boolean=false):CenterRowSizes {
        val available=scroll.height.takeIf { it>0 } ?: (resources.displayMetrics.heightPixels-dp(95)).coerceAtLeast(1)
        // Actual wrapping can be much taller at 200%, especially for a narrow panel.
        // Preserve the selected text size and let the existing ScrollView expose all rows.
        fun textHeight(view:Button):Int {
            val w=view.width-view.compoundPaddingLeft-view.compoundPaddingRight
            if(w<=0) return 0
            return android.text.StaticLayout.Builder.obtain(view.text,0,view.text.length,view.paint,w)
                .setIncludePad(view.includeFontPadding).build().height
        }
        val tileMin=if(measure) rootGridRows.flatMap { row ->
            (0 until row.childCount).mapNotNull { row.getChildAt(it) as? Button }
        }.maxOfOrNull { tile ->
            textHeight(tile)+(tile.compoundDrawables[1]?.bounds?.height() ?: 0)+tile.compoundDrawablePadding+2*dp(appearance.shortcutVerticalPadding)
        } ?: 0 else 0
        val actionMin=if(measure) rootActionRows.maxOfOrNull { b ->
            maxOf(textHeight(b),b.compoundDrawablesRelative[0]?.bounds?.height() ?: 0)+b.paddingTop+b.paddingBottom
        } ?: 0 else 0
        return centerRowSizes(available,visualScale,gridRows,actions,appearance,tileMin,actionMin)
    }
    private fun resizeRootRows() {
        if(active!=Category.SHORTCUTS || backPage!=null || scroll.height<=0) return
        val m=rowSizes(rootGridCount,rootActionRows.size,measure=true)
        fun update(view:View,height:Int) { if(view.layoutParams.height!=height) view.layoutParams=view.layoutParams.apply { this.height=height } }
        rootGridArea?.let { update(it,rootGridCount*(m.tile+2*dp(3))) }
        rootGridRows.forEach { update(it,m.tile) };rootActionRows.forEach { update(it,m.action) }
    }
    private fun TextView.visualText(size:Float) { setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,size*visualScale) }
    private fun label(text:String) { contents.addView(TextView(context).apply { this.text=text;visualText(16f);setTextColor(textRgb(appearance.textColor ?: adaptiveForeground(panelColor)));setPadding(0,dp(5),0,dp(5)) }) }
    private fun button(text:String,icon:Int=R.drawable.smart_home_tune,orderId:String?=null,
                       section:String?=null,action:()->Unit):Button=Button(context).apply {
        this.text=text;isAllCaps=false;isFocusable=true;id=View.generateViewId()
        setOnClickListener { if(!busy && rowMove==null) action() }
        decorate(this,icon,false)
        contents.addView(this,LayoutParams(-1,-2).apply { topMargin=dp(4) })
        if(first==null) first=this
        val key=menuId?.let { if(section==null) it else "$it/$section" }
        if(key!=null && orderId!=null) {
            val row=MenuRow(key,orderId,this,icon)
            menuRows.add(row)
            setOnKeyListener { _,_,event -> handleMenuRowKey(row,event) }
            setOnLongClickListener { if(!busy && moveDraft==null) beginRowMove(row,false);true }
        }
    }
    private fun menuGroup(key:String,enabledOnly:Boolean=false)=menuRows.filter {
        it.menu==key && (!enabledOnly || (it.view.isEnabled && it.view.isFocusable))
    }.sortedBy {contents.indexOfChild(it.view)}
    /** Replace only registered row slots. Headings, sliders and disabled rows keep their place. */
    private fun arrangeRows(key:String,ids:List<String>) {
        val existing=menuGroup(key).filter { it.id in ids }
        if(existing.size<2 || existing.map {it.id}==ids || ids.toSet()!=existing.map {it.id}.toSet()) return
        val slots=existing.map {contents.indexOfChild(it.view)}
        val byId=existing.associateBy {it.id}
        val params=existing.associate {it.id to it.view.layoutParams}
        val focused=findFocus()
        for(slot in slots.asReversed()) contents.removeViewAt(slot)
        for((i,id) in ids.withIndex()) contents.addView(checkNotNull(byId[id]).view,slots[i],checkNotNull(params[id]))
        if(first!=null && menuRows.any {it.view===first})
            first=menuRows.map {it.view}.filter {it.isFocusable && it.isEnabled}.minByOrNull {contents.indexOfChild(it)}
        if(key==ROOT_ROW_ORDER) rootActionRows=rootActionRows.sortedBy {contents.indexOfChild(it)}
        if(focused?.isFocusable==true && focused.isEnabled) focused.requestFocus()
    }
    private fun applySavedRowOrder() {
        if(menuOrderApplied || rowMove!=null) return
        menuOrderApplied=true
        if(menuRows.isEmpty() || menuId==ROOT_ROW_ORDER) return
        val orders=cfg.menuOrders
        for(key in menuRows.map {it.menu}.distinct()) {
            val current=menuGroup(key).map {it.id}
            arrangeRows(key,MenuOrder.resolve(current,orders[key].orEmpty()))
        }
    }
    private fun cancelRowHold() {
        rowHoldAction?.let(main::removeCallbacks);rowHoldAction=null;rowPressed=null;rowLongPress=false
    }
    private fun handleMenuRowKey(row:MenuRow,event:KeyEvent):Boolean {
        if(event.keyCode!=KeyEvent.KEYCODE_DPAD_CENTER && event.keyCode!=KeyEvent.KEYCODE_ENTER && event.keyCode!=KeyEvent.KEYCODE_NUMPAD_ENTER) return false
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
            cancelRowHold()
            if(!busy && moveDraft==null && rowMove==null) {
                rowPressed=row
                val pending=Runnable {
                    if(rowPressed===row && row.view.hasFocus() && !disposed && !busy && moveDraft==null && rowMove==null) {
                        rowLongPress=true;beginRowMove(row,true)
                    }
                }
                rowHoldAction=pending;main.postDelayed(pending,ViewConfiguration.getLongPressTimeout().toLong())
            }
        } else if(event.action==KeyEvent.ACTION_DOWN && rowPressed===row && !rowLongPress &&
            (event.isLongPress || event.eventTime-event.downTime>=ViewConfiguration.getLongPressTimeout())) {
            rowLongPress=true;rowHoldAction?.let(main::removeCallbacks);rowHoldAction=null
            beginRowMove(row,true)
        } else if(event.action==KeyEvent.ACTION_UP) {
            val click=rowPressed===row && !rowLongPress && !event.isCanceled &&
                event.eventTime-event.downTime<ViewConfiguration.getLongPressTimeout()
            cancelRowHold()
            if(click && !busy && rowMove==null && moveDraft==null) row.view.performClick()
        }
        return true
    }
    private fun beginRowMove(row:MenuRow,initialUp:Boolean) {
        if(busy || moveDraft!=null || rowMove!=null || !row.view.isEnabled || !row.view.isFocusable) return
        val ids=menuGroup(row.menu,true).map {it.id}
        if(ids.size<2 || row.id !in ids || ids.distinct().size!=ids.size) return
        rowMove=RowMove(row,MenuRowMoveSession(row.id,ids,initialUp),sectionTitle.text,sectionTitle.textSize,
            sectionTitle.isFocusable,sectionTitle.contentDescription,row.view.contentDescription)
        sectionTitle.text="Moving · OK save · Back cancel";sectionTitle.contentDescription=sectionTitle.text;sectionTitle.visualText(16f);sectionTitle.isFocusable=false
        decorate(row.view,row.icon,moving=true)
        row.view.contentDescription=(row.view.text.toString()+", moving")
        row.view.isActivated=true;row.view.requestFocus()
    }
    private fun moveRow(delta:Int) {
        val moving=rowMove ?: return
        if(!moving.session.shift(delta)) return
        arrangeRows(moving.row.menu,moving.session.draft)
        moving.row.view.requestFocus()
    }
    private fun restoreRowMove(moving:RowMove) {
        rowMove=null;cancelRowHold()
        sectionTitle.text=moving.title;sectionTitle.contentDescription=moving.titleDescription
        sectionTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,moving.titleSize)
        sectionTitle.isFocusable=moving.titleFocusable
        decorate(moving.row.view,moving.row.icon)
        moving.row.view.contentDescription=moving.description;moving.row.view.isActivated=false
        moving.row.view.requestFocus()
    }
    private fun cancelRowMove() {
        val moving=rowMove ?: return
        arrangeRows(moving.row.menu,moving.session.cancel());restoreRowMove(moving)
    }
    private fun commitRowMove() {
        val moving=rowMove ?: return
        val result=runCatching {
            if(moving.session.original!=moving.session.draft) store.edit { latest ->
                if(moving.row.menu==ROOT_ROW_ORDER) {
                    val old=latest.quickActions.map {it.name}
                    val reordered=MenuOrder.mergeVisible(old,moving.session.original,moving.session.draft)
                    val orders=if(launcherEntry && QuickAction.LAUNCHER_SETUP.name !in old) {
                        MenuOrder.save(latest.menuOrders,MenuOrder.ROOT_REQUIRED_SETUP,moving.session.draft).also {
                            check(it[MenuOrder.ROOT_REQUIRED_SETUP]==moving.session.draft) { "Menu order capacity" }
                        }
                    } else latest.menuOrders
                    latest.copy(quickActions=reordered.map {QuickAction.valueOf(it)},menuOrders=orders)
                } else {
                    val old=(latest.menuOrders[moving.row.menu].orEmpty()+moving.session.original).distinct()
                    val merged=MenuOrder.mergeVisible(old,moving.session.original,moving.session.draft)
                    val saved=MenuOrder.save(latest.menuOrders,moving.row.menu,merged)
                    check(saved[moving.row.menu]==merged) { "Menu order capacity" }
                    latest.copy(menuOrders=saved)
                }
            }
            Unit
        }
        if(result.isFailure) {
            cancelRowMove();message("Menu order could not be saved. Try again.");return
        }
        restoreRowMove(moving)
        if(moving.row.menu==ROOT_ROW_ORDER) shortcuts(focusAction=QuickAction.valueOf(moving.row.id))
    }
    private fun dispatchRowMove(event:KeyEvent):Boolean {
        val moving=rowMove ?: return false
        when(event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN -> if(event.action==KeyEvent.ACTION_DOWN)
                moveRow(if(event.keyCode==KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> Unit
            KeyEvent.KEYCODE_BACK -> if(event.action==KeyEvent.ACTION_UP) cancelRowMove()
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if(event.action==KeyEvent.ACTION_DOWN) moving.session.centerDown(event.repeatCount)
                else if(event.action==KeyEvent.ACTION_UP) {
                    cancelRowHold()
                    if(moving.session.centerUp(event.isCanceled)) commitRowMove()
                }
            }
            else -> Unit
        }
        return true
    }
    private fun message(text:String) { status.text=text;status.visibility=if(text.isBlank()) View.GONE else View.VISIBLE }
    private fun page(title:String,back:(()->Unit)?,orderMenu:String?=null) {
        if(rowMove!=null) sectionTitle.visualText(23f)
        rowMove=null;cancelRowHold();menuRows.clear();menuId=orderMenu;menuOrderApplied=false
        rootGridRows=emptyList();rootGridArea=null;rootGridCount=0;rootActionRows=emptyList();cycleTiles.clear();toggleTiles.clear()
        contents.removeAllViews();contents.gravity=Gravity.TOP;first=null;backPage=back
        sectionTitle.text=title;sectionTitle.contentDescription=null;sectionTitle.isFocusable=false;sectionTitle.nextFocusDownId=View.NO_ID
        message("");scroll.scrollTo(0,0)
    }
    private fun openDevice(category:Category) {
        lastDevice=category;active=category
        when(category) {
            Category.LIGHTING->lighting(true)
            Category.TV->television(true)
            Category.SOUNDBAR->soundbar(true)
            else->shortcuts()
        }
    }
    private fun showSelected() {
        when(active) { Category.SHORTCUTS->shortcuts();Category.LIGHTING->lighting(true);Category.TV->television(true);Category.SOUNDBAR->soundbar(true) }
    }
    fun requestFirstFocus() { applySavedRowOrder();post {
        if(!disposed) (first ?: sectionTitle.takeIf { it.isFocusable })?.requestFocus()
    } }
    private fun <T>task(work:()->T,showWorking:Boolean=true,done:(T)->Unit) {
        if(disposed || busy) return
        busy=true;val id=++request;if(showWorking) message("Working…")
        worker.execute {
            val r=runCatching(work)
            main.post {
                if(disposed || id!=request) return@post
                busy=false
                r.onSuccess(done).onFailure { message("Local device unavailable; check its connection.") }
            }
        }
    }
    private fun focusOn(view:View?) {
        applySavedRowOrder()
        if(view==null) requestFirstFocus() else post { if(!disposed && view.isAttachedToWindow) view.requestFocus() }
    }
    private fun actionIcon(a:QuickAction):Int=when(a) {
        QuickAction.SYSTEM_SETTINGS->R.drawable.smart_home_tune
        QuickAction.DEVICE_STATUS->R.drawable.smart_home_info
        QuickAction.RESTART_SHIELD->R.drawable.settings_restart
        QuickAction.FIND_REMOTE->R.drawable.settings_remote
        QuickAction.DEVICE_CONTROLS->R.drawable.smart_home_tv
        QuickAction.APPEARANCE->R.drawable.smart_home_palette
        QuickAction.HIDE_APPS->UiR.drawable.icon_eye_off
        QuickAction.FOLDERS,QuickAction.LAYOUTS->UiR.drawable.icon_folder
        QuickAction.GRAPHICS->UiR.drawable.icon_image
        QuickAction.SMART_HOME->R.drawable.smart_home_lightbulb
        else->R.drawable.smart_home_tune
    }
    private fun actionAvailable(a:QuickAction)=a.availableOn(android.os.Build.MANUFACTURER)
    private fun openQuickAction(a:QuickAction) {
        if(!actionAvailable(a)) return
        if(localRoute(a)) return
        when(a) {
            QuickAction.DEVICE_CONTROLS->deviceControls()
            QuickAction.LAUNCHER_SETUP->launcherSetup()
            QuickAction.FIND_REMOTE->{
                if(!SettingsActivity.launchRemoteLocator(context)) message("Remote finder is unavailable.")
                // Keep this overlay and its current focus. Do not open ordinary Launcher Settings.
            }
            else->{
                val intent=when(a) {
                    QuickAction.SYSTEM_SETTINGS->Intent(android.provider.Settings.ACTION_SETTINGS)
                    QuickAction.DEVICE_STATUS->Intent(context,DeviceStatusActivity::class.java)
                    QuickAction.APPEARANCE->Intent(context,AppearanceActivity::class.java)
                    QuickAction.HIDE_APPS->Intent(context,HideAppsActivity::class.java)
                    QuickAction.SMART_HOME->Intent(context,SmartHomeSettingsActivity::class.java)
                    else->SettingsActivity.controlCenterIntent(context,a.name)
                }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent);close() }.onFailure { message("This action is unavailable.") }
            }
        }
    }
    private fun deviceControls() {
        active=Category.SHORTCUTS;page("Device controls",{ shortcuts(focusAction=QuickAction.DEVICE_CONTROLS) },"device-controls")
        val rows=listOf(
            Category.TV to button("TV",R.drawable.smart_home_tv,"tv") { openDevice(Category.TV) },
            Category.LIGHTING to button("Lighting",R.drawable.smart_home_lightbulb,"lighting") { openDevice(Category.LIGHTING) },
            Category.SOUNDBAR to button("Soundbar",R.drawable.smart_home_speaker,"soundbar") { openDevice(Category.SOUNDBAR) }
        )
        focusOn(rows.firstOrNull { it.first==lastDevice }?.second)
    }
    private fun launcherSetup() {
        active=Category.SHORTCUTS;page("Launcher setup",{ shortcuts(focusAction=QuickAction.LAUNCHER_SETUP) },"launcher-setup")
        for(a in launcherSetupEntries(cfg.quickActions,launcherEntry).filter(::actionAvailable))
            button(a.title,actionIcon(a),a.name) { openQuickAction(a) }
        requestFirstFocus()
    }
    private fun toggleDrawable(state:HueToggleState,size:Int,profile:HomeProfile):android.graphics.drawable.Drawable? =
        (MaterialIconCatalog.drawable(context,profile.materialIcon,iconRgb(profile,state.colorFor(profile)))
            ?: context.getDrawable(profile.icon.drawable)?.mutate()?.apply { setTint(iconRgb(profile,state.colorFor(profile))) })
            ?.apply { setBounds(0,0,size,size) }
    private fun updateToggleTile(tile:Button,profile:HomeProfile) {
        val target=profile.singleHueToggleTarget() ?: return
        val state=toggleStatus.state(target)
        val size=px(34f*appearance.shortcutIconPercent/100f)
        tile.setCompoundDrawables(null,toggleDrawable(state,size,profile),null,null)
        tile.contentDescription=profile.name+" · "+state.description+(if(tile.isActivated) ", moving" else "")
    }
    private fun updateToggleTiles() {
        for((tile,profile) in toggleTiles) updateToggleTile(tile,profile)
    }
    private fun refreshHueToggleStatus() {
        val config=cfg
        val targets=if(launcherEntry && !config.enabled) emptySet() else config.profiles.mapNotNull { it.singleHueToggleTarget() }.toSet()
        if(targets!=toggleTargets || config.huePin!=toggleBridge) {
            toggleTargets=targets;toggleBridge=config.huePin
            toggleStatus.reset(toggleBridge,toggleTargets)
            updateToggleTiles()
        }
        if(targets.isEmpty() || config.hueEndpoint()==null) {
            stopHueObservation?.invoke();stopHueObservation=null
            toggleReadGeneration++
            toggleStatus.reset(toggleBridge,toggleTargets);updateToggleTiles()
            return
        }
        if(stopHueObservation==null) stopHueObservation=hueCoordinator.observeCompletion { observation ->
            main.post {
                if(!disposed && observation.bridge==toggleBridge && observation.revision==hueCoordinator.latestRevision()) {
                    // A newer command or read invalidates an older delayed OFF event.
                    val needsRead=toggleStatus.completed(observation)
                    if(needsRead!=null) {
                        updateToggleTiles()
                        if(needsRead) refreshHueToggleStatus()
                    }
                }
            }
        }
        val epoch=++toggleReadGeneration
        worker.execute {
            val snapshot=runCatching { HueClient(fadeCoordinator=hueCoordinator).toggleStatus(config,targets) }
                .getOrElse { HueToggleSnapshot(config.huePin,hueCoordinator.latestRevision(),emptyMap(),emptyMap()) }
            main.post {
                if(!disposed && epoch==toggleReadGeneration) {
                    if(snapshot.revision==hueCoordinator.latestRevision()) {
                        if(toggleStatus.apply(snapshot)) updateToggleTiles()
                    } else refreshHueToggleStatus() // a completion overtook this one-shot read
                }
            }
        }
    }
    private fun labelFor(profile:HomeProfile)=if(profile.isSingleModeCycle()) cycleModeTitle(cycleMode) ?: profile.name else profile.name
    private fun updateCycleTiles() {
        for((tile,profile) in cycleTiles) if(tile.isAttachedToWindow) {
            tile.text=labelFor(profile)
            tile.contentDescription=labelFor(profile)+" · Next sound mode"+(if(tile.isActivated) ", moving" else "")
        }
    }
    private fun refreshCycleModeOnOpen() {
        val config=cfg
        if((launcherEntry && !config.enabled) || config.soundbarEndpoint()==null || config.profiles.none { it.isSingleModeCycle() }) return
        val epoch=++modeReadGeneration
        worker.execute {
            val mode=runCatching { SoundbarClient().currentMode(config) }.getOrNull()
            main.post {
                if(!disposed && epoch==modeReadGeneration) { cycleMode=mode;updateCycleTiles() }
            }
        }
    }
    private fun shortcuts(focusIndex:Int?=null,headerFocus:Boolean=false,focusAction:QuickAction?=null) {
        active=Category.SHORTCUTS
        val config=cfg;val profiles=if(launcherEntry && !config.enabled) emptyList() else moveDraft ?: config.profiles
        val pageCount=shortcutPageCount(profiles.size)
        shortcutPage=(focusIndex?.div(SHORTCUT_PAGE_SIZE) ?: shortcutPage).coerceIn(0,pageCount-1)
        val start=shortcutPage*SHORTCUT_PAGE_SIZE
        val shown=profiles.drop(start).take(SHORTCUT_PAGE_SIZE)
        val quick=if(launcherEntry && QuickAction.LAUNCHER_SETUP !in config.quickActions) {
            MenuOrder.placeRequired(launcherQuickActions(config.quickActions,config.enabled)
                .filter {it!=QuickAction.LAUNCHER_SETUP}.map {it.name},QuickAction.LAUNCHER_SETUP.name,
                config.menuOrders[MenuOrder.ROOT_REQUIRED_SETUP].orEmpty()).map {QuickAction.valueOf(it)}
        } else if(launcherEntry) launcherQuickActions(config.quickActions,config.enabled) else config.quickActions
        val title=if(pageCount>1) {
            (if(shortcutPage>0) "‹  " else "    ")+"Control Center"+(if(shortcutPage+1<pageCount) "  ›" else "    ")
        } else "Control Center"
        page(title,null,ROOT_ROW_ORDER);sectionTitle.isFocusable=pageCount>1 && moveDraft==null
        sectionTitle.contentDescription=if(pageCount>1) "Control Center, page ${shortcutPage+1} of $pageCount" else "Control Center"
        if(moveDraft!=null) {
            sectionTitle.text="Moving · OK save · Back cancel";sectionTitle.visualText(16f)
        } else sectionTitle.visualText(23f)
        contents.gravity=Gravity.CENTER_VERTICAL
        val gridRows=minOf(4,(profiles.size+1)/2)
        val sizes=rowSizes(gridRows,quick.size)
        val gridViews=mutableListOf<LinearLayout>()
        val tiles=mutableListOf<Button>()
        val gridArea=LinearLayout(context).apply { orientation=VERTICAL;gravity=Gravity.TOP;clipChildren=false;clipToPadding=false }
        if(gridRows>0) contents.addView(gridArea,LayoutParams(-1,gridRows*(sizes.tile+2*dp(3))))
        for(rowIndex in 0 until (shown.size+1)/2) {
            val rowProfiles=shown.drop(rowIndex*2).take(2)
            val row=LinearLayout(context).apply { orientation=HORIZONTAL;weightSum=2f;clipChildren=false;clipToPadding=false }
            gridViews.add(row)
            gridArea.addView(row,LayoutParams(-1,sizes.tile).apply { topMargin=dp(3);bottomMargin=dp(3) })
            for((column,profile) in rowProfiles.withIndex()) {
                val index=start+rowIndex*2+column
                val tile=CenteredShortcutButton(context,dp(appearance.shortcutIconLabelGap)).apply {
                    text=labelFor(profile);contentDescription=labelFor(profile)+(if(profile.isSingleModeCycle()) " · Next sound mode" else "");isAllCaps=false;isFocusable=true
                    id=View.generateViewId();minWidth=0;minimumWidth=0;setPadding(dp(4),dp(4),dp(4),dp(4))
                    maxLines=Int.MAX_VALUE;ellipsize=null
                    decorate(this,profile.icon.drawable,tile=true,moving=movingIndex==index,profile=profile)
                    isActivated=movingIndex==index
                    if(movingIndex==index) contentDescription=labelFor(profile)+", moving"
                    if(profile.isSingleModeCycle()) cycleTiles.add(this to profile)
                    if(profile.singleHueToggleTarget()!=null) {
                        toggleTiles.add(this to profile)
                        updateToggleTile(this,profile)
                    }
                    setOnClickListener {
                        if(!busy && moveDraft==null) runNow(profile.actions,{ shortcuts(index) },keepToggleTile=profile.singleHueToggleTarget()!=null)
                        else if(!busy && movingIndex==index) commitMove()
                    }
                    setOnLongClickListener { if(!busy && moveDraft==null) { beginMove(index,profile);true } else false }
                }
                tiles.add(tile);row.addView(tile,LayoutParams(0,-1,1f).apply { marginStart=dp(2);marginEnd=dp(2) })
            }
        }
        if(gridRows>0 && quick.isNotEmpty()) contents.addView(separator().apply { tag="control_center_quick_separator" },separatorParams())
        val lower=quick.map { action ->
            button(action.title,actionIcon(action),action.name) { if(moveDraft==null) openQuickAction(action) }.apply {
                layoutParams=LayoutParams(-1,sizes.action).apply { topMargin=dp(3);bottomMargin=dp(3) }
                isFocusable=moveDraft==null && actionAvailable(action)
                isEnabled=actionAvailable(action)
            }
        }
        rootGridRows=gridViews;rootGridArea=gridArea.takeIf { gridRows>0 };rootGridCount=gridRows;rootActionRows=lower
        fun availableLower()=rootActionRows.filter { it.isFocusable }
        first=tiles.firstOrNull() ?: availableLower().firstOrNull()
        sectionTitle.nextFocusDownId=first?.id ?: View.NO_ID
        for((local,tile) in tiles.withIndex()) {
            val index=start+local;val expected=profiles[index]
            fun targetFor(key:Int):View? {
                val target=shortcutGridNeighbor(local,tiles.size,key)?.let { tiles[it] }
                return target ?: when(key) {
                    KeyEvent.KEYCODE_DPAD_UP->if(local<2 && sectionTitle.isFocusable) sectionTitle else null
                    KeyEvent.KEYCODE_DPAD_DOWN->availableLower().firstOrNull()
                    else->null
                }
            }
            tile.nextFocusUpId=targetFor(KeyEvent.KEYCODE_DPAD_UP)?.id ?: tile.id
            tile.nextFocusDownId=targetFor(KeyEvent.KEYCODE_DPAD_DOWN)?.id ?: tile.id
            tile.nextFocusLeftId=targetFor(KeyEvent.KEYCODE_DPAD_LEFT)?.id ?: tile.id
            tile.nextFocusRightId=targetFor(KeyEvent.KEYCODE_DPAD_RIGHT)?.id ?: tile.id
            tile.setOnFocusChangeListener { _,focused-> if(focused) lastGridIndex=local }
            tile.setOnKeyListener { _,key,event ->
                when(key) {
                    KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if(event.action==KeyEvent.ACTION_DOWN) {
                            if(moveDraft!=null) moveShortcut(key) else targetFor(key)?.requestFocus()
                        };true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
                            centerHeld=true;moveStartedByHold=false;cancelHold()
                            if(moveDraft==null && !busy) {
                                val pending=Runnable {
                                    if(centerHeld && tile.hasFocus() && !disposed && !busy && moveDraft==null) {
                                        moveStartedByHold=true;beginMove(index,expected)
                                    }
                                }
                                holdAction=pending;main.postDelayed(pending,ViewConfiguration.getLongPressTimeout().toLong())
                            }
                        } else if(event.action==KeyEvent.ACTION_DOWN && centerHeld && moveDraft==null && !busy &&
                            (event.isLongPress || (event.repeatCount>0 && event.eventTime-event.downTime>=ViewConfiguration.getLongPressTimeout()))) {
                            cancelHold();moveStartedByHold=true;beginMove(index,expected)
                        } else if(event.action==KeyEvent.ACTION_UP) {
                            val held=centerHeld;centerHeld=false;cancelHold()
                            if(moveStartedByHold) moveStartedByHold=false
                            else if(held && !event.isCanceled && !busy) {
                                if(moveDraft!=null) commitMove() else tile.performClick()
                            }
                        };true
                    }
                    else -> false
                }
            }
        }
        for((i,row) in availableLower().withIndex()) {
            row.nextFocusDownId=availableLower().getOrNull(i+1)?.id ?: row.id
            row.nextFocusUpId=availableLower().getOrNull(i-1)?.id ?: tiles.lastOrNull()?.id ?: sectionTitle.id
            row.nextFocusLeftId=row.id;row.nextFocusRightId=row.id
            val entry=menuRows.single {it.view===row}
            row.setOnKeyListener { _,key,event ->
                if(handleMenuRowKey(entry,event)) true
                else if(key!=KeyEvent.KEYCODE_DPAD_UP && key!=KeyEvent.KEYCODE_DPAD_DOWN) false
                else {
                    if(event.action==KeyEvent.ACTION_DOWN) {
                        val rows=availableLower();val index=rows.indexOf(row)
                        val next=if(key==KeyEvent.KEYCODE_DPAD_UP) rows.getOrNull(index-1)
                            ?: tiles.getOrNull(lastGridIndex) ?: tiles.lastOrNull() ?: sectionTitle.takeIf { it.isFocusable }
                            else rows.getOrNull(index+1)
                        next?.requestFocus()
                    };true
                }
            }
        }
        if(headerFocus) focusOn(sectionTitle) else focusOn(focusAction?.let { lower.getOrNull(quick.indexOf(it)) } ?: focusIndex?.let { tiles.getOrNull(it-start) })
    }
    private fun cancelHold() { holdAction?.let(main::removeCallbacks);holdAction=null }
    private fun beginMove(index:Int,expected:HomeProfile) {
        val original=cfg.profiles
        if(moveDraft!=null) return
        if(original.getOrNull(index)!=expected) { shortcuts();message("Profiles changed. Select the shortcut again.");return }
        moveOriginal=original;moveDraft=original.toMutableList();movingIndex=index;moveOriginalIndex=index
        shortcuts(index)
    }
    private fun moveShortcut(key:Int) {
        val draft=moveDraft ?: return
        val current=movingIndex ?: return
        val next=pagedMoveNeighbor(current,draft.size,key) ?: return
        java.util.Collections.swap(draft,current,next);movingIndex=next;shortcuts(next)
    }
    private fun clearMove() { moveOriginal=null;moveDraft=null;movingIndex=null;moveOriginalIndex=null }
    private fun cancelMove() {
        val initial=moveOriginalIndex;clearMove();cancelHold();centerHeld=false;moveStartedByHold=false
        shortcuts(initial)
    }
    private fun commitMove() {
        val draft=moveDraft?.toList() ?: return
        val original=moveOriginal ?: return
        val index=movingIndex
        val result=runCatching {
            store.edit { c -> require(c.profiles==original) {"Profiles changed"};c.copy(profiles=draft) }
        }
        clearMove();cancelHold();centerHeld=false;moveStartedByHold=false
        shortcuts(index)
        if(result.isFailure) message("Profiles changed or could not be saved. Try again.")
    }
    private fun lighting(refresh:Boolean=false) {
        page("Lighting",::deviceControls,"lighting")
        val config=cfg
        if(config.hueEndpoint()==null) { label("Connect and pair a Hue bridge in Luncher settings.");requestFirstFocus();return }
        val cached=hueCache
        if(!refresh && cached!=null) { showLights(cached);return }
        task({ HueClient().inventory(config) }) { inventory -> hueCache=inventory;showLights(inventory) }
    }
    private fun showLights(inventory:HueInventory,focusId:String?=null) {
        page("Lighting",::deviceControls,"lighting")
        var restore:View?=null
        fun groupRows(title:String,groups:List<HueTarget>,section:String) {
            if(groups.isEmpty()) return
            label(title)
            for(group in groups) {
                val entry=button(group.name,R.drawable.smart_home_lightbulb,group.id,section) {
                    target(group,inventory,{ showLights(inventory,group.id) })
                }
                if(group.id==focusId) restore=entry
            }
        }
        groupRows("Rooms",inventory.rooms,"rooms")
        groupRows("Zones and groups",inventory.zonesAndGroups,"zones")
        if(inventory.otherLights.isNotEmpty()) {
            val entry=button("Other lights · "+inventory.otherLights.size,R.drawable.smart_home_lightbulb,"other-lights","other") { otherLights(inventory) }
            if(focusId=="other-lights") restore=entry
        }
        if(inventory.rooms.isEmpty() && inventory.zonesAndGroups.isEmpty() && inventory.otherLights.isEmpty())
            label("No controllable lights reported.")
        
        focusOn(restore)
    }
    private fun otherLights(inventory:HueInventory,focusId:String?=null) {
        page("Other lights",{ showLights(inventory,"other-lights") },"lighting-other-lights")
        var restore:View?=null
        for(light in inventory.otherLights) {
            val entry=button(light.name,R.drawable.smart_home_lightbulb,light.id) {
                target(light,inventory,{ otherLights(inventory,light.id) })
            }
            if(light.id==focusId) restore=entry
        }
        focusOn(restore)
    }
    private fun target(t:HueTarget,inventory:HueInventory,back:()->Unit,memberFocus:String?=null) {
        page(t.name,back,"hue-target/"+t.id)
        label(if(t.on) "On" else "Off")
        fun action(kind:ActionKind,value:Int=0,detail:String="",name:String=t.name) =
            HomeAction(kind,t.id,value,fade,detail,name)
        button("On",R.drawable.smart_home_power_settings_new,"on","actions") { run(listOf(action(ActionKind.HUE_ON))) }
        button("Off",R.drawable.smart_home_power_settings_new,"off","actions") { run(listOf(action(ActionKind.HUE_OFF))) }
        button("Toggle",R.drawable.smart_home_power_settings_new,"toggle","actions") { run(listOf(action(ActionKind.HUE_TOGGLE))) }
        if(t.brightness!=null) button("Brightness",R.drawable.smart_home_brightness_6,"brightness","actions") {
            page("Brightness · "+t.name,{ target(t,inventory,back) })
            slider("Brightness",1,254,t.brightness) { run(listOf(action(ActionKind.HUE_BRIGHTNESS,it))) };requestFirstFocus()
        }
        button("Fade · ${fade/10.0} s",R.drawable.smart_home_timer,"fade","actions") {
            page("Fade · "+t.name,{ target(t,inventory,back) })
            slider("Fade (0.1 seconds)",0,100,fade) { fade=it; target(t,inventory,back) };requestFirstFocus()
        }
        if(t.scenes.isNotEmpty()) button("Scenes",R.drawable.smart_home_scene,"scenes","actions") {
            page("Scenes · "+t.name,{ target(t,inventory,back) },"hue-scenes/"+t.id)
            for(scene in t.scenes) button(scene.name,R.drawable.smart_home_scene,scene.id) { run(listOf(action(ActionKind.HUE_SCENE,detail=scene.id,name=scene.name))) }
            requestFirstFocus()
        }
        var restore:View?=null
        val members=inventory.members(t)
        if(members.isNotEmpty()) {
            label("Lamps")
            for(light in members) {
                val entry=button(light.name,R.drawable.smart_home_lightbulb,light.id,"lamps") {
                    target(light,inventory,{ target(t,inventory,back,light.id) })
                }
                if(light.id==memberFocus) restore=entry
            }
        }
        focusOn(restore)
    }
    private fun slider(title:String,min:Int,max:Int,current:Int,step:Int=1,apply:(Int)->Unit) {
        val value=TextView(context).apply { text="$title: $current";setTextColor(textRgb(appearance.textColor ?: adaptiveForeground(panelColor))) }
        contents.addView(value)
        val seek=SeekBar(context).apply {
            this.max=(max-min)/step;progress=((current-min)/step).coerceIn(0,this.max);keyProgressIncrement=if(this.max>100) 10 else 1
            isFocusable=true;contentDescription=title
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) { value.text="$title: ${p*step+min}" }
                override fun onStartTrackingTouch(bar:SeekBar)=Unit
                override fun onStopTrackingTouch(bar:SeekBar)=Unit
            })
        }
        if(directDimPercent<100) seek.setLayerType(View.LAYER_TYPE_HARDWARE,android.graphics.Paint().apply {
            colorFilter=android.graphics.ColorMatrixColorFilter(brightnessMatrix(directDimPercent))
        })
        contents.addView(seek,LayoutParams(-1,-2))
        button("Apply $title") { apply(seek.progress*step+min) }
    }
    private fun television(refresh:Boolean=false) {
        page("TV",::deviceControls,"tv")
        val config=cfg
        if(config.tvEndpoint()==null) { label("Connect a Philips TV in Luncher settings.");requestFirstFocus();return }
        val cached=tvCache
        if(!refresh && cached!=null) { showTv(cached);return }
        task({ PhilipsClient().snapshot(config) }) { t -> tvCache=t;showTv(t) }
    }
    private fun showTv(t:TvSnapshot) {
        page("TV",::deviceControls,"tv")
        if(t.screen!=null) button("Screen · "+t.screen,R.drawable.smart_home_tv,"screen") {
            // A direct TV row is the explicit one-press screen toggle. Profiles keep their
            // separate confirmation; only verified screen-off triggers the wake sequence.
            runNow(listOf(HomeAction(if(t.screen=="On") ActionKind.TV_SCREEN_OFF else ActionKind.TV_SCREEN_ON)))
        }
        if(t.volume!=null && t.min!=null && t.max!=null && t.max>=t.min) button("Volume · "+t.volume,R.drawable.smart_home_volume_up,"volume") {
            page("TV volume",{ showTv(t) })
            slider("Volume",t.min,t.max,t.volume) { run(listOf(HomeAction(ActionKind.TV_VOLUME,value=it))) }
            requestFirstFocus()
        }
        if(t.muted!=null) button(if(t.muted) "Unmute" else "Mute",R.drawable.smart_home_volume_off,"mute") { run(listOf(HomeAction(if(t.muted) ActionKind.TV_UNMUTE else ActionKind.TV_MUTE))) }
        if(t.ambilightPower!=null || t.styles.isNotEmpty() || t.menu.isNotEmpty() || t.huePower!=null) button("Ambilight",R.drawable.smart_home_palette,"ambilight") { tvAmbilight(t) }
        
        requestFirstFocus()
    }
    private fun tvAmbilight(t:TvSnapshot) {
        page("TV · Ambilight",{ showTv(t) },"tv-ambilight")
        if(t.ambilightPower=="On" || t.ambilightPower=="Off") button(if(t.ambilightPower=="On") "Ambilight off" else "Ambilight on",R.drawable.smart_home_lightbulb,"power") {
            run(listOf(HomeAction(if(t.ambilightPower=="On") ActionKind.TV_AMBILIGHT_OFF else ActionKind.TV_AMBILIGHT_ON)))
        }
        val styleGroups=t.menu.filter { it.type==TvMenuType.CHOICE }
        if(t.styles.isNotEmpty() || styleGroups.isNotEmpty()) button("Style",R.drawable.smart_home_palette,"style") {
            page("Ambilight style",{ tvAmbilight(t) },"tv-ambilight-styles")
            if(styleGroups.isNotEmpty()) for(group in styleGroups) button(group.title+(if(group.active) " · Active" else ""),R.drawable.smart_home_palette,group.context) {
                page(group.title,{ tvAmbilight(t) },"tv-ambilight-choice/"+group.context)
                for(choice in group.choices) button(choice.title+(if(choice.id==group.selectedId) " · Selected" else ""),R.drawable.smart_home_palette,choice.stableId) {
                    run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_MENU,group.context,detail=choice.stableId,name=group.title+" · "+choice.title)))
                }
                requestFirstFocus()
            } else for(style in t.styles) if(style!="OFF") button(style.replace('_',' '),R.drawable.smart_home_palette,style) {
                run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_STYLE,detail=style,name=style)))
            }
            requestFirstFocus()
        }
        for(control in t.menu.filter { it.type==TvMenuType.SLIDER }) button(control.title+" · "+control.value,
            if(control.context=="ambilight_brightness") R.drawable.smart_home_brightness_6 else R.drawable.smart_home_palette,control.context) {
            page("Ambilight · "+control.title,{ tvAmbilight(t) })
            slider(control.title,control.min,control.max,control.value,control.step) {
                run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_MENU,control.context,value=it,name=control.title)))
            }
            requestFirstFocus()
        }
        if(t.huePower!=null) button("Advanced",R.drawable.smart_home_tune,"advanced") {
            page("Ambilight · Advanced",{ tvAmbilight(t) },"tv-ambilight-advanced")
            button(if(t.huePower=="On") "Ambilight + Hue off" else "Ambilight + Hue on",R.drawable.smart_home_lightbulb,"hue-power") {
                run(listOf(HomeAction(if(t.huePower=="On") ActionKind.TV_AMBILIGHT_HUE_OFF else ActionKind.TV_AMBILIGHT_HUE_ON)))
            }
            requestFirstFocus()
        }
        requestFirstFocus()
    }
    private fun soundbar(refresh:Boolean=false) {
        page("Soundbar",::deviceControls,"soundbar")
        val config=cfg
        if(config.soundbarEndpoint()==null) { label("Connect the soundbar in Luncher settings. Local IP Control must be enabled.");requestFirstFocus();return }
        val cached=soundbarCache
        if(!refresh && cached!=null) { showSoundbar(cached);return }
        task({ SoundbarClient().snapshot(config) }) { t -> soundbarCache=t;showSoundbar(t) }
    }
    private fun showSoundbar(t:SoundbarSnapshot) {
        page("Soundbar",::deviceControls,"soundbar")
        if(t.power!=null || t.volume!=null || t.muted!=null) button("Power & sound",R.drawable.smart_home_power_settings_new,"power-sound") { soundbarBasic(t) }
        if(t.input!=null) button("Input · "+t.input,R.drawable.smart_home_input,"input") { soundbarValues("Input",SoundbarClient.inputs,ActionKind.SOUNDBAR_INPUT,t) }
        if(t.mode!=null) button("Sound mode · "+t.mode,R.drawable.smart_home_surround_sound,"mode") { soundbarValues("Sound mode",SoundbarClient.modes,ActionKind.SOUNDBAR_MODE,t) }
        if(t.codec!=null) button("Audio info",R.drawable.smart_home_info,"audio-info") {
            page("Soundbar · Audio info",{ showSoundbar(t) })
            label("Audio format: "+t.codec);label("Input: "+(t.input ?: "Unavailable"));requestFirstFocus()
        }
        requestFirstFocus()
    }
    private fun soundbarBasic(t:SoundbarSnapshot) {
        page("Soundbar · Power & sound",{ showSoundbar(t) },"soundbar-basic")
        if(t.power!=null) button(if(t.power) "Power off" else "Power on",R.drawable.smart_home_power_settings_new,"power") { run(listOf(HomeAction(if(t.power) ActionKind.SOUNDBAR_POWER_OFF else ActionKind.SOUNDBAR_POWER_ON))) }
        if(t.volume!=null) button("Volume · "+t.volume,R.drawable.smart_home_volume_up,"volume") {
            page("Soundbar volume",{ soundbarBasic(t) })
            slider("Volume",0,100,t.volume) { run(listOf(HomeAction(ActionKind.SOUNDBAR_VOLUME,value=it))) };requestFirstFocus()
        }
        if(t.muted!=null) button(if(t.muted) "Unmute" else "Mute",R.drawable.smart_home_volume_off,"mute") { run(listOf(HomeAction(if(t.muted) ActionKind.SOUNDBAR_UNMUTE else ActionKind.SOUNDBAR_MUTE))) }
        requestFirstFocus()
    }
    private fun soundbarValues(title:String,values:List<String>,kind:ActionKind,t:SoundbarSnapshot) {
        page(title,{ showSoundbar(t) },"soundbar-values/"+kind.name)
        for(value in values) button(value.replace('_',' '),if(kind==ActionKind.SOUNDBAR_INPUT) R.drawable.smart_home_input else R.drawable.smart_home_surround_sound,value) { run(listOf(HomeAction(kind,detail=value,name=value))) }
        label("The soundbar may reject some local values; changes are checked by readback.")
        requestFirstFocus()
    }
    private fun confirmScreenOff(actions:List<HomeAction>) {
        page("Turn the screen off?",::showSelected)
        label("Playback is not stopped by this command. Use the assigned key or D-pad/OK to request screen wake.")
        button("Turn screen off",R.drawable.smart_home_power_settings_new) { runNow(actions) }
        requestFirstFocus()
    }
    private fun run(actions:List<HomeAction>) {
        if(launcherEntry && actions.any { it.kind==ActionKind.TV_SCREEN_OFF } && !screenOffAvailable()) {
            message("Enable Smart Home's accessibility service before turning the screen off.")
            return
        }
        if(actions.any { it.kind==ActionKind.TV_SCREEN_OFF }) confirmScreenOff(actions) else runNow(actions)
    }
    /** Single mode requests share the existing worker; only the latest accepted readback
     * updates feedback. No retry of writes and no busy gate dropping rapid mode selections. */
    private fun runSoundMode(config:SmartHomeConfig,action:HomeAction,returnPage:()->Unit) {
        if(disposed || busy) return
        val epoch=++modeReadGeneration
        val pageRequest=request
        val cycle=action.kind==ActionKind.SOUNDBAR_NEXT_MODE
        message("")
        worker.execute {
            val result=runCatching { SoundbarClient().applyMode(config,action) { epoch==modeReadGeneration } }
            main.post {
                if(disposed) return@post
                val failure=result.isFailure
                if(epoch!=modeReadGeneration) {
                    if(failure) android.widget.Toast.makeText(context,"Soundbar command failed; check connection or capability.",android.widget.Toast.LENGTH_SHORT).show()
                    return@post
                }
                soundbarCache=null
                result.onSuccess { outcome ->
                    cycleMode=outcome.actual;updateCycleTiles()
                    if(outcome.message.startsWith("Verified · ")) {
                        message("")
                        if(!cycle && pageRequest==request) returnPage()
                    } else if(outcome.message!="Accepted · superseded") message("Sound mode not yet confirmed")
                }.onFailure {
                    cycleMode=null;updateCycleTiles()
                    message("Soundbar command failed; check connection or capability.")
                }
            }
        }
    }
    private fun runNow(actions:List<HomeAction>,returnPage:()->Unit=::showSelected,keepToggleTile:Boolean=false) {
        val config=cfg
        if(launcherEntry && (!config.enabled || (actions.any { it.kind==ActionKind.TV_SCREEN_OFF } && !screenOffAvailable()))) {
            message("Enable Smart Home and its accessibility service before turning the screen off.")
            return
        }
        val singleMode=actions.singleOrNull()?.takeIf { it.kind==ActionKind.SOUNDBAR_NEXT_MODE || it.kind==ActionKind.SOUNDBAR_MODE }
        if(singleMode!=null) { runSoundMode(config,singleMode,returnPage);return }
        val cycle=actions.size==1 && actions[0].kind==ActionKind.SOUNDBAR_NEXT_MODE
        val modeChange=actions.any { it.kind==ActionKind.SOUNDBAR_NEXT_MODE || it.kind==ActionKind.SOUNDBAR_MODE }
        if(modeChange) modeReadGeneration++
        val hueChange=actions.any { it.kind.area==DeviceArea.LIGHTING }
        if(hueChange) toggleReadGeneration++
        task({
            val results=ProfileRunner(hue=HueClient(fadeCoordinator=hueCoordinator)).run(config,actions).also { results ->
                val off=results.any { it.action.kind==ActionKind.TV_SCREEN_OFF && it.message=="Verified" }
                val on=results.any { it.action.kind==ActionKind.TV_SCREEN_ON && it.message=="Verified" }
                if(off || on) main.post { screenState(off) }
            }
            val actual=if(modeChange) runCatching { SoundbarClient().currentMode(config) }.getOrNull() else null
            results to actual
        },showWorking=!cycle && !keepToggleTile) { (results,actual) ->
            if(hueChange) { hueCache=null;refreshHueToggleStatus() }
            if(actions.any { it.kind.area==DeviceArea.TV }) tvCache=null
            if(actions.any { it.kind.area==DeviceArea.SOUNDBAR }) soundbarCache=null
            if(modeChange) { cycleMode=actual;updateCycleTiles() }
            val problems=results.filter { it.needsUserFeedback() }
            if(cycle) {
                // Keep the current shortcut and actual readback. Only problems need a notice.
                message("")
                if(problems.isNotEmpty() || results.isEmpty())
                    android.widget.Toast.makeText(context,problems.joinToString(" · ") { it.message }.ifBlank { "No command result" },android.widget.Toast.LENGTH_SHORT).show()
            } else if(results.isNotEmpty() && problems.isEmpty()) {
                if(keepToggleTile) message("") else returnPage()
            } else {
                page("Result",returnPage)
                if(results.isEmpty()) label("No command result")
                for(r in problems) label(r.action.pretty()+" · "+r.message)
                requestFirstFocus()
            }
        }
    }
    internal var launcherToggle:(()->Unit)?=null
    private var launcherMenuHeld=false
    private var slideClosing=false
    private val blockedSlideKeys=mutableSetOf<Int>()

    internal fun setSlideClosing(closing:Boolean) {
        slideClosing=closing
        if(closing) {
            cancelHold();cancelRowHold();if(rowMove!=null) cancelRowMove();centerHeld=false;moveStartedByHold=false
            cancelPendingInputEvents()
        }
    }

    override fun dispatchTouchEvent(event:android.view.MotionEvent):Boolean {
        if(slideClosing || rowMove!=null) return true
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(event.keyCode==KeyEvent.KEYCODE_MENU && launcherToggle!=null) {
            if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) launcherMenuHeld=true
            if(event.action==KeyEvent.ACTION_UP) {
                val held=launcherMenuHeld;launcherMenuHeld=false
                if(held && !event.isCanceled) launcherToggle?.invoke()
            }
            return true
        }
        if(slideClosing || event.keyCode in blockedSlideKeys) {
            if(event.action==KeyEvent.ACTION_DOWN) blockedSlideKeys.add(event.keyCode)
            else if(event.action==KeyEvent.ACTION_UP) blockedSlideKeys.remove(event.keyCode)
            return true
        }
        if(dispatchRowMove(event)) return true
        if(event.keyCode==KeyEvent.KEYCODE_BACK) {
            if(event.action==KeyEvent.ACTION_UP) { if(moveDraft!=null) cancelMove() else if(busy) close() else backPage?.invoke() ?: close() }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    fun dispose() { disposed=true;stopHueObservation?.invoke();stopHueObservation=null;toggleReadGeneration++;launcherToggle=null;blockedSlideKeys.clear();cancelHold();cancelRowHold();rowMove=null;menuRows.clear();clearMove();request++;worker.shutdown() }
}
