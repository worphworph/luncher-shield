package com.luncher.launcher.settings

import android.view.View

/** Stable D-pad links for the Running processes panel; availability never removes Free RAM from focus. */
object ProcessPanelFocus {
    enum class FreeRamAvailability(val reason: String?) {
        READY(null),
        REFRESHING("Refreshing…"),
        NEED_SHIZUKU("Shizuku unavailable"),
        NO_ELIGIBLE("No eligible cached apps"),
    }

    fun availability(busy: Boolean, authorized: Boolean, eligible: Int): FreeRamAvailability = when {
        busy -> FreeRamAvailability.REFRESHING
        !authorized -> FreeRamAvailability.NEED_SHIZUKU
        eligible <= 0 -> FreeRamAvailability.NO_ELIGIBLE
        else -> FreeRamAvailability.READY
    }

    /** Return the state after an OK event; invoke the confirmation only when currently eligible. */
    fun request(busy: Boolean, authorized: Boolean, eligible: Int, confirm: () -> Unit): FreeRamAvailability =
        availability(busy, authorized, eligible).also { if (it == FreeRamAvailability.READY) confirm() }

    /** Keeps focus traversal independent of transient process/permission state.
     * Existing guarded confirmation and fresh eligibility checks remain the only stopping path. */
    fun link(exitHistory: View, autoStop: View, protection: View?, freeRam: View,
             selectAll: View?, stopSelected: View?, firstProcess: View?) {
        val all = listOfNotNull(exitHistory, autoStop, protection, freeRam, selectAll, stopSelected, firstProcess)
        all.forEach { if (it.id == View.NO_ID) it.id = View.generateViewId() }
        exitHistory.nextFocusDownId = protection?.id ?: freeRam.id
        autoStop.nextFocusDownId = protection?.id ?: freeRam.id
        protection?.nextFocusUpId = exitHistory.id
        protection?.nextFocusDownId = freeRam.id
        freeRam.nextFocusUpId = protection?.id ?: exitHistory.id
        selectAll?.nextFocusUpId = freeRam.id
        stopSelected?.nextFocusUpId = freeRam.id
        val below = listOfNotNull(selectAll, stopSelected, firstProcess).firstOrNull { it.isEnabled && it.isFocusable }
        freeRam.nextFocusDownId = below?.id ?: View.NO_ID
        firstProcess?.nextFocusUpId = listOfNotNull(selectAll, stopSelected).firstOrNull { it.isEnabled && it.isFocusable }?.id ?: freeRam.id
    }
}
