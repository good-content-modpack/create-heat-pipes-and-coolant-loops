package com.goodcontent.heatpipes

import com.goodcontent.heatpipes.api.impossible.ImpossibleUnbindingResult
import com.goodcontent.heatpipes.compat.powergrid.PowerGridHeatMappingMath as Grid
import com.goodcontent.heatpipes.content.energy.EnergyLadderMath as Ladder
import kotlin.test.*

class EnergyBoundaryTest {
    @Test fun invalidGridSamplesUseBoundedAmbient() {
        assertEquals(0f..0f, Grid.heatRange(Double.NaN, Double.NaN))
        assertEquals(8f, Grid.temperatureToHeat(Float.NaN, 0.0, 8.0, 1.0, 4.0, 10.0))
        assertEquals(4f, Grid.temperatureToHeat(0f, 0.0, Double.NaN, 1.0, 4.0, 10.0))
    }

    @Test fun rejectsUnfundedAndInconsistentQuotesBeforeCommit() {
        for ((stored, cost, cap) in listOf(Triple(0,1,1L), Triple(1,0,1L), Triple(1,1,0L), Triple(1,2,1L))) {
            assertNull(Ladder.exactUnbinding(stored,cost,cap,{ fail("unfunded preview") },{ fail("unfunded demand") }))
        }
        for (quote in listOf(ImpossibleUnbindingResult.EMPTY, ImpossibleUnbindingResult(2,1.0,0f), ImpossibleUnbindingResult(1,0.0,0f))) {
            assertNull(Ladder.exactUnbinding(1,1,1,{ quote },{ fail("invalid quote") }))
        }
        for (demand in listOf(0.0, Double.NaN, 0.5)) {
            assertNull(Ladder.exactUnbinding(1,1,1,{ ImpossibleUnbindingResult(it,1.0,0f) },{ demand }))
        }
        assertEquals(0, Ladder.committedFe(1,1,0))
        for (overflow in listOf(Double.NaN,-1.0,2.0)) assertNull(Ladder.retainedAfterInjection(1.0,overflow))
    }
}
