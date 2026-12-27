package com.goodcontent.heatpipes

import com.goodcontent.heatpipes.content.heat.BoilerHeaterLogic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeatConfigLimitsTest {
    @Test fun `pipe bounds must have positive width at stored precision`() {
        val configured = assertNotNull(HeatConfigLimits.pipeRange(20.0, 150.0))
        assertEquals(130f, configured.ceiling - configured.floor)
        assertNull(HeatConfigLimits.pipeRange(150.0, 20.0))
        assertNull(HeatConfigLimits.pipeRange(20.0, 20.0))
        assertNull(HeatConfigLimits.pipeRange(20.0, Math.nextUp(20.0)))
        assertNull(HeatConfigLimits.pipeRange(Double.NaN, 20.0))
        assertNull(HeatConfigLimits.pipeRange(0.0, Double.MAX_VALUE))
    }

    @Test fun `all boiler thresholds must be distinct reachable and representable`() {
        fun profile(cap: Double, first: Double, second: Double, third: Double) =
            HeatConfigLimits.boiler(cap, first, second, third, 1.0, 2.0, 3.0)
        val default = assertNotNull(profile(400.0, 180.0, 260.0, 340.0))
        assertEquals(HeatConfigLimits().boiler, default)
        assertEquals(1, BoilerHeaterLogic.strength(180f, default.tiers))
        assertEquals(2, BoilerHeaterLogic.strength(260f, default.tiers))
        assertEquals(3, BoilerHeaterLogic.strength(340f, default.tiers))
        assertNotNull(profile(400.0, 180.0, 260.0, 400.0))
        assertNull(profile(400.0, 260.0, 180.0, 340.0))
        assertNull(profile(400.0, 180.0, 180.0, 340.0))
        assertNull(profile(400.0, 180.0, Math.nextUp(180.0), 340.0))
        assertNull(profile(400.0, 180.0, 260.0, 410.0))
        assertNull(profile(Double.MAX_VALUE, 180.0, 260.0, 340.0))
    }

    @Test fun `containment capacity covers a unit and an older loaded profile does not mix with a reload`() {
        val loaded = assertNotNull(HeatConfigLimits.containment(100, 80))
        val recreated = assertNotNull(HeatConfigLimits.containment(50, 50))
        assertNull(HeatConfigLimits.containment(49, 50))
        assertNull(HeatConfigLimits.containment(50, 0))
        assertEquals(1, loaded.capacity / loaded.fee)
        assertEquals(1, recreated.capacity / recreated.fee)
        val saved = recreated.restore(80)
        assertEquals(80, saved, "lowered capacity cannot delete already saved FE")
        assertFalse(recreated.hasRoom(saved))
        assertTrue(recreated.hasRoom(saved - recreated.fee))
        assertEquals(0, recreated.restore(-1))
    }
}
