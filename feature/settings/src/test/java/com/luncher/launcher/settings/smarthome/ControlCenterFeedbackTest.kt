package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class ControlCenterFeedbackTest {
    @Test fun onlyGenuineProblemsNeedFeedback() {
        val scene=HomeAction(ActionKind.HUE_SCENE,target="groups/1",detail="scene-id")
        val fade=HomeAction(ActionKind.HUE_BRIGHTNESS,target="groups/1",fade=10)
        val volume=HomeAction(ActionKind.TV_VOLUME,value=11)
        val cycle=HomeAction(ActionKind.SOUNDBAR_NEXT_MODE)
        assertFalse(ActionResult(scene,"Accepted · scene recall",true).needsUserFeedback())
        assertFalse(ActionResult(fade,"Accepted · transition requested",true).needsUserFeedback())
        assertFalse(ActionResult(volume,"Verified",true).needsUserFeedback())
        assertFalse(ActionResult(cycle,"Verified · SURROUND",true).needsUserFeedback())
        assertTrue(ActionResult(cycle,"Accepted · readback not matched",true).needsUserFeedback())
        assertTrue(ActionResult(scene,"Accepted · readback not yet matched",true).needsUserFeedback())
        assertTrue(ActionResult(volume,"Local command failed; check connection or capability.",false).needsUserFeedback())
        assertTrue(ActionResult(scene,"Skipped after earlier failure",false).needsUserFeedback())
        assertTrue(ActionResult(volume,"Accepted · scene recall",true).needsUserFeedback())
    }
}
