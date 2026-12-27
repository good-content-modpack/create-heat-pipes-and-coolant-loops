package com.goodcontent.heatpipes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PipeThermalSourceResolverTest {
    @Test fun `finite cold source means do not overflow`() {
        assertEquals(Double.MAX_VALUE, PipeThermalSourceResolver.averageTargetHeat(sequenceOf(Double.MAX_VALUE, Double.MAX_VALUE)))
        assertEquals(Double.MAX_VALUE / 2, PipeThermalSourceResolver.averageTargetHeat(sequenceOf(0.0, Double.MAX_VALUE)))
    }

    @Test fun `absent or invalid cold sources do not contribute`() {
        assertNull(PipeThermalSourceResolver.averageTargetHeat(emptySequence()))
        assertNull(PipeThermalSourceResolver.averageTargetHeat(sequenceOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0)))
        assertEquals(5.0, PipeThermalSourceResolver.averageTargetHeat(sequenceOf(4.0, Double.NaN, 6.0)))
    }
}
