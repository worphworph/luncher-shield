package com.luncher.launcher.settings.smarthome

/** Dialog draft of existing three profile values; no detector or renderer changes. */
internal class PanelBrightnessDraft(appearance:ControlCenterAppearance) {
    private val values=intArrayOf(appearance.sdrBrightness,appearance.hdr10Brightness,appearance.dolbyBrightness)
    private val touched=BooleanArray(3)
    operator fun get(index:Int):Int=values[index]
    fun progress(index:Int):Int=((values[index]-MIN)/STEP).coerceIn(0,STEPS)
    fun setProgress(index:Int,progress:Int) {values[index]=MIN+progress.coerceIn(0,STEPS)*STEP;touched[index]=true}
    fun applyTo(appearance:ControlCenterAppearance):ControlCenterAppearance=
        appearance.copy(sdrBrightness=if(touched[0]) values[0] else appearance.sdrBrightness,
            hdr10Brightness=if(touched[1]) values[1] else appearance.hdr10Brightness,
            dolbyBrightness=if(touched[2]) values[2] else appearance.dolbyBrightness)
    companion object {
        const val MIN=10
        const val MAX=200
        const val STEP=5
        const val STEPS=(MAX-MIN)/STEP
    }
}
