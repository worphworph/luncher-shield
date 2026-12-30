package com.luncher.launcher.settings.smarthome

/** Dialog draft of existing three profile values; no detector or renderer changes. */
internal class PanelBrightnessDraft(appearance:ControlCenterAppearance) {
    private val values=intArrayOf(appearance.sdrBrightness,appearance.hdr10Brightness,appearance.dolbyBrightness)
    operator fun get(index:Int):Int=values[index]
    fun progress(index:Int):Int=((values[index]-MIN)/STEP).coerceIn(0,STEPS)
    fun setProgress(index:Int,progress:Int) {values[index]=MIN+progress.coerceIn(0,STEPS)*STEP}
    fun applyTo(appearance:ControlCenterAppearance):ControlCenterAppearance=
        appearance.copy(sdrBrightness=values[0],hdr10Brightness=values[1],dolbyBrightness=values[2])
    companion object {
        const val MIN=10
        const val MAX=200
        const val STEP=5
        const val STEPS=(MAX-MIN)/STEP
    }
}
