package com.luncher.domain.appearance

import kotlin.math.PI
import kotlin.math.cos

/** A slow, seamless breathing accent. Its peak is the user's configured opacity, never brighter. */
fun focusPulseOpacity(elapsedMs: Long): Float =
    (0.8 + 0.2 * cos(2 * PI * (elapsedMs.coerceAtLeast(0) % 2400L) / 2400.0)).toFloat()
