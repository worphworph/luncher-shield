package com.luncher.launcher.settings

import org.junit.Assert.*
import org.junit.Test

class ExitHistoryPolicyTest {
    @Test fun onlyExplicitLowMemoryIsLowMemory() {
        val rows=ExitHistoryPolicy.parse("2026-12-27 08:50:35.705\tcom.google.android.inputmethod.latin\t13 (OTHER KILLS BY SYSTEM)\n2026-12-27 09:50:35.705\tcom.termux\t3 (LOW MEMORY)\n2026-12-27 07:50:35.705\tother:renderer\t2 (SIGNALED)")
        assertEquals(3,rows.size)
        assertEquals("com.termux",rows.first().process)
        assertTrue(rows.first().lowMemory)
        assertFalse(rows[1].lowMemory)
        assertFalse(rows[2].lowMemory)
    }

    @Test fun malformedRowsAreDiscarded() {
        assertTrue(ExitHistoryPolicy.parse("not a row\n2026-12-27 08:50:35.705\tbad process\t3 (LOW MEMORY)\n2026-12-27 08:50:35.705\tcom.termux\tnonsense").isEmpty())
    }
}
