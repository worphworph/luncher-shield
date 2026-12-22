package com.luncher.domain.layout

/** Two independent pages, each travelling one viewport. Scroll changes are compensated for
 * the outgoing page, so even equal scroll targets still produce a visible transition. */
fun sectionSlideOffset(incoming: Boolean, progress: Float, viewport: Int, direction: Int, scrollDelta: Int): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (incoming) direction * viewport * (1f - p)
        else scrollDelta - direction * viewport * p
}
