package com.luncher.domain.accounts

/** Only the account's expiry and status are exposed to the UI; no credentials. */
interface RealDebridAccount {
    data class Status(val linked: Boolean = false, val premium: Boolean? = null, val expiresAt: Long? = null,
                      val checkedAt: Long? = null, val unavailable: Boolean = false, val needsLink: Boolean = false) {
        fun daysLeft(now: Long): Long? = expiresAt?.let { ((it - now).coerceAtLeast(0L) + 86_399_999L) / 86_400_000L }
    }

    /** Short-lived device challenge; the device code must never be logged or persisted. */
    class DeviceCode(val displayCode: String, val deviceCode: String, val intervalSeconds: Int, val expiresAt: Long)
    sealed interface Poll {
        data object Pending : Poll
        data object SlowDown : Poll
        data object Failed : Poll
        data class Linked(val status: Status) : Poll
    }
    fun refresh(force: Boolean = false): Status
    fun begin(): DeviceCode?
    fun poll(code: DeviceCode, stopped: () -> Boolean): Poll
    fun disconnect()
}
