package com.phonepilot.android

import com.phonepilot.android.agent.stepLimitOrUnlimited
import org.junit.Assert.assertEquals
import org.junit.Test

class StepLimitTest {

    @Test
    fun zeroMaxStepsMeansUnlimited() {
        assertEquals(Int.MAX_VALUE, stepLimitOrUnlimited(0))
    }

    @Test
    fun positiveMaxStepsIsKept() {
        assertEquals(1, stepLimitOrUnlimited(1))
        assertEquals(20, stepLimitOrUnlimited(20))
        assertEquals(40, stepLimitOrUnlimited(40))
    }
}
