package com.goodcontent.heatpipes.compat.powergrid

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.api.IHeatStorage
import com.goodcontent.heatpipes.api.RevivingCapability
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.capabilities.ICapabilityProvider
import net.minecraftforge.common.util.LazyOptional
import net.minecraftforge.event.AttachCapabilitiesEvent
import net.minecraftforge.eventbus.api.IEventBus

object PowerGridHeatBridge {
    const val MOD_ID: String = "powergrid"
    private val CAPABILITY_ID = ResourceLocation(HeatSyncMod.MOD_ID, "powergrid_heat")

    fun initialize(eventBus: IEventBus) {
        eventBus.addGenericListener(BlockEntity::class.java, ::attachBlockEntityCapabilities)
        HeatSyncMod.LOGGER.info("Enabled Create: Power Grid heat bridge hooks")
    }

    private fun attachBlockEntityCapabilities(event: AttachCapabilitiesEvent<BlockEntity>) {
        val blockEntity = event.`object`
        if (!blockEntity.javaClass.name.startsWith("org.patryk3211.powergrid.")) {
            return
        }
        val provider = Provider(blockEntity)
        event.addCapability(CAPABILITY_ID, provider)
        event.addListener(provider::invalidate)
    }

    private class Provider(private val blockEntity: BlockEntity) : ICapabilityProvider {
        private val heat = RevivingCapability<IHeatStorage> { PowerGridHeatStorage(blockEntity) }

        fun invalidate() = heat.invalidate()

        override fun <T : Any> getCapability(cap: Capability<T>, side: Direction?): LazyOptional<T> {
            // Attach runs during BE construction; only query after ownership and behavior exist.
            if (cap === HeatCapabilities.HEAT && PowerGridHeatStorage.findThermal(blockEntity) != null) {
                return heat.handle().cast()
            }
            return LazyOptional.empty()
        }
    }
}
