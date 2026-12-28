package com.goodcontent.heatpipes.content.coolant

import net.minecraft.resources.ResourceLocation

object CoolantExchangeLogic {
    internal fun shouldRetry(converted: Boolean, beforeHeat: Float, afterHeat: Float): Boolean =
        !converted && beforeHeat != afterHeat

    fun computeExchange(
        fluidId: ResourceLocation,
        amount: Int,
        currentHeat: Float,
        maxHeat: Float,
        definition: LiquidCoolantDefinition,
    ): ExchangeResult? {
        if (amount <= 0 || !currentHeat.isFinite() || currentHeat < 0f || !maxHeat.isFinite() || maxHeat < 0f) return null
        return when {
            definition.matchesCold(fluidId) -> {
                val required = definition.heatRequired(amount) ?: return null
                if (currentHeat < required) return null
                val remaining = currentHeat - required
                if (remaining >= currentHeat) null else ExchangeResult(definition.hotFluid, remaining)
            }

            definition.matchesHot(fluidId) -> {
                val released = definition.coolingRequired(amount) ?: return null
                val next = currentHeat + released
                if (!next.isFinite() || next <= currentHeat || next > maxHeat) {
                    null
                } else {
                    ExchangeResult(definition.coldFluid, next)
                }
            }

            else -> null
        }
    }

    data class ExchangeResult(
        val targetFluid: ResourceLocation,
        val resultingHeat: Float,
    )
}
