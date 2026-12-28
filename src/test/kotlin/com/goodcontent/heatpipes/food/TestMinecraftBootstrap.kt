package com.goodcontent.heatpipes.food

import net.minecraft.SharedConstants
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.Bootstrap
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** Minimal vanilla registry bootstrap for ItemStack-level food-state contract tests. */
internal object TestMinecraftBootstrap {
    private var bootstrapped = false

    @Synchronized
    fun bootstrap() {
        if (bootstrapped) return
        SharedConstants.tryDetectVersion()
        try {
            Bootstrap.bootStrap()
        } catch (error: ExceptionInInitializerError) {
            val knownPlainJvmForgeBoundary = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<NoSuchMethodException>()
                .any { it.message == "net.minecraftforge.network.NetworkEvent.<init>()" }
            if (!knownPlainJvmForgeBoundary) throw error
            try {
                val item = BuiltInRegistries.ITEM.get(ResourceLocation("minecraft", "apple"))
                val probe = ItemStack(item)
                check(item === Items.APPLE && probe.item === Items.APPLE && probe.isEdible && probe.count == 1)
            } catch (probeFailure: Throwable) {
                if (probeFailure !== error) error.addSuppressed(probeFailure)
                throw error
            }
        }
        bootstrapped = true
    }
}
