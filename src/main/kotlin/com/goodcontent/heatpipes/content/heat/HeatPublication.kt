package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.api.HeatStateMath
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag

/** Coalesces committed writes until the owning server ticker publishes the final state. */
internal class HeatPublication {
    private var pending = false

    fun changed() { pending = true }

    fun flush(publish: () -> Unit) {
        if (!pending) return
        pending = false
        try { publish() }
        catch (failure: RuntimeException) { pending = true; throw failure }
    }
}

internal fun CompoundTag.restoreHeat(key: String, fallback: Float, maximum: Float, minimum: Float = 0f): Float {
    val saved = if (contains(key, Tag.TAG_ANY_NUMERIC.toInt())) getFloat(key) else fallback
    return HeatStateMath.restore(saved, fallback, maximum, minimum)
}

internal fun CompoundTag.clientHeatCapacity(key: String): Float? =
    getFloat(key).takeIf { contains(key, Tag.TAG_ANY_NUMERIC.toInt()) && it.isFinite() && it > 0f }

internal fun fireboxBurnTransition(previousTicks: Int, nextTicks: Int): Boolean =
    (previousTicks > 0) != (nextTicks > 0)
