package com.goodcontent.heatpipes.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FiniteHeatBoundaryTest {
    @Test fun `saved heat is finite and configured maximum leaves headroom for fire safety`() {
        val max = HeatStateMath.configuredMaximum(Double.MAX_VALUE, 400f)
        assertTrue(max.isFinite() && max > 0f && Float.MAX_VALUE > max)
        assertEquals(400f, HeatStateMath.configuredMaximum(Double.NaN, 400f))
        assertEquals(100f, HeatStateMath.restore(Float.NaN, 100f, 400f))
        assertEquals(0f, HeatStateMath.restore(-50f, 100f, 400f))
        assertEquals(900f, HeatStateMath.restore(900f, 0f, Float.MAX_VALUE))
        assertEquals(400f, HeatStateMath.delta(350f, Float.MAX_VALUE, 400f))
        assertNull(HeatStateMath.delta(350f, Float.NaN, 400f))
    }

    @Test fun `pipe debit cannot report heat that does not fit between stored values`() {
        val current = 100f
        val lower = Math.nextDown(current)
        val step = current - lower
        assertNull(HeatStateMath.debit(current, Float.NaN, 20f))
        assertNull(HeatStateMath.debit(current, Float.POSITIVE_INFINITY, 20f))
        assertNull(HeatStateMath.debit(current, step * .75f, 20f))
        assertEquals(HeatStateMath.Debit(lower, step), HeatStateMath.debit(current, step * 1.75f, 20f))
        assertEquals(HeatStateMath.Debit(20f, 80f), HeatStateMath.debit(current, Float.MAX_VALUE, 20f))
        assertNull(HeatStateMath.debit(20f, 1f, 20f))
    }

    @Test fun `legacy adapter rejects invalid or overflowing offers before accessing storage`() {
        var stored = 100f
        val offers = mutableListOf<Float>()
        val legacy = object : IHeatStorage {
            override fun getHeat() = stored
            override fun getMaxHeat() = 400f
            override fun addHeat(amount: Float, simulate: Boolean): Float { offers += amount; return amount }
            override fun extractHeat(amount: Float, simulate: Boolean): Float { offers += amount; return amount }
            override fun setHeat(heat: Float) { stored = heat }
        }
        val body = HeatStorageThermalBody(legacy)
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.MAX_VALUE, Double.MIN_VALUE, -1.0, 0.0)) {
            assertEquals(0.0, body.insertHeatHU(invalid, true))
            assertEquals(0.0, body.extractHeatHU(invalid, false))
        }
        assertTrue(offers.isEmpty())
        val amount = Math.nextDown(1.0)
        val accepted = body.insertHeatHU(amount, false)
        assertTrue(accepted > 0 && accepted <= amount)
        assertEquals(accepted, offers.single().toDouble())
        body.setTemperatureKelvin(Double.NaN)
        assertEquals(100f, stored)
        body.setTemperatureKelvin(295.15)
        assertEquals(100f, stored)
    }

    @Test fun `invalid capability replies cannot corrupt the remaining heat budget`() {
        val honestOffers = mutableListOf<Double>()
        fun source(reply: (Double) -> Double) = object : IThermalBody {
            override fun temperatureKelvin() = 300.0
            override fun heatCapacityHUPerK() = 1.0
            override fun insertHeatHU(amount: Double, simulate: Boolean) = reply(amount)
            override fun extractHeatHU(amount: Double, simulate: Boolean) = 0.0
            override fun setTemperatureKelvin(temperature: Double) {}
        }
        val remainder = ThermalApi.distributeInto(8.0, listOf(source { Double.NaN }, source { it + 1 }, source { -1.0 },
            source { honestOffers += it; it / 2 }))
        assertEquals(listOf(8.0), honestOffers)
        assertEquals(4.0, remainder)
    }
}
