package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.api.IHeatStorage
import com.goodcontent.heatpipes.api.HeatStateMath
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.util.LazyOptional

class ConstantTemperatureBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(HeatSyncRegistries.CONSTANT_TEMPERATURE_BLOCK_ENTITY.get(), pos, state), HeatBlockEntity,
    IHaveGoggleInformation {
    private var heat: Float = targetTemperature(state)
    private var heatCapability: LazyOptional<IHeatStorage> = LazyOptional.of { this }
    private var settlingTick = false
    private val heatPublication = HeatPublication()
    override fun defersHeatUpdate(): Boolean = true

    override fun load(tag: CompoundTag) {
        super.load(tag)
        val setpoint = targetTemperature(blockState)
        val saved = if (tag.contains(HEAT_KEY, Tag.TAG_ANY_NUMERIC.toInt())) tag.getFloat(HEAT_KEY) else setpoint
        heat = HeatStateMath.restore(saved, setpoint, TARGET_TEMPERATURE)
    }

    override fun saveAdditional(tag: CompoundTag) {
        super.saveAdditional(tag)
        tag.putFloat(HEAT_KEY, heat)
    }

    override fun getUpdatePacket(): Packet<ClientGamePacketListener> = ClientboundBlockEntityDataPacket.create(this)

    override fun getUpdateTag(): CompoundTag = saveWithoutMetadata()

    override fun <T : Any> getCapability(cap: Capability<T>, side: Direction?): LazyOptional<T> {
        if (!remove && cap === HeatCapabilities.HEAT) {
            return heatCapability.cast()
        }
        return super.getCapability(cap, side)
    }

    override fun invalidateCaps() {
        super.invalidateCaps()
        heatCapability.invalidate()
    }

    override fun reviveCaps() {
        super.reviveCaps()
        heatCapability = LazyOptional.of { this }
    }

    override fun getHeat(): Float = heat

    override fun addHeat(heat: Float) {
        HeatStateMath.delta(this.heat, heat, TARGET_TEMPERATURE)?.let(::setHeat)
    }

    override fun setHeat(heat: Float) {
        if (!heat.isFinite()) return
        val bounded = HeatStateMath.restore(heat, 0f, TARGET_TEMPERATURE)
        if (bounded == this.heat) return
        this.heat = bounded
        if (!settlingTick) {
            setChanged()
            heatPublication.changed()
        }
    }

    override fun addToGoggleTooltip(tooltip: MutableList<Component>, isPlayerSneaking: Boolean): Boolean {
        HeatBlockEntity.addToolTips(this, tooltip)
        return true
    }

    override fun maxHeat(): Float {
        return TARGET_TEMPERATURE
    }

    private fun serverTick() {
        val previousHeat = heat
        settlingTick = true
        try {
            heat = targetTemperature(blockState)
            HeatBlockEntity.transferAround(this, false)
        } finally {
            settlingTick = false
            if (heat != previousHeat) {
                setChanged()
                heatPublication.changed()
            }
            heatPublication.flush { HeatBlockEntity.trySync(this) }
        }
    }

    private fun targetTemperature(state: BlockState): Float =
        HeatStateMath.restore((state.block as? ConstantTemperatureBlock)?.setpoint ?: 0f, 0f, TARGET_TEMPERATURE)

    companion object {
        private const val HEAT_KEY = "Heat"
        private const val TARGET_TEMPERATURE = 10_000f

        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun tick(level: Level, pos: BlockPos, state: BlockState, blockEntity: ConstantTemperatureBlockEntity) {
            if (!level.isClientSide) {
                blockEntity.serverTick()
            }
        }
    }
}
