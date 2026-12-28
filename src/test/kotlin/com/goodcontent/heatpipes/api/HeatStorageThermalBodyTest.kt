package com.goodcontent.heatpipes.api

import com.goodcontent.heatpipes.compat.pneumaticcraft.PneumaticHeatBridge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeatStorageThermalBodyTest {
    private class Tank(initial: Float, private val maximum: Float) : IHeatStorage {
        private var heat = initial
        override fun getHeat() = heat
        override fun getMaxHeat() = maximum
        override fun setHeat(heat: Float) { this.heat = heat }
        override fun addHeat(amount: Float, simulate: Boolean): Float = minOf(amount, maximum - heat).also { if (!simulate) heat += it }
        override fun extractHeat(amount: Float, simulate: Boolean): Float = minOf(amount, heat).also { if (!simulate) heat -= it }
    }

    @Test
    fun `warm native capacity beyond 400 HU is measurable and round-trips`() {
        val tank = Tank(400f, 800f)
        val body = HeatStorageThermalBody(tank)
        assertEquals(400.0, body.remainingHeatCapacityHU())
        assertEquals(400.0, body.insertHeatHU(900.0, true))
        assertEquals(400f, tank.getHeat())
        val pneumatic = PneumaticHeatBridge.HeatSyncPneumaticLogic(body)
        val before = pneumatic.temperature
        pneumatic.addHeat(5.0)
        assertEquals(405f, tank.getHeat())
        assertEquals(5.0 / pneumatic.thermalCapacity, pneumatic.temperature - before, 1e-9)
        assertEquals(95.0, body.insertHeatHU(95.0))
        val reported = body.temperatureKelvin()
        body.setTemperatureKelvin(295.15)
        assertEquals(100f, tank.getHeat())
        body.setTemperatureKelvin(reported)
        assertEquals(500f, tank.getHeat())
    }

    @Test
    fun `pneumatic view reports the configured anchor and uses its slope in both directions`() {
        val tank = Tank(150f, 800f)
        val mapping = HeatStorageThermalBody.Mapping(150.0, 310.0, 0.75)
        val body = HeatStorageThermalBody(tank) { mapping }
        val pneumatic = PneumaticHeatBridge.HeatSyncPneumaticLogic(body) { mapping.ambientKelvin }
        assertEquals(310.0, pneumatic.ambientTemperature)
        assertEquals(310.0, pneumatic.temperature)
        pneumatic.temperature = 350.0
        assertEquals(180f, tank.getHeat())
        pneumatic.addHeat(-15.0)
        assertEquals(330.0, pneumatic.temperature)
        pneumatic.temperature = 270.0
        assertEquals(120f, tank.getHeat())
    }

    @Test
    fun `cold native heat remains measurable and report-write preserves both cold and hot overflow`() {
        val tank = Tank(20f, 400f)
        val body = HeatStorageThermalBody(tank)
        val cold = body.temperatureKelvin()
        assertTrue(cold > 0.0)
        assertEquals(20.0, body.availableHeatHU())
        assertEquals(20.0, body.extractHeatHU(100.0))
        assertEquals(0.0, body.temperatureKelvin(), 1e-9)
        body.setTemperatureKelvin(cold)
        assertEquals(20f, tank.getHeat())
        tank.setHeat(450f)
        assertEquals(0.0, body.insertHeatHU(1.0, true))
        body.setTemperatureKelvin(body.temperatureKelvin())
        assertEquals(450f, tank.getHeat())
    }

    @Test
    fun `edge owner does not reverse cadence when geometry is mirrored`() {
        for ((a, b) in listOf(1L to 2L, 2L to 1L)) {
            assertTrue(HeatBlockEntity.ownsEdge(1L, a, 4L, b))
            assertFalse(HeatBlockEntity.ownsEdge(4L, b, 1L, a))
        }
        assertTrue(HeatBlockEntity.ownsEdge(4L, 1L, 4L, 2L))
        assertFalse(HeatBlockEntity.ownsEdge(4L, 2L, 4L, 1L))
    }
}
