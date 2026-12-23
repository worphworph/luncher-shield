package com.luncher.launcher.settings
import org.junit.Assert.*
import org.junit.Test
class ShieldAccessoryBatteryTest {
    private fun live(state:String,connection:String="CONNECTED",category:String="REMOTE")=
        "Monitor{mAccessory=Accessory{ token=FRIDAY-test type=FRIDAY category=$category index=1 firmware=v1.15 battery=GOOD_80 batteryState=$state charging=NOT_CHARGING connection=$connection }, mIsRemote=true}"
    @Test fun readsOnlyConnectedLiveRemote() {
        assertEquals(80,ShieldAccessoryBattery.parse(live("80%")))
        assertNull(ShieldAccessoryBattery.parse(live("-1%")))
        assertNull(ShieldAccessoryBattery.parse(live("80%","DISCONNECTED")))
        assertNull(ShieldAccessoryBattery.parse(live("80%",category="CONTROLLER")))
        assertNull(ShieldAccessoryBattery.parse("CircleLog\n"+live("80%")))
        assertNull(ShieldAccessoryBattery.parse(live("unknown")+"\nCircleLog\n"+live("80%")))
    }
}
