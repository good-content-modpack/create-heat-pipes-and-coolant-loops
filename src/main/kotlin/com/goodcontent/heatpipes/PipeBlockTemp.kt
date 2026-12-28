package com.goodcontent.heatpipes

import com.momosoftworks.coldsweat.api.temperature.block_temp.BlockTemp
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.content.heat.HeatPipeBlock

class PipeBlockTemp(
    private val effectCap: Double = HeatSyncConfig.pipeBlockTempMaxEffect(),
    range: Double = HeatSyncConfig.pipeBlockTempRange(),
) : BlockTemp(
    -effectCap,
    effectCap,
    Double.NEGATIVE_INFINITY,
    Double.POSITIVE_INFINITY,
    range,
    true
) {
    override fun getTemperature(
        level: Level,
        entity: LivingEntity?,
        state: BlockState,
        pos: BlockPos,
        distance: Double
    ): Double {
        if (ColdSweatAmbientSampler.shouldSuppressPipeBlockTemp()) {
            return 0.0
        }

        return emission(pipeHeat(level, pos), effectCap)
    }

    override fun hasBlock(block: Block): Boolean =
        block is HeatPipeBlock || block.defaultBlockState().`is`(HeatSyncThermalTags.THERMAL_EMITTERS)

    override fun isValid(level: Level, pos: BlockPos, state: BlockState): Boolean =
        (state.block is HeatPipeBlock || state.`is`(HeatSyncThermalTags.THERMAL_EMITTERS)) && pipeHeat(level, pos) != null

    private fun pipeHeat(level: Level, pos: BlockPos): Double? {
        if (!level.isLoaded(pos)) return null
        val blockEntity = level.getBlockEntity(pos) ?: return null
        return blockEntity.getCapability(HeatCapabilities.HEAT).map { it.getHeat().toDouble() }
            .orElseGet { (blockEntity as? PipeHeatProvider)?.pipeHeat }?.takeIf(Double::isFinite)
    }

    companion object {
        internal fun emission(heat: Double?, maxEffect: Double): Double =
            heat?.let { ColdSweatHeatMapper.pipeHeatToColdSweat(it).coerceIn(-maxEffect, maxEffect) } ?: 0.0
    }
}
