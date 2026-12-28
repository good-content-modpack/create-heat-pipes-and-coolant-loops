package com.goodcontent.heatpipes.compat.pneumaticcraft

import com.goodcontent.heatpipes.api.IThermalBody
import com.goodcontent.heatpipes.api.RevivingCapability
import java.nio.file.Files
import java.nio.file.Path
import net.minecraft.core.Direction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PneumaticHeatBridgeTest {
    @Test
    fun `Pneumatic interface delegates heat and preserves thermal policy`() {
        val body = TestThermalBody()
        val exchanger = PneumaticHeatBridge.HeatSyncPneumaticLogic(body)

        assertEquals(295.15, exchanger.temperature, 0.0001)
        assertEquals(16.0, exchanger.thermalResistance, 0.0001)
        assertEquals(0.25, exchanger.thermalCapacity, 0.0001)
        exchanger.thermalCapacity = 99.0
        assertEquals(0.25, exchanger.thermalCapacity, 0.0001)
        assertTrue(exchanger.isSideConnected(Direction.NORTH))
        assertFalse(exchanger.isSideConnected(Direction.UP))

        exchanger.addHeat(5.0)
        assertEquals(5.0, body.heat, 0.0001)
        exchanger.addHeat(-2.0)
        assertEquals(3.0, body.heat, 0.0001)
        exchanger.temperature = 315.15
        assertEquals(315.15, body.temperature, 0.0001)
    }

    @Test
    fun `attachment source never queries a block entity capability`() {
        val source = Files.readString(
            Path.of("src/main/kotlin/com/goodcontent/heatpipes/compat/pneumaticcraft/PneumaticHeatBridge.kt"),
        )
        val attachBody = source.substringAfter("internal fun attachCapabilities")
            .substringBefore("internal class PneumaticHeatProvider")

        assertFalse(attachBody.contains("getCapability"))
        assertTrue(attachBody.contains("as? HeatBlockEntity ?: return"))
    }

    @Test
    fun `sided queries filter at lookup and next valid lookup renews the optional`() {
        val provider = PneumaticHeatBridge.PneumaticHeatProvider(TestThermalBody())
        assertFalse(provider.heatCapability(Direction.UP).isPresent)
        val old = provider.heatCapability(Direction.NORTH)
        assertTrue(old.isPresent)
        assertSame(old, provider.heatCapability(null))
        repeat(2) { provider.invalidate() }
        assertFalse(old.isPresent)
        val fresh = provider.heatCapability(null)
        assertNotSame(old, fresh)
        assertTrue(fresh.isPresent)
        assertFalse(old.isPresent)
    }

    @Test
    fun `shared attached handle resolves once per generation`() {
        var resolves = 0
        val owner = RevivingCapability { ++resolves }
        val first = owner.handle()
        assertEquals(1, first.resolve().orElseThrow())
        assertEquals(1, owner.handle().resolve().orElseThrow())
        owner.invalidate()
        assertFalse(first.isPresent)
        assertEquals(2, owner.handle().resolve().orElseThrow())
        assertFalse(first.isPresent)
    }

    private class TestThermalBody : IThermalBody {
        var heat = 0.0
        var temperature = 295.15

        override fun temperatureKelvin(): Double = temperature
        override fun minTemperatureKelvin(): Double = 0.0
        override fun maxTemperatureKelvin(): Double = 1495.15
        override fun heatCapacityHUPerK(): Double = 0.25
        override fun conductanceHUPerKTick(side: Direction?): Double = 0.0625
        override fun canConnect(side: Direction?): Boolean = side != Direction.UP
        override fun insertHeatHU(amount: Double, simulate: Boolean): Double = amount.also {
            if (!simulate) heat += it
        }
        override fun extractHeatHU(amount: Double, simulate: Boolean): Double = amount.coerceAtMost(heat).also {
            if (!simulate) heat -= it
        }
        override fun setTemperatureKelvin(temperature: Double) {
            this.temperature = temperature
        }
    }
}
