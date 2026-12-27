package com.goodcontent.heatpipes.content.energy

import appeng.api.config.Actionable
import appeng.api.networking.GridHelper
import appeng.api.networking.IGridNode
import appeng.api.networking.IGridNodeListener
import appeng.api.networking.IInWorldGridNodeHost
import appeng.api.networking.IManagedGridNode
import appeng.api.util.AECableType
import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncAe2Registries
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.api.IHeatStorage
import com.goodcontent.heatpipes.api.impossible.ImpossibleMatterCapabilities
import com.goodcontent.heatpipes.api.impossible.IImpossibleMatterSource
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.common.util.LazyOptional
import net.minecraftforge.energy.EnergyStorage
import java.util.EnumSet

class ImpossibleMatterTransducerBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(HeatSyncAe2Registries.IMPOSSIBLE_TRANSDUCER_BLOCK_ENTITY.get(), pos, state),
    HeatBlockEntity,
    IHaveGoggleInformation,
    IInWorldGridNodeHost {

    private val mainNode: IManagedGridNode = GridHelper.createManagedNode(
        this,
        IGridNodeListener { owner: ImpossibleMatterTransducerBlockEntity, _: IGridNode -> owner.setChanged() },
    )
        // Only an in-world node discovers adjacent AE2 cells and cables.
        .setInWorldNode(true)
        .setExposedOnSides(EnumSet.allOf(Direction::class.java))
        .setIdlePowerUsage(0.0)

    private var unbinding = false
    private val containment = HeatSyncConfig.transducerContainment()
    private val feStorage = object : EnergyStorage(containment.capacity) {
        fun restoreStored(amount: Int) { energy = containment.restore(amount) }
        fun settleContainment(amount: Int): Int = super.extractEnergy(amount, false)

        override fun receiveEnergy(maxReceive: Int, simulate: Boolean): Int {
            if (unbinding || maxReceive <= 0 || !containment.hasRoom(energyStored)) return 0
            val received = super.receiveEnergy(maxReceive, simulate)
            if (!simulate && received > 0) { setChanged(); HeatBlockEntity.trySync(this@ImpossibleMatterTransducerBlockEntity) }
            return received
        }

        override fun extractEnergy(maxExtract: Int, simulate: Boolean): Int {
            if (unbinding || maxExtract <= 0) return 0
            val extracted = super.extractEnergy(maxExtract, simulate)
            if (!simulate && extracted > 0) { setChanged(); HeatBlockEntity.trySync(this@ImpossibleMatterTransducerBlockEntity) }
            return extracted
        }
    }
    private var heat = AMBIENT_HEAT
    private var pendingAe = 0.0
    private var pendingAeBlocked = false
    private var heatCapability: LazyOptional<IHeatStorage> = LazyOptional.of { this }
    private var feCapability: LazyOptional<EnergyStorage> = LazyOptional.of { feStorage }

    override fun onLoad() {
        super.onLoad()
        val currentLevel = level
        if (currentLevel != null && !currentLevel.isClientSide) {
            mainNode.setVisualRepresentation(HeatSyncAe2Registries.IMPOSSIBLE_TRANSDUCER_ITEM.get())
            mainNode.create(currentLevel, blockPos)
        }
    }

    override fun setRemoved() {
        mainNode.destroy()
        super.setRemoved()
    }

    override fun load(tag: CompoundTag) {
        super.load(tag)
        heat = tag.getFloat(HEAT_KEY).takeIf(Float::isFinite)?.coerceAtLeast(0f) ?: AMBIENT_HEAT
        pendingAe = tag.getDouble(PENDING_AE_KEY).takeIf(Double::isFinite)?.coerceAtLeast(0.0) ?: 0.0
        pendingAeBlocked = pendingAe > 0 && tag.getBoolean(AE_SETTLEMENT_BLOCKED_KEY)
        feStorage.restoreStored(tag.getInt(FE_KEY))
        mainNode.loadFromNBT(tag.getCompound(GRID_NODE_KEY))
    }

    override fun saveAdditional(tag: CompoundTag) {
        super.saveAdditional(tag)
        tag.putFloat(HEAT_KEY, heat)
        tag.putDouble(PENDING_AE_KEY, pendingAe)
        if (pendingAeBlocked) tag.putBoolean(AE_SETTLEMENT_BLOCKED_KEY, true)
        tag.putInt(FE_KEY, feStorage.energyStored)
        val nodeTag = CompoundTag()
        mainNode.saveToNBT(nodeTag)
        tag.put(GRID_NODE_KEY, nodeTag)
    }

    override fun getUpdateTag(): CompoundTag = saveWithoutMetadata()
    override fun getUpdatePacket(): Packet<ClientGamePacketListener> = ClientboundBlockEntityDataPacket.create(this)

    override fun <T : Any> getCapability(cap: Capability<T>, side: Direction?): LazyOptional<T> = when {
        !remove && cap === HeatCapabilities.HEAT -> heatCapability.cast()
        !remove && cap === ForgeCapabilities.ENERGY -> feCapability.cast()
        else -> super.getCapability(cap, side)
    }

    override fun invalidateCaps() {
        super.invalidateCaps()
        heatCapability.invalidate()
        feCapability.invalidate()
    }

    override fun reviveCaps() {
        super.reviveCaps()
        heatCapability = LazyOptional.of { this }
        feCapability = LazyOptional.of { feStorage }
    }

    override fun getGridNode(side: Direction?): IGridNode? = mainNode.node
    override fun getCableConnectionType(side: Direction?): AECableType = AECableType.SMART

    override fun getHeat(): Float = heat
    override fun maxHeat(): Float = HeatSyncConfig.transducerMaxHeat()

    override fun addHeat(heat: Float) {
        if (heat.isFinite()) setHeat((this.heat.toDouble() + heat).coerceIn(0.0, Float.MAX_VALUE.toDouble()).toFloat())
    }

    override fun setHeat(heat: Float) {
        if (!heat.isFinite()) return
        val next = heat.coerceAtLeast(0f)
        if (next != this.heat) {
            this.heat = next
            setChanged()
        }
    }

    override fun addToGoggleTooltip(tooltip: MutableList<Component>, isPlayerSneaking: Boolean): Boolean {
        HeatBlockEntity.addToolTips(this, tooltip)
        return true
    }

    private fun injectPending(): Boolean {
        if (pendingAeBlocked) return false
        if (pendingAe <= 0.0) return true
        val grid = mainNode.grid ?: return false
        val retained = try {
            EnergyLadderMath.retainedAfterInjection(pendingAe, grid.energyService.injectPower(pendingAe, Actionable.MODULATE))
        } catch (invalid: RuntimeException) {
            null
        }
        if (retained == null) {
            // Cannot know how much the grid committed. Quarantine rather than repeatedly injecting the same AE.
            pendingAeBlocked = true
            setChanged()
            HeatSyncMod.LOGGER.warn("Transducer at {} retained unsettled AE after an invalid grid response", blockPos)
            return false
        }
        if (retained != pendingAe) {
            pendingAe = retained
            setChanged()
        }
        return pendingAe <= MIN_AE
    }

    private fun source(): IImpossibleMatterSource? {
        val currentLevel = level ?: return null
        for (direction in Direction.values()) {
            val neighborPos = blockPos.relative(direction)
            if (!currentLevel.isLoaded(neighborPos)) continue
            val neighbor = currentLevel.getBlockEntity(neighborPos) ?: continue
            val source = neighbor.getCapability(ImpossibleMatterCapabilities.SOURCE, direction.opposite)
            if (source.isPresent) return source.orElseThrow { IllegalStateException("Impossible source disappeared") }
        }
        return null
    }

    private fun serverTick() {
        val previousHeat = heat
        val previousPending = pendingAe
        val previousFe = feStorage.energyStored
        try {
            HeatBlockEntity.transferAround(this, false)
            if (meltIfUnsafe() || !injectPending()) return
            val grid = mainNode.grid ?: return
            val source = source() ?: return
            val fePerUnit = containment.fee
            val plan = EnergyLadderMath.exactUnbinding(
                storedFe = feStorage.energyStored,
                fePerUnit = fePerUnit,
                unitsPerTick = HeatSyncConfig.transducerUnitsPerTick(),
                preview = { source.unbind(it, true) },
                gridDemand = { grid.energyService.getEnergyDemand(it) },
            ) ?: return
            if (feStorage.energyStored.toLong() / fePerUnit < plan.request) return

            // No other owner may debit the reserved FE while the source is committing. Charge only actual units.
            unbinding = true
            val actual = try {
                source.unbind(plan.request, false).also { result ->
                    feStorage.settleContainment(EnergyLadderMath.committedFe(result.units(), plan.request, fePerUnit))
                }
            } finally { unbinding = false }
            if (actual.units() <= 0) return
            if (actual.units() > plan.quote.units() || actual.ae() > plan.quote.ae() + MIN_AE || actual.heat() > plan.quote.heat())
                HeatSyncMod.LOGGER.warn("Impossible matter source at transducer {} exceeded its quote; retaining committed yield", blockPos)

            pendingAe += actual.ae()
            addHeat(actual.heat())
            setChanged()
            injectPending()
            meltIfUnsafe()
        } finally {
            // Exchange, FE containment and source-owned unbinding can change this machine
            // independently; a quiet isolated transducer must not emit idle packets.
            if (!isRemoved && (heat != previousHeat || pendingAe != previousPending ||
                    feStorage.energyStored != previousFe)) HeatBlockEntity.trySync(this)
        }
    }

    private fun meltIfUnsafe(): Boolean {
        if (heat <= maxHeat()) return false
        level?.setBlockAndUpdate(blockPos, Blocks.LAVA.defaultBlockState())
        return true
    }

    companion object {
        private const val AMBIENT_HEAT = 100f
        private const val MIN_AE = 0.000_001
        private const val HEAT_KEY = "Heat"
        private const val FE_KEY = "ContainmentFE"
        private const val PENDING_AE_KEY = "PendingAE"
        private const val AE_SETTLEMENT_BLOCKED_KEY = "PendingAEUncertain"
        private const val GRID_NODE_KEY = "GridNode"

        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun tick(level: Level, pos: BlockPos, state: BlockState, blockEntity: ImpossibleMatterTransducerBlockEntity) {
            if (!level.isClientSide) blockEntity.serverTick()
        }
    }
}
