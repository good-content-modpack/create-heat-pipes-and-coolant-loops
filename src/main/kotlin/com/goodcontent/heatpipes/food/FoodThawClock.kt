package com.goodcontent.heatpipes.food

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag

/** A thaw is measured in active ticks, not by the world's clock while the stack is offline. */
internal object FoodThawClock {
    const val WINDOW = 1_200L
    private const val REMAINING = "thaw_remaining"
    private const val LEGACY_START = "warm_since"

    fun remaining(tag: CompoundTag, lastTime: Long): Long? {
        if (tag.contains(REMAINING, Tag.TAG_LONG.toInt())) return tag.getLong(REMAINING).takeIf { it in 1..WINDOW }
        val legacyStart = tag.getLong(LEGACY_START)
        if (legacyStart <= 0L) return null // Legacy zero was the inactive sentinel.
        val elapsed = elapsed(lastTime, legacyStart)
        return (WINDOW - elapsed).takeIf { it > 0L }
    }

    fun elapsed(now: Long, lastTime: Long): Long =
        if (lastTime < 0L || now < lastTime) 0L else now - lastTime

    fun advance(remaining: Long?, elapsed: Long): Long? = remaining?.let { (it - elapsed).takeIf { left -> left > 0L } }

    fun write(tag: CompoundTag, remaining: Long?) {
        tag.remove(LEGACY_START)
        if (remaining == null) tag.remove(REMAINING) else tag.putLong(REMAINING, remaining)
    }
}
