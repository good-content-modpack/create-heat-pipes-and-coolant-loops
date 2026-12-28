package com.goodcontent.heatpipes.compat.powergrid

import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.IHeatStorage
import com.goodcontent.heatpipes.api.SelfPublishingHeatStorage
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour
import net.minecraft.core.Direction
import net.minecraft.world.level.block.entity.BlockEntity
import org.patryk3211.powergrid.electricity.base.ThermalBehaviour
import kotlin.math.min

class PowerGridHeatStorage(private val blockEntity: BlockEntity) : IHeatStorage, SelfPublishingHeatStorage {
    private fun thermal(): ThermalBehaviour? = findThermal(blockEntity)

    companion object {
        internal fun findThermal(blockEntity: BlockEntity): ThermalBehaviour? {
            val level = blockEntity.level ?: return null
            val pos = blockEntity.blockPos
            if (blockEntity.isRemoved || !level.isLoaded(pos) || level.getBlockEntity(pos) !== blockEntity) return null
            return BlockEntityBehaviour.get(blockEntity, ThermalBehaviour.TYPE)
        }
    }

    private fun heatRange() = PowerGridHeatMappingMath.heatRange(HeatSyncConfig.pipeMinHeat(), HeatSyncConfig.powerGridMaxHeat())

    override fun getHeat(): Float {
        val range = heatRange()
        return thermal()?.let { mappedHeat(it, range) } ?: HeatSyncConfig.powerGridAmbientHeat().toFloat().let {
            if (it.isNaN()) range.start else it.coerceIn(range)
        }
    }

    private fun mappedHeat(thermal: ThermalBehaviour, range: ClosedFloatingPointRange<Float>): Float {
        return PowerGridHeatMappingMath.temperatureToHeat(
            temperatureC = thermal.temperature,
            ambientTemperatureC = HeatSyncConfig.powerGridAmbientTemperature(),
            ambientHeat = HeatSyncConfig.powerGridAmbientHeat(),
            heatPerDegreeC = HeatSyncConfig.powerGridHeatPerDegree(),
            range = range
        )
    }

    override fun getMaxHeat(): Float = heatRange().endInclusive

    override fun getThermalCapacity(): Float = getMaxHeat()

    override fun getThermalResistance(): Float = 1.0f

    override fun canConnect(side: Direction?): Boolean = thermal() != null

    override fun canAdd(side: Direction?): Boolean = canConnect(side)

    override fun canExtract(side: Direction?): Boolean = canConnect(side)

    override fun addHeat(amount: Float, simulate: Boolean): Float = transfer(amount, simulate, adding = true)

    override fun extractHeat(amount: Float, simulate: Boolean): Float = transfer(amount, simulate, adding = false)

    private fun transfer(amount: Float, simulate: Boolean, adding: Boolean): Float {
        if (!amount.isFinite() || amount <= 0f) return 0f
        val thermal = thermal() ?: return 0f
        val range = heatRange()
        val heat = mappedHeat(thermal, range)
        val available = if (adding) range.endInclusive - heat else heat - range.start
        val moved = min(amount, available.coerceAtLeast(0f))
        val next = PowerGridHeatMappingMath.applyHeatDelta(
            thermal.temperature, if (adding) moved else -moved, HeatSyncConfig.powerGridHeatPerDegree()
        )
        if (!next.isFinite() || next == thermal.temperature) return 0f
        if (!simulate) {
            thermal.temperature = next
            changed()
        }
        return moved
    }

    override fun setHeat(heat: Float) {
        if (!heat.isFinite()) return
        val thermal = thermal() ?: return
        val clampedHeat = heat.coerceIn(heatRange())
        val next = PowerGridHeatMappingMath.heatToTemperature(
            heat = clampedHeat,
            ambientTemperatureC = HeatSyncConfig.powerGridAmbientTemperature(),
            ambientHeat = HeatSyncConfig.powerGridAmbientHeat(),
            heatPerDegreeC = HeatSyncConfig.powerGridHeatPerDegree()
        )
        if (!next.isFinite() || next == thermal.temperature) return
        thermal.temperature = next
        changed()
    }

    private fun changed() {
        blockEntity.setChanged()
        HeatBlockEntity.trySync(blockEntity)
    }
}
