package com.luncher.launcher.settings

import com.luncher.domain.accounts.RealDebridAccount

/** Same cached account status, no calendar date or hard-coded subscription period. */
internal object RealDebridHeaderText {
    fun candidates(status: RealDebridAccount.Status?, now: Long): List<String> {
        if(status==null) return listOf("Checking…")
        if(!status.linked) return listOf("Not connected","Connect")
        if(status.needsLink) return listOf("Reconnect required","Reconnect")
        val days=status.daysLeft(now)
        if(status.premium==false || days==0L) return listOf("Premium expired","Expired")
        if(status.premium==null || days==null) return listOf("Status unavailable","Unavailable")
        val stale=if(status.unavailable) "*" else ""
        return listOf("$days days left$stale","$days days$stale","$days d$stale")
    }

    fun fit(candidates: List<String>, availablePx: Int, measure: (String) -> Int): String =
        candidates.firstOrNull { measure(it)<=availablePx }.orEmpty()
}
