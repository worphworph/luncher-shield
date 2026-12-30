package com.luncher.launcher.settings.smarthome

/** The same existing values/ranges; grouping changes only their dialog. */
internal enum class CenterAppearanceSlider(val label:String,val minimum:Int,val maximum:Int,val step:Int,val unit:String) {
    WIDTH("Panel width",18,28,1,"%"), RADIUS("Corner radius",0,24,1," dp"),
    SHORTCUT_TEXT("Shortcut text size",25,200,5,"%"), SHORTCUT_ICON("Shortcut icon size",25,200,5,"%"),
    LIST_SIZE("List text and icon size",25,200,5,"%"),
    VERTICAL_PADDING("Shortcut vertical padding",0,50,1," dp"), ICON_GAP("Shortcut icon / label spacing",0,50,1," dp"),
    SDR("SDR",10,200,5,"%"), HDR10("HDR10",10,200,5,"%"), DOLBY("Dolby Vision",10,200,5,"%");
    val steps:Int get()=(maximum-minimum)/step
    fun display(value:Int):String=if(this==WIDTH && value==20) "20.16% (default)" else "$value$unit"
    fun read(a:ControlCenterAppearance):Int=when(this) {
        WIDTH->a.widthPercent;RADIUS->a.radius;SHORTCUT_TEXT->a.shortcutTextPercent;SHORTCUT_ICON->a.shortcutIconPercent
        LIST_SIZE->a.listTextPercent;VERTICAL_PADDING->a.shortcutVerticalPadding;ICON_GAP->a.shortcutIconLabelGap
        SDR->a.sdrBrightness;HDR10->a.hdr10Brightness;DOLBY->a.dolbyBrightness
    }
    fun apply(a:ControlCenterAppearance,value:Int):ControlCenterAppearance=when(this) {
        WIDTH->a.copy(widthPercent=value);RADIUS->a.copy(radius=value)
        SHORTCUT_TEXT->a.copy(shortcutTextPercent=value);SHORTCUT_ICON->a.copy(shortcutIconPercent=value)
        LIST_SIZE->a.copy(listTextPercent=value);VERTICAL_PADDING->a.copy(shortcutVerticalPadding=value)
        ICON_GAP->a.copy(shortcutIconLabelGap=value)
        SDR->a.copy(sdrBrightness=value);HDR10->a.copy(hdr10Brightness=value);DOLBY->a.copy(dolbyBrightness=value)
    }
}
internal enum class CenterAppearanceGroup(val title:String,val sliders:List<CenterAppearanceSlider>) {
    PANEL_SIZE("Panel size",listOf(CenterAppearanceSlider.WIDTH,CenterAppearanceSlider.RADIUS)),
    TEXT_ICON("Text & icon sizes",listOf(CenterAppearanceSlider.SHORTCUT_TEXT,CenterAppearanceSlider.SHORTCUT_ICON,CenterAppearanceSlider.LIST_SIZE)),
    SPACING("Shortcut spacing",listOf(CenterAppearanceSlider.VERTICAL_PADDING,CenterAppearanceSlider.ICON_GAP)),
    BRIGHTNESS("Panel brightness",listOf(CenterAppearanceSlider.SDR,CenterAppearanceSlider.HDR10,CenterAppearanceSlider.DOLBY))
}
/** Only changed positions are applied atomically on OK; Cancel never writes. */
internal class CenterAppearanceDraft(val group:CenterAppearanceGroup,appearance:ControlCenterAppearance) {
    private val values=group.sliders.map {it.read(appearance)}.toIntArray()
    private val touched=BooleanArray(values.size)
    operator fun get(index:Int):Int=values[index]
    fun progress(index:Int):Int {
        val item=group.sliders[index];return ((values[index]-item.minimum)/item.step).coerceIn(0,item.steps)
    }
    fun setProgress(index:Int,progress:Int) {
        val item=group.sliders[index]
        values[index]=item.minimum+progress.coerceIn(0,item.steps)*item.step;touched[index]=true
    }
    fun applyTo(appearance:ControlCenterAppearance):ControlCenterAppearance=
        group.sliders.withIndex().fold(appearance) {a,(index,item)->if(touched[index]) item.apply(a,values[index]) else a}
}
/** Same brightness contract, now driven by the shared group draft. */
internal class PanelBrightnessDraft(appearance:ControlCenterAppearance) {
    private val draft=CenterAppearanceDraft(CenterAppearanceGroup.BRIGHTNESS,appearance)
    operator fun get(index:Int):Int=draft[index]
    fun progress(index:Int):Int=draft.progress(index)
    fun setProgress(index:Int,progress:Int)=draft.setProgress(index,progress)
    fun applyTo(appearance:ControlCenterAppearance):ControlCenterAppearance=draft.applyTo(appearance)
    companion object {
        const val MIN=10
        const val MAX=200
        const val STEP=5
        const val STEPS=(MAX-MIN)/STEP
    }
}
