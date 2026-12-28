package com.goodcontent.heatpipes.content.coolant

import com.google.gson.JsonObject
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.GsonHelper
import net.minecraftforge.fluids.FluidType

data class LiquidCoolantDefinition(
    val id: ResourceLocation,
    val coldFluid: ResourceLocation,
    val hotFluid: ResourceLocation,
    val heatPerBucket: Float,
    val coolingPerBucket: Float,
) {
    init {
        require(coldFluid != EMPTY_FLUID_ID && hotFluid != EMPTY_FLUID_ID) {
            "cold_fluid and hot_fluid must not be minecraft:empty for $id"
        }
        require(heatPerBucket.isFinite() && heatPerBucket > 0f) { "heat_per_bucket must be finite and > 0 for $id" }
        require(coolingPerBucket.isFinite() && coolingPerBucket > 0f) { "cooling_per_bucket must be finite and > 0 for $id" }
        require(coolingPerBucket <= heatPerBucket) {
            "cooling_per_bucket must be <= heat_per_bucket for $id"
        }
        require(coldFluid != hotFluid) { "cold_fluid and hot_fluid must be different for $id" }
    }

    internal val flowingHotFluid: ResourceLocation
        get() = ResourceLocation.fromNamespaceAndPath(hotFluid.namespace, "flowing_${hotFluid.path}")

    fun matchesCold(fluidId: ResourceLocation): Boolean = coldFluid == fluidId

    fun matchesHot(fluidId: ResourceLocation): Boolean = hotFluid == fluidId

    fun heatRequired(amount: Int): Float? = scalePerBucket(heatPerBucket, amount)

    fun coolingRequired(amount: Int): Float? = scalePerBucket(coolingPerBucket, amount)

    companion object {
        private val EMPTY_FLUID_ID = ResourceLocation.parse("minecraft:empty")

        fun fromJson(id: ResourceLocation, json: JsonObject): LiquidCoolantDefinition {
            return LiquidCoolantDefinition(
                id = id,
                coldFluid = ResourceLocation.parse(GsonHelper.getAsString(json, "cold_fluid")),
                hotFluid = ResourceLocation.parse(GsonHelper.getAsString(json, "hot_fluid")),
                heatPerBucket = GsonHelper.getAsFloat(json, "heat_per_bucket"),
                coolingPerBucket = GsonHelper.getAsFloat(json, "cooling_per_bucket"),
            )
        }

        private fun scalePerBucket(value: Float, amount: Int): Float? {
            if (amount <= 0) return null
            // Scale before narrowing, and report unavailable rather than producing an infinite or zero quote.
            val scaled = value.toDouble() * amount / FluidType.BUCKET_VOLUME
            if (scaled > Float.MAX_VALUE) return null
            return scaled.toFloat().takeIf { it > 0f }
        }
    }
}
