package com.goodcontent.heatpipes

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState

object PipeThermalSourceResolver {
    private val DIRECTIONS: Array<Direction> = Direction.values()

    fun resolveAdjacentAverageTargetHeat(level: Level, pos: BlockPos): Double? =
        resolveAdjacentAverageTargetHeat(pos, level::isLoaded, level::getBlockState)

    /** Shared resolver for the live world and unloaded-neighbor native guard checks. */
    internal fun resolveAdjacentAverageTargetHeat(
        pos: BlockPos, isLoaded: (BlockPos) -> Boolean, getState: (BlockPos) -> BlockState,
    ): Double? = averageTargetHeat(DIRECTIONS.asSequence().mapNotNull { direction ->
        val neighborPos = pos.relative(direction)
        if (isLoaded(neighborPos)) targetHeatFor(getState(neighborPos)) else null
    })

    internal fun averageTargetHeat(targets: Sequence<Double>): Double? {
        var average = 0.0
        var count = 0
        for (target in targets) {
            if (!target.isFinite() || target < 0.0) continue
            count++
            average += (target - average) / count
        }
        return if (count == 0) null else average
    }

    fun targetHeatFor(state: BlockState): Double? = when {
        state.`is`(Blocks.BLUE_ICE) -> HeatSyncConfig.blueIceSourceHeat()
        state.`is`(Blocks.PACKED_ICE) -> HeatSyncConfig.packedIceSourceHeat()
        state.`is`(Blocks.ICE) -> HeatSyncConfig.iceSourceHeat()
        state.`is`(HeatSyncThermalTags.PIPE_COLD_SOURCES) -> HeatSyncConfig.taggedColdSourceDefaultHeat()
        else -> null
    }
}
