package com.goodcontent.heatpipes

import com.electronwill.nightconfig.core.CommentedConfig
import net.minecraft.core.BlockPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class AmbientSampleAvailabilityTest {
    @Test
    fun `unavailable weather probe leaves non-neutral heat unchanged when other inputs are disabled`() {
        val pos = BlockPos(1000, 70, -40)
        val loaded = WeatherProbeFootprint.isLoaded(pos) { x, z -> x == 62 && z == -3 }
        val unavailable = ColdSweatAmbientSampler.sampleIfAvailable(loaded) { fail("Unloaded weather footprint was sampled") }
        assertNull(unavailable)
        assertNull(ColdSweatAmbientSampler.sampleIfAvailable(true) { Double.NaN })
        assertEquals(35.0, PipeThermalMath.step(35.0, ambientHeat = unavailable, ambientBlendRate = .5,
            networkEqualizationStrength = 0.0, coldSourcePullRate = 0.0, pipeLossPerTick = 0.0,
            minPipeHeat = 0.0, maxPipeHeat = 400.0))
    }

    @Test
    fun `absent emitter is neutral but real stored zero heat is cold`() {
        val spec = HeatSyncConfig.SPEC
        spec.setConfig(CommentedConfig.inMemory().also { spec.correct(it) })
        try {
            assertEquals(0.0, PipeBlockTemp.emission(null, 1.0))
            assertTrue(PipeBlockTemp.emission(0.0, 1.0) < 0)
            assertEquals(HeatSyncConfig.absoluteZeroOffset(), ColdSweatAmbientSampler.sampleIfAvailable(true) { 0.0 })
        } finally {
            spec.setConfig(null)
        }
    }
}
