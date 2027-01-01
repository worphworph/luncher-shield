package com.luncher.launcher.settings

import org.junit.Assert.*
import org.junit.Test

class TileUninstallPolicyTest {
    private val own="com.luncher.launcher.shield"
    private val keyboard="com.keyboard.current"
    private val home="com.home.current"
    private val app="com.example.tv"
    private val uid=10765

    @Test fun protectedAndUnavailablePackagesRejected() {
        for(name in listOf(own,keyboard,home,"com.android.settings","moe.shizuku.privileged.api","com.termux","com.termux.api","org.tvbridge.android","com.luncher.virtual.folder","com.luncher.launcher","bad;cmd")) {
            assertFalse(name,TileUninstallPolicy.eligible(name,own,keyboard,home))
        }
        assertFalse(TileUninstallPolicy.eligible(app,own,null,home))
        assertFalse(TileUninstallPolicy.eligible(app,own,keyboard,null))
        assertFalse(TileUninstallPolicy.eligible(app,own,keyboard,home,app))
        assertTrue(TileUninstallPolicy.eligible(app,own,keyboard,home))
    }

    @Test fun wrongPackageOrUidNeverCallsUninstall() {
        for(list in listOf(null,"package:com.example.tv.extra uid:$uid","package:$app uid:12345","package:$app")) {
            val answer=TileUninstallPolicy.execute(app,uid,own,keyboard,home,{ list },{ fail("uninstall called"); true },{ fail("readback called"); "" })
            assertEquals(TileUninstallAccess.Result.UNAVAILABLE,answer)
        }
    }

    @Test fun distinguishesConfirmedRemovalFromUnconfirmedAndFailure() {
        fun run(completed:Boolean?,after:String?):TileUninstallAccess.Result {
            var calls=0
            val answer=TileUninstallPolicy.execute(app,uid,own,keyboard,home,
                { "package:$app uid:$uid\npackage:com.other.app uid:10002" },
                { calls++; completed }, { after })
            assertEquals(1,calls)
            return answer
        }
        assertEquals(TileUninstallAccess.Result.REMOVED,run(true,"package:com.other.app\npackage:$app.extra"))
        assertEquals(TileUninstallAccess.Result.FAILED,run(false,"package:$app"))
        assertEquals(TileUninstallAccess.Result.UNCONFIRMED,run(true,"package:$app"))
        assertEquals(TileUninstallAccess.Result.UNCONFIRMED,run(true,null))
        assertEquals(TileUninstallAccess.Result.UNCONFIRMED,run(true,""))
    }
}
