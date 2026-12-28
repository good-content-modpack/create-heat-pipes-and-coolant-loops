package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.HeatSyncPipeThermalController
import com.goodcontent.heatpipes.PipeEnrollment
import com.goodcontent.heatpipes.api.IThermalBody
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.ChunkPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeatPublicationTest {
    @Test fun `typed saved heat retains legacy numerics and ignores wrong types`() {
        val data = CompoundTag()
        assertEquals(100f, data.restoreHeat("Heat", 100f, 800f))
        data.putString("Heat", "broken")
        assertEquals(100f, data.restoreHeat("Heat", 100f, 800f))
        data.putInt("Heat", 600)
        data.putFloat("Capacity", 800f)
        assertEquals(600f, data.restoreHeat("Heat", 100f, data.clientHeatCapacity("Capacity")!!))
        assertEquals(400f, data.restoreHeat("Heat", 100f, 400f))
        data.putFloat("Capacity", Float.NaN)
        assertNull(data.clientHeatCapacity("Capacity"))
        data.putFloat("Heat", -400f)
        assertEquals(-200f, data.restoreHeat("Heat", 0f, 600f, -200f))
    }

    @Test fun `pending mutations publish once and countdown needs only boundaries`() {
        val update = HeatPublication()
        val seen = mutableListOf<Int>()
        var heat = 100
        update.flush { error("idle flush") }
        heat += 60; update.changed()
        heat -= 10; update.changed()
        update.flush { seen += heat }
        update.flush { error("second flush") }
        assertEquals(listOf(150), seen)
        assertFalse(fireboxBurnTransition(100, 99))
        assertFalse(fireboxBurnTransition(0, 0))
        assertTrue(fireboxBurnTransition(0, 99))
        assertTrue(fireboxBurnTransition(1, 0))
    }

    @Test fun `surface retains only owned settings`() {
        val surface = ThermalSurfaceVariant(object : ThermalSurfaceMachine {
            override val thermalOutput = "test:surface"
            override fun applySurface(transfer: Double, envelope: Double, validatedSettings: CompoundTag) = Unit
            override fun resetSurface() = Unit
            override fun storedSurfaceTag() = CompoundTag()
            override fun transferRatio() = 1f
            override fun envelopeRatio() = 1f
        })
        val offered = CompoundTag()
        offered.putString("unrelated", "a".repeat(100_000))
        val settings = CompoundTag().also { it.putInt("Rating", 4) }
        offered.put(ThermalSurfaceVariant.SETTINGS_KEY, settings)
        surface.apply(1.25, 0.8, offered)
        settings.putInt("Rating", 9)
        val saved = CompoundTag().also(surface::save)
        assertEquals(saved, surface.storedTag())
        assertFalse(saved.contains("unrelated"))
        assertEquals(4, saved.getCompound(ThermalSurfaceVariant.SETTINGS_KEY).getInt("Rating"))
    }

    @Test fun `unloading a negative chunk does not evict neighboring buckets`() {
        val index = PipeEnrollment()
        val left = BlockPos(-1, 0, -1)
        val leftUpper = left.above()
        val right = BlockPos(0, 0, -1)
        for (pos in listOf(left, leftUpper, right)) index.add(pos)
        index.unload(ChunkPos(left))
        assertFalse(index.contains(left))
        assertFalse(index.contains(leftUpper))
        assertTrue(index.contains(right))
        val encountered = mutableListOf<BlockPos>()
        index.retain { encountered += it; false }
        assertEquals(listOf(right), encountered)
        assertFalse(index.contains(right))
    }

    @Test fun `disabled environment never evaluates its sampling supplier`() {
        for (rate in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY))
            assertNull(HeatSyncPipeThermalController.sampleEnabled<Int>(rate) { error("unnecessary sampling") })
        assertEquals(20, HeatSyncPipeThermalController.sampleEnabled(0.5) { 20 })
    }

    @Test fun `thermal transfer limit rejects invalid amounts and bounds both endpoints`() {
        fun body(temp: Double, max: Double) = object : IThermalBody {
            override fun temperatureKelvin(): Double = temp
            override fun maxTemperatureKelvin(): Double = max
            override fun heatCapacityHUPerK() = 2.0
            override fun insertHeatHU(amount: Double, simulate: Boolean) = 0.0
            override fun extractHeatHU(amount: Double, simulate: Boolean) = 0.0
            override fun setTemperatureKelvin(temperature: Double) = Unit
        }
        val hot = body(8.0, 10.0)
        val warm = body(7.0, 10.0)
        for (amount in listOf(-1.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY))
            assertEquals(0.0, hot.transferLimit(amount, warm))
        assertEquals(6.0, hot.transferLimit(20.0, warm))
        assertEquals(16.0, hot.transferLimit(40.0, body(0.0, 80.0)))
    }
}
