package com.goodcontent.heatpipes.content.coolant

import com.goodcontent.heatpipes.api.event.CoolantRecoveryEvent
import com.goodcontent.heatpipes.api.event.CoolantSafetyEvent
import com.goodcontent.heatpipes.diagnostics.PlaytestDiagnostics
import com.goodcontent.heatpipes.diagnostics.PlaytestLog

import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.api.IHeatStorage
import com.goodcontent.heatpipes.content.heat.ThermalSurfaceMachine
import com.goodcontent.heatpipes.content.heat.ThermalSurfaceVariant
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation
import com.simibubi.create.foundation.utility.CreateLang
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.server.level.ServerPlayer
import java.util.UUID
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.common.util.LazyOptional
import net.minecraftforge.fluids.FluidStack
import net.minecraftforge.fluids.capability.IFluidHandler
import net.minecraftforge.fluids.capability.templates.FluidTank
import net.minecraftforge.registries.ForgeRegistries

class CoolantExchangerBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(HeatSyncRegistries.COOLANT_EXCHANGER_BLOCK_ENTITY.get(), pos, state), HeatBlockEntity,
    IHaveGoggleInformation, ThermalSurfaceMachine {
    override val thermalOutput = "heat_pipes:coolant_exchanger"
    private val surface = ThermalSurfaceVariant(this)
    private var heat: Float = 0f
    private var tickCounter: Long = 0L
    private val safety = CoolantSafetyState()
    private var operator: UUID? = null
    private var lastObservationReason: String? = null

    fun configuredBy(player: UUID) { operator = player; setChanged() }

    private val tank = object : FluidTank(TANK_CAPACITY) {
        override fun isFluidValid(stack: FluidStack): Boolean {
            val fluidId = ForgeRegistries.FLUIDS.getKey(stack.fluid)
            return stack.isEmpty || (fluidId != null && LiquidCoolantManager.supported(fluidId))
        }

        override fun onContentsChanged() {
            setChanged()
            sendData()
        }
    }

    private var fluidCapability: LazyOptional<IFluidHandler> = LazyOptional.of { tank }
    private var heatCapability: LazyOptional<IHeatStorage> = LazyOptional.of { this }

    override fun load(tag: CompoundTag) {
        super.load(tag)
        surface.load(tag)
        heat = tag.getFloat(HEAT_KEY).takeIf(Float::isFinite)?.coerceAtLeast(ABSOLUTE_ZERO) ?: ABSOLUTE_ZERO
        tickCounter = tag.getLong(TICK_KEY)
        operator = if (tag.hasUUID(OPERATOR_KEY)) tag.getUUID(OPERATOR_KEY) else null
        safety.restore(tag.getString(EPISODE_KEY), if (tag.hasUUID(PLAYER_KEY)) tag.getUUID(PLAYER_KEY) else null)
        tank.readFromNBT(tag.getCompound(TANK_KEY))
    }

    override fun saveAdditional(tag: CompoundTag) {
        super.saveAdditional(tag)
        surface.save(tag)
        tag.putFloat(HEAT_KEY, heat)
        tag.putLong(TICK_KEY, tickCounter)
        operator?.let { tag.putUUID(OPERATOR_KEY, it) }
        safety.pending?.let {
            tag.putString(EPISODE_KEY, it.token)
            tag.putUUID(PLAYER_KEY, it.owner)
        }
        tag.put(TANK_KEY, tank.writeToNBT(CompoundTag()))
    }

    override fun getUpdateTag(): CompoundTag = saveWithoutMetadata()

    override fun handleUpdateTag(tag: CompoundTag) {
        load(tag)
    }

    override fun getUpdatePacket(): Packet<ClientGamePacketListener> = ClientboundBlockEntityDataPacket.create(this)

    override fun <T : Any> getCapability(cap: Capability<T>, side: Direction?): LazyOptional<T> {
        if (!remove && cap === ForgeCapabilities.FLUID_HANDLER) {
            return fluidCapability.cast()
        }
        if (!remove && cap === HeatCapabilities.HEAT) {
            return heatCapability.cast()
        }
        return super.getCapability(cap, side)
    }

    override fun invalidateCaps() {
        super.invalidateCaps()
        fluidCapability.invalidate()
        heatCapability.invalidate()
    }

    override fun reviveCaps() {
        super.reviveCaps()
        fluidCapability = LazyOptional.of { tank }
        heatCapability = LazyOptional.of { this }
    }

    override fun getHeat(): Float = heat

    override fun addHeat(heat: Float) {
        if (heat.isFinite()) setHeat((this.heat.toDouble() + heat).coerceIn(0.0, Float.MAX_VALUE.toDouble()).toFloat())
    }

    override fun setHeat(heat: Float) {
        if (!heat.isFinite()) return
        val next = heat.coerceAtLeast(ABSOLUTE_ZERO)
        if (next == this.heat) return
        this.heat = next
        setChanged()
    }

    override fun maxHeat(): Float = surface.cappedCapacity(INTERNAL_HEAT_BUFFER)
    override fun getThermalResistance(): Float = surface.resistance()
    override fun applySurface(transfer: Double, envelope: Double, validatedSettings: CompoundTag) {
        surface.apply(transfer, envelope, validatedSettings)
        // Overheat remains observable for the existing coolant safety/owner episode.
        setChanged()
    }
    override fun resetSurface() { surface.reset(); setChanged() }
    override fun storedSurfaceTag(): CompoundTag = surface.storedTag()
    override fun transferRatio(): Float = surface.transferRatio()
    override fun envelopeRatio(): Float = surface.envelopeRatio()

    override fun addToGoggleTooltip(tooltip: MutableList<Component>, isPlayerSneaking: Boolean): Boolean {
        HeatBlockEntity.addToolTips(this, tooltip)
        super<IHaveGoggleInformation>.containedFluidTooltip(tooltip, isPlayerSneaking, fluidCapability)
        val stack = tank.fluid
        if (!stack.isEmpty) {
            val fluidId = ForgeRegistries.FLUIDS.getKey(stack.fluid) ?: return true
            val definition = LiquidCoolantManager.find(fluidId)
            if (definition != null) {
                val modeKey = if (definition.matchesCold(fluidId)) {
                    "tooltip.heat_pipes.mode.heating"
                } else {
                    "tooltip.heat_pipes.mode.cooling"
                }
                CreateLang.translate(modeKey)
                    .style(ChatFormatting.GRAY)
                    .forGoggles(tooltip)
            }
        }
        return true
    }

    private fun serverTick() {
        tickCounter++
        observeSafety()
        val convertedBeforeTransfer = processFluid()
        val networkTick = tickCounter % NETWORK_TRANSFER_INTERVAL == 0L
        if (networkTick) {
            HeatBlockEntity.transferAround(this)
            observeSafety()
        }

        // At most one conversion per tick, even when network transfer changes the heat buffer.
        val converted = convertedBeforeTransfer || processFluid()
        if (networkTick) {
            // Evaluate the existing overheat limit against the final state, not whether any fluid moved.
            HeatBlockEntity.handleOverheat(this)
            observeSafety()
            HeatBlockEntity.trySync(this)
        } else if (converted) {
            sendData()
        }
    }

    private fun observeSafety(beforeCooling: Float? = null) {
        val serverLevel = level as? net.minecraft.server.level.ServerLevel ?: return
        val limit = maxHeat()
        if (heat > limit) {
            val started = safety.begin(heat, limit, operator) { "$operator:heat:${blockPos.asLong()}:${UUID.randomUUID()}" } ?: return
            setChanged()
            serverLevel.server.playerList.getPlayer(started.owner)?.let { player ->
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(CoolantSafetyEvent(
                    player, blockPos, started.token, CoolantSafetyEvent.Stage.EXCESS_HEAT_OBSERVED,
                ))
            }
            return
        }
        if (safety.pending == null) return
        val completed = safety.resolve(heat, limit, beforeCooling)
        setChanged() // Retire the episode before any save or reentrant subscriber can observe it.
        if (completed == null) return
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(
            CoolantRecoveryEvent(serverLevel, completed.owner, blockPos, completed.token))
        serverLevel.server.playerList.getPlayer(completed.owner)?.let { player ->
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(CoolantSafetyEvent(
                player, blockPos, completed.token, CoolantSafetyEvent.Stage.SAFE_AFTER_COOLANT_EXCHANGE,
            ))
        }
    }

    private fun processFluid(): Boolean {
        val stack = tank.fluid
        if (stack.isEmpty) {
            observeFluid("empty_tank", "deferred")
            return false
        }

        val fluidId = ForgeRegistries.FLUIDS.getKey(stack.fluid) ?: run { observeFluid("unregistered_fluid", "rejected"); return false }
        val definition = LiquidCoolantManager.find(fluidId) ?: run { observeFluid("unsupported_fluid", "rejected"); return false }
        val amount = stack.amount
        val beforeHeat = heat

        val exchange = CoolantExchangeLogic.computeExchange(
            fluidId = fluidId,
            amount = amount,
            currentHeat = heat,
            maxHeat = maxHeat(),
            definition = definition,
        ) ?: run { observeFluid("no_exchange", "deferred"); return false }
        val converted = resolveFluid(exchange.targetFluid) ?: run { observeFluid("unknown_target_fluid", "rejected"); return false }
        tank.setFluid(FluidStack(converted, amount))
        heat = exchange.resultingHeat
        setChanged()
        observeFluid("converted", "applied", fluidId, exchange.targetFluid, amount, beforeHeat)
        observeSafety(beforeHeat.takeIf { definition.matchesCold(fluidId) })
        return true
    }

    private fun observeFluid(reason: String, result: String, source: ResourceLocation? = null,
                             target: ResourceLocation? = null, amount: Int = 0, beforeHeat: Float = heat) {
        val log = PlaytestDiagnostics.LOG
        if (!log.enabled("coolant")) return
        if (reason == lastObservationReason && reason != "converted") return
        lastObservationReason = reason
        val current = level ?: return
        log.debug("coolant", "coolant.exchange", PlaytestLog.Context.server(current.dimension().location().toString(), current.gameTime),
            result, reason) { PlaytestLog.fields("pos_long", blockPos.asLong()) +
                com.goodcontent.heatpipes.diagnostics.FeatureObservation.fields(source?.toString(), target?.toString(), amount, beforeHeat, heat) }
    }

    private fun sendData() {
        val currentLevel = level ?: return
        if (currentLevel.isClientSide) {
            return
        }

        val state = blockState
        currentLevel.sendBlockUpdated(blockPos, state, state, 3)
    }

    private fun resolveFluid(fluidId: ResourceLocation) = ForgeRegistries.FLUIDS.getValue(fluidId)
        ?.takeUnless { it === net.minecraft.world.level.material.Fluids.EMPTY }

    companion object {
        private const val TANK_CAPACITY = 1000
        private const val ABSOLUTE_ZERO = 0f
        private const val INTERNAL_HEAT_BUFFER = 800f
        private const val NETWORK_TRANSFER_INTERVAL = 4L
        private const val HEAT_KEY = "Heat"
        private const val TANK_KEY = "Tank"
        private const val TICK_KEY = "TickCounter"
        // Older nearest-observer episodes cannot establish ownership and are intentionally ignored.
        private const val OPERATOR_KEY = "CoolantOperator"
        private const val EPISODE_KEY = "CoolantSafetyEpisode"
        private const val PLAYER_KEY = "CoolantSafetyOwner"

        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun tick(level: Level, unusedPos: BlockPos, unusedState: BlockState, blockEntity: CoolantExchangerBlockEntity) {
            if (!level.isClientSide) {
                blockEntity.serverTick()
            }
        }
    }
}
