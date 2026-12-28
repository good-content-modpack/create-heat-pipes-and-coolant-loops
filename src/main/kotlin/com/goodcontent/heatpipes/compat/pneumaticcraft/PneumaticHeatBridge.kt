package com.goodcontent.heatpipes.compat.pneumaticcraft

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatStorageThermalBody
import com.goodcontent.heatpipes.api.IThermalBody
import com.goodcontent.heatpipes.api.RevivingCapability
import me.desht.pneumaticcraft.api.PNCCapabilities
import me.desht.pneumaticcraft.api.heat.IHeatExchangerLogic
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.capabilities.ICapabilityProvider
import net.minecraftforge.common.util.LazyOptional
import net.minecraftforge.event.AttachCapabilitiesEvent
import net.minecraftforge.eventbus.api.IEventBus
import java.util.function.BiPredicate
import kotlin.math.roundToInt

/** Exposes Better Industrial Heat block entities as conservative PneumaticCraft thermal bodies. */
object PneumaticHeatBridge {
    const val MOD_ID = "pneumaticcraft"
    private val ID = ResourceLocation.fromNamespaceAndPath(HeatSyncMod.MOD_ID, "pneumatic_heat")

    fun initialize(forgeBus: IEventBus) {
        forgeBus.addGenericListener(BlockEntity::class.java, ::attachCapabilities)
    }

    internal fun attachCapabilities(event: AttachCapabilitiesEvent<BlockEntity>) {
        val heat = event.`object` as? HeatBlockEntity ?: return
        val provider = PneumaticHeatProvider(HeatStorageThermalBody(heat, ::currentMapping)) { currentMapping().ambientKelvin }
        event.addCapability(ID, provider)
        event.addListener(provider::invalidate)
    }

    private fun currentMapping(): HeatStorageThermalBody.Mapping {
        val baseline = HeatStorageThermalBody.Mapping.DEFAULT
        fun bounded(raw: Double, fallback: Double, min: Double): Double =
            (raw.takeIf(Double::isFinite) ?: fallback).coerceIn(min, Float.MAX_VALUE.toDouble())
        return HeatStorageThermalBody.Mapping(
            bounded(HeatSyncConfig.pneumaticAmbientHeat(), baseline.ambientHeat, 0.0),
            bounded(HeatSyncConfig.pneumaticAmbientTemperature(), baseline.ambientKelvin, 0.0001),
            bounded(HeatSyncConfig.pneumaticHeatPerKelvin(), baseline.heatPerKelvin, 0.0001),
        )
    }

    internal class PneumaticHeatProvider(
        private val heat: IThermalBody,
        private val ambient: () -> Double = { HeatStorageThermalBody.Mapping.DEFAULT.ambientKelvin },
    ) : ICapabilityProvider {
        private val logic = RevivingCapability<IHeatExchangerLogic> { HeatSyncPneumaticLogic(heat, ambient) }

        override fun <T : Any> getCapability(cap: Capability<T>, side: Direction?): LazyOptional<T> =
            if (cap === PNCCapabilities.HEAT_EXCHANGER_CAPABILITY) heatCapability(side).cast() else LazyOptional.empty()

        internal fun heatCapability(side: Direction?): LazyOptional<IHeatExchangerLogic> =
            if (side == null || heat.canConnect(side)) logic.handle() else LazyOptional.empty()

        fun invalidate() = logic.invalidate()
    }

    internal class HeatSyncPneumaticLogic(
        private val storage: IThermalBody,
        private val ambient: () -> Double = { HeatStorageThermalBody.Mapping.DEFAULT.ambientKelvin },
    ) : IHeatExchangerLogic {
        private var thermalResistance = 1.0

        override fun tick() = Unit

        override fun initializeAsHull(
            level: Level,
            pos: BlockPos,
            blocks: BiPredicate<LevelAccessor, BlockPos>,
            vararg validSides: Direction,
        ) = Unit

        override fun initializeAmbientTemperature(level: Level, pos: BlockPos) = Unit

        override fun setTemperature(temperature: Double) {
            storage.setTemperatureKelvin(temperature)
        }

        override fun getTemperature(): Double = storage.temperatureKelvin()

        override fun getTemperatureAsInt(): Int = temperature.roundToInt()

        override fun getAmbientTemperature(): Double = ambient()

        override fun setThermalResistance(resistance: Double) {
            thermalResistance = resistance.coerceAtLeast(0.0)
        }

        override fun getThermalResistance(): Double =
            maxOf(thermalResistance, 1.0 / storage.conductanceHUPerKTick(null).coerceAtLeast(0.0001))

        // This is a view of an owned thermal body, not a mutable pneumatic reservoir.
        // Changing a reported capacity cannot change how many HU the body stores per kelvin.
        override fun setThermalCapacity(capacity: Double) = Unit

        override fun getThermalCapacity(): Double = storage.heatCapacityHUPerK()

        override fun addHeat(amount: Double) {
            if (amount > 0) {
                storage.insertHeatHU(amount)
            } else if (amount < 0) {
                storage.extractHeatHU(-amount)
            }
        }

        override fun isSideConnected(side: Direction): Boolean = storage.canConnect(side)
    }
}
