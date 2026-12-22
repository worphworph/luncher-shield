package com.luncher.domain.layout

/** Two independent pages, each travelling one viewport. Scroll changes are compensated for
 * the outgoing page, so even equal scroll targets still produce a visible transition. */
fun sectionSlideOffset(incoming: Boolean, progress: Float, viewport: Int, direction: Int, scrollDelta: Int): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (incoming) direction * viewport * (1f - p)
        else scrollDelta - direction * viewport * p
}

/** Alpha for the active effect; plain slide never needs translucent rendering. */
fun sectionSlideAlpha(style: com.luncher.domain.appearance.SectionTransition, incoming: Boolean, progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return when (style) {
        com.luncher.domain.appearance.SectionTransition.FADE -> if (incoming) p else 1f - p
        com.luncher.domain.appearance.SectionTransition.SLIDE_FADE -> if (incoming) 0.35f + 0.65f * p else 1f - 0.65f * p
        else -> 1f
    }
}
