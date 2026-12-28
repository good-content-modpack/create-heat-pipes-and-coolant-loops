package com.goodcontent.heatpipes.api

import com.goodcontent.heatpipes.HeatSyncMod
import com.simibubi.create.foundation.utility.CreateLang
import com.goodcontent.heatpipes.content.heat.ThermalSurfaceMachine
import net.minecraft.ChatFormatting
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.world.level.block.entity.BlockEntity
import kotlin.math.min

/** Adapters that publish their own committed writes, even outside the mapped heat window. */
internal interface SelfPublishingHeatStorage

interface HeatBlockEntity : IHeatStorage {
    override fun getHeat(): Float
    fun maxHeat(): Float
    fun addHeat(heat: Float)
    override fun setHeat(heat: Float)

    override fun getMaxHeat(): Float = maxHeat()

    override fun addHeat(amount: Float, simulate: Boolean): Float {
        if (!amount.isFinite() || amount <= 0f) return 0f
        val room = maxHeat() - getHeat()
        if (!room.isFinite() || room <= 0f) return 0f
        val accepted = min(amount, room)
        if (!simulate && accepted > 0f) {
            addHeat(accepted)
        }
        return accepted
    }

    override fun extractHeat(amount: Float, simulate: Boolean): Float {
        if (!amount.isFinite() || amount <= 0f) return 0f
        val heat = getHeat()
        if (!heat.isFinite() || heat <= 0f) return 0f
        val extracted = min(amount, heat)
        if (!simulate && extracted > 0f) {
            setHeat(getHeat() - extracted)
        }
        return extracted
    }

    fun heatTransferInterval(): Long = 1L
    /** True when the owner batches committed heat writes for its own server ticker. */
    fun defersHeatUpdate(): Boolean = false

    override fun canConnect(side: Direction?): Boolean = true
    override fun canAdd(side: Direction?): Boolean = canConnect(side)
    override fun canExtract(side: Direction?): Boolean = canConnect(side)

    companion object {
        private const val DEFAULT_TRANSFER_RATE = 80f
        private const val OVERHEAT_LIMIT_FACTOR = 1.25f

        @JvmStatic
        fun transferAround(source: HeatBlockEntity) = transferAround(source, true)

        /** Machines with independent tick changes publish their final state once after exchange. */
        internal fun transferAround(source: HeatBlockEntity, syncSource: Boolean) {
            val sourceEntity = source as? BlockEntity ?: return
            val level = sourceEntity.level ?: return
            transferAround(source, level::isLoaded, level::getBlockEntity, { entity ->
                if ((entity as? HeatBlockEntity)?.defersHeatUpdate() != true) trySync(entity)
            }, syncSource)
        }

        /** Production exchange with injectable world access and sync for native behavioral tests. */
        internal fun transferAround(
            source: HeatBlockEntity,
            isLoaded: (net.minecraft.core.BlockPos) -> Boolean,
            getNeighbor: (net.minecraft.core.BlockPos) -> BlockEntity?,
            sync: (BlockEntity) -> Unit,
            syncSource: Boolean = true,
        ) {
            val sourceEntity = source as? BlockEntity ?: return
            if (sourceEntity.level == null) return
            val initialHeat = source.getHeat()
            for (direction in Direction.values()) {
                // A one-way input may receive heat from a hotter neighbour even when
                // it cannot extract on this side; direction is checked after the gradient.
                if (!source.canExtract(direction) && !source.canAdd(direction)) continue
                val neighborPos = sourceEntity.blockPos.relative(direction)
                if (!isLoaded(neighborPos)) continue
                val targetEntity = getNeighbor(neighborPos) ?: continue
                // The faster native ticker owns a mixed-cadence edge, regardless of orientation.
                // Position breaks ties only; external capabilities don't run this settlement loop.
                if (targetEntity is HeatBlockEntity && !ownsEdge(
                        source.heatTransferInterval(), sourceEntity.blockPos.asLong(),
                        targetEntity.heatTransferInterval(), targetEntity.blockPos.asLong(),
                    )) continue
                targetEntity.getCapability(HeatCapabilities.HEAT, direction.opposite).ifPresent { target ->
                    val sourceHeatBefore = source.getHeat()
                    val targetHeatBefore = target.getHeat()
                    if (!sourceHeatBefore.isFinite() || !targetHeatBefore.isFinite()) return@ifPresent
                    if (sourceHeatBefore > targetHeatBefore) {
                        if (!source.canExtract(direction) || !target.canAdd(direction.opposite)) return@ifPresent
                        val delta = sourceHeatBefore - targetHeatBefore
                        val transfer = min(DEFAULT_TRANSFER_RATE, delta / transferResistance(source, target))
                        settleHeat(source, target, transfer, direction)
                        if (target !is SelfPublishingHeatStorage && target.getHeat() != targetHeatBefore) sync(targetEntity)
                        return@ifPresent
                    }

                    if (targetHeatBefore == sourceHeatBefore) return@ifPresent
                    if (!target.canExtract(direction.opposite) || !source.canAdd(direction)) return@ifPresent
                    val delta = targetHeatBefore - sourceHeatBefore
                    val transfer = min(DEFAULT_TRANSFER_RATE, delta / transferResistance(target, source))
                    settleHeat(target, source, transfer, direction.opposite)
                    if (target !is SelfPublishingHeatStorage && target.getHeat() != targetHeatBefore) sync(targetEntity)
                }
            }
            if (syncSource && source.getHeat() != initialHeat) sync(sourceEntity)
        }

        internal fun ownsEdge(ownInterval: Long, ownPosition: Long, peerInterval: Long, peerPosition: Long): Boolean =
            ownInterval < peerInterval || (ownInterval == peerInterval && ownPosition < peerPosition)

        /** The first mutation must be on the owned end of the edge so it can be reversed.
         * An external sender may be extract-only, or accept deposits without guaranteeing a refund.
         */
        internal fun settleHeat(from: IHeatStorage, into: IHeatStorage, requested: Float, fromSide: Direction? = null): Float {
            if (!requested.isFinite() || requested <= 0f || !from.canExtract(fromSide)) return 0f
            if (from !is HeatBlockEntity && into !is HeatBlockEntity) return 0f
            val available = finiteTransfer(from.extractHeat(requested, true), requested) ?: return 0f
            if (available == 0f) return 0f
            val room = finiteTransfer(into.addHeat(available, true), available) ?: return 0f
            if (room == 0f) return 0f
            if (from !is HeatBlockEntity) return receiveExternal(from, into as HeatBlockEntity, room)

            val extracted = finiteTransfer(from.extractHeat(room, false), room) ?: return 0f
            if (extracted == 0f) return 0f
            val accepted = finiteTransfer(into.addHeat(extracted, false), extracted) ?: return 0f
            if (accepted < extracted) {
                // Native state may legitimately sit above normal fill capacity during an overheat episode.
                val refund = extracted - accepted
                val before = from.getHeat()
                if (before.isFinite() && (before + refund).isFinite()) from.setHeat(before + refund)
                val restored = from.getHeat() - before
                if (finiteTransfer(restored, refund) != refund)
                    HeatSyncMod.LOGGER.debug("Native heat storage did not restore the full rejected amount: {} of {}", restored, refund)
            }
            return accepted
        }

        private fun receiveExternal(from: IHeatStorage, into: HeatBlockEntity, offered: Float): Float {
            val before = into.getHeat()
            if (!before.isFinite()) return 0f
            var extracted = 0f
            try {
                into.addHeat(offered, false)
                val debit = finiteTransfer(into.getHeat() - before, offered) ?: return 0f
                if (debit == 0f) return 0f
                extracted = finiteTransfer(from.extractHeat(debit, false), debit) ?: return 0f
                return extracted
            } finally {
                val settled = before + extracted
                if (into.getHeat() != settled) into.setHeat(settled)
            }
        }

        private fun finiteTransfer(moved: Float, offered: Float): Float? = moved.takeIf { it.isFinite() && it in 0f..offered }

        // Keep every existing non-variant transfer denominator unchanged. A rated surface
        // contributes on both sides of an edge, but cannot bypass the 80-unit native cap.
        private fun transferResistance(from: IHeatStorage, into: IHeatStorage): Float {
            val receiving = into.getThermalResistance().coerceAtLeast(0f)
            val rated = (from is ThermalSurfaceMachine && from.transferRatio() != 1f) ||
                (into is ThermalSurfaceMachine && into.transferRatio() != 1f)
            if (!rated) return 1f + receiving
            val outgoing = from.getThermalResistance().coerceAtLeast(0f)
            return 1f + (outgoing + receiving) / 2f
        }

        @JvmStatic
        fun trySync(entity: BlockEntity) {
            val level = entity.level ?: return
            if (level.isClientSide) return
            level.sendBlockUpdated(entity.blockPos, entity.blockState, entity.blockState, 3)
        }

        @JvmStatic
        fun handleOverheat(source: HeatBlockEntity) {
            if (source.getHeat() > source.maxHeat() * OVERHEAT_LIMIT_FACTOR) {
                source.setHeat(source.maxHeat())
            }
        }

        @JvmStatic
        fun addToolTips(storage: IHeatStorage, tooltip: MutableList<Component>) {
            CreateLang.translate("tooltip.heat_pipes.heat", storage.getHeat().toInt(), storage.getMaxHeat().toInt())
                .style(ChatFormatting.GRAY)
                .forGoggles(tooltip)
        }
    }
}
