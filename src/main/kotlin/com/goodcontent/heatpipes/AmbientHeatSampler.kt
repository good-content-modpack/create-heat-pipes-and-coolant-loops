package com.goodcontent.heatpipes

import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level

fun interface AmbientHeatSampler {
    fun samplePipeHeat(level: Level, pos: BlockPos): Double?
}

/** Keeps the core thermal controller free of optional Cold Sweat class references. */
object AmbientHeatSampling {
    @Volatile
    private var sampler: AmbientHeatSampler = neutralSampler()

    fun install(sampler: AmbientHeatSampler) {
        this.sampler = sampler
    }

    fun samplePipeHeat(level: Level, pos: BlockPos): Double? =
        sampler.samplePipeHeat(level, pos)?.takeIf(Double::isFinite)

    internal fun resetToNeutral() {
        sampler = neutralSampler()
    }

    private fun neutralSampler(): AmbientHeatSampler = AmbientHeatSampler { _, _ ->
        HeatSyncConfig.absoluteZeroOffset()
    }
}
