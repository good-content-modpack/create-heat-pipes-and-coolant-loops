package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.HeatConfigLimits
import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.HeatSyncPipeThermalController
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.api.IHeatStorage
import com.goodcontent.heatpipes.api.HeatStateMath
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.Connection
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.world.level.Level
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.util.LazyOptional

class HeatPipeBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(HeatSyncRegistries.HEAT_PIPE_BLOCK_ENTITY.get(), pos, state), HeatBlockEntity, IHaveGoggleInformation, ThermalSurfaceMachine {
    override val thermalOutput = "heat_pipes:heat_pipe"
    private val surface = ThermalSurfaceVariant(this)
    private var heat: Float = neutralHeat()
    private var heatCapability: LazyOptional<IHeatStorage> = LazyOptional.of { this }
    private val heatPublication = HeatPublication()
    override fun defersHeatUpdate(): Boolean = true

    override fun onLoad() {
        super.onLoad()
        (level as? ServerLevel)?.let { HeatSyncPipeThermalController.enroll(it, blockPos) }
    }

    override fun setRemoved() {
        (level as? ServerLevel)?.let { HeatSyncPipeThermalController.unenroll(it, blockPos) }
        super.setRemoved()
    }

    override fun load(tag: CompoundTag) {
        super.load(tag)
        surface.load(tag)
        heat = tag.restoreHeat(HEAT_KEY, neutralHeat(), maxHeat(), minHeat())
    }

    override fun saveAdditional(tag: CompoundTag) {
        super.saveAdditional(tag)
        surface.save(tag)
        tag.putFloat(HEAT_KEY, heat)
    }

    override fun getUpdateTag(): CompoundTag = saveWithoutMetadata()
    override fun handleUpdateTag(tag: CompoundTag) = load(tag)
    override fun onDataPacket(net: Connection, pkt: ClientboundBlockEntityDataPacket) { pkt.tag?.let(::handleUpdateTag) }
    override fun getUpdatePacket(): Packet<ClientGamePacketListener> = ClientboundBlockEntityDataPacket.create(this)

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
        if (!heat.isFinite()) return
        setHeat((this.heat.toDouble() + heat).coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat())
    }

    override fun setHeat(heat: Float) {
        if (!heat.isFinite()) return
        val next = boundedHeat(heat)
        if (next == this.heat) return
        this.heat = next
        changedHeat()
    }

    override fun extractHeat(amount: Float, simulate: Boolean): Float {
        val debit = HeatStateMath.debit(heat, amount, minHeat()) ?: return 0f
        if (!simulate) {
            heat = debit.remaining
            changedHeat()
        }
        return debit.moved
    }

    override fun maxHeat(): Float = surfaceCapacity(HeatSyncConfig.pipeRange())
    private fun surfaceCapacity(range: HeatConfigLimits.PipeRange): Float = maxOf(range.floor, surface.cappedCapacity(range.ceiling))
    override fun getThermalResistance(): Float = surface.resistance()
    override fun applySurface(transfer: Double, envelope: Double, validatedSettings: CompoundTag) {
        surface.apply(transfer, envelope, validatedSettings)
        heat = boundedHeat(heat)
        changedHeat()
    }
    override fun resetSurface() { surface.reset(); changedHeat() }
    override fun storedSurfaceTag(): CompoundTag = surface.storedTag()
    override fun transferRatio(): Float = surface.transferRatio()
    override fun envelopeRatio(): Float = surface.envelopeRatio()

    override fun addToGoggleTooltip(tooltip: MutableList<Component>, isPlayerSneaking: Boolean): Boolean {
        HeatBlockEntity.addToolTips(this, tooltip)
        return true
    }

    private fun changedHeat() {
        setChanged()
        heatPublication.changed()
    }

    private fun serverTick() {
        if ((level?.gameTime ?: 0L) % TRANSFER_INTERVAL == 0L) {
            HeatBlockEntity.transferAround(this, false)
        }
        heatPublication.flush { HeatBlockEntity.trySync(this) }
    }

    internal fun minHeat(): Float = HeatSyncConfig.pipeRange().floor
    override fun heatTransferInterval(): Long = TRANSFER_INTERVAL

    private fun boundedHeat(value: Float): Float {
        val range = HeatSyncConfig.pipeRange()
        val fallback = HeatSyncConfig.absoluteZeroOffset().toFloat().takeUnless(Float::isNaN) ?: range.floor
        return (value.takeIf(Float::isFinite) ?: fallback).coerceIn(range.floor, surfaceCapacity(range))
    }

    private fun neutralHeat(): Float = boundedHeat(HeatSyncConfig.absoluteZeroOffset().toFloat())

    companion object {
        private const val TRANSFER_INTERVAL = 4L
        private const val HEAT_KEY = "Heat"

        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun tick(level: Level, unusedPos: BlockPos, unusedState: BlockState, blockEntity: HeatPipeBlockEntity) {
            if (!level.isClientSide) {
                blockEntity.serverTick()
            }
        }
    }
}
