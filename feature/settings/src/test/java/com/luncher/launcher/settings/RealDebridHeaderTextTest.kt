package com.luncher.launcher.settings

import com.luncher.domain.accounts.RealDebridAccount
import org.junit.Assert.assertEquals
import org.junit.Test

class RealDebridHeaderTextTest {
    @Test fun expirationIsDynamicAndNeverShowsDates() {
        val day=86_400_000L
        val status=RealDebridAccount.Status(linked=true,premium=true,expiresAt=149*day)
        val full=RealDebridHeaderText.candidates(status,0)
        assertEquals(listOf("149 days left","149 days","149 d"),full)
        assertEquals("148 days left",RealDebridHeaderText.candidates(status,day).first())
        assertEquals("Premium expired",RealDebridHeaderText.candidates(status,150*day).first())
    }
    @Test fun fallbackFitsWithoutStealingNeighborWidth() {
        val candidates=listOf("149 days left","149 days","149 d")
        val widths=mapOf("149 days left" to 156,"149 days" to 99,"149 d" to 60)
        val measure:(String)->Int={ widths.getValue(it) }
        assertEquals("149 days left",RealDebridHeaderText.fit(candidates,198,measure))
        assertEquals("149 days",RealDebridHeaderText.fit(candidates,100,measure))
        assertEquals("149 d",RealDebridHeaderText.fit(candidates,60,measure))
        assertEquals("",RealDebridHeaderText.fit(candidates,59,measure))
    }
    @Test fun unavailableStateDoesNotInventExpiry() {
        assertEquals("Checking…",RealDebridHeaderText.candidates(null,0).first())
        assertEquals("Not connected",RealDebridHeaderText.candidates(RealDebridAccount.Status(),0).first())
        assertEquals("Reconnect required",RealDebridHeaderText.candidates(RealDebridAccount.Status(linked=true,needsLink=true),0).first())
        assertEquals("Status unavailable",RealDebridHeaderText.candidates(RealDebridAccount.Status(linked=true),0).first())
    }
}
