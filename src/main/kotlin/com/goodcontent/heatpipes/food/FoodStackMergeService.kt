package com.goodcontent.heatpipes.food

import net.minecraft.nbt.CompoundTag
import net.minecraft.world.Container
import net.minecraft.world.item.ItemStack
import net.minecraftforge.server.ServerLifecycleHooks

/**
 * Compatibility and commit-time state folding for food stacks whose only differing tag is
 * Better Industrial Heat. Merging never invents state: two ordinary untracked stacks merge
 * natively and stay untracked, so a merge cannot write a stale timestamp that later charges
 * the world's whole age as spoilage.
 */
object FoodStackMergeService {
    private const val KEY = "heat_pipes_food"
    private const val DECAY = "decay"
    private const val LAST_TIME = "last_time"
    private const val RATE = "rate"
    private const val VERSION = "version"
    private const val CURRENT_VERSION = 5

    internal data class ThermalValues(
        val decay: Double,
        val lastTime: Long,
        val rate: Double,
        val present: Boolean,
        val thawRemaining: Long? = null,
    )

    @JvmStatic
    fun canMerge(first: ItemStack, second: ItemStack): Boolean =
        ItemStack.isSameItemSameTags(first, second) || canMergeThermal(first, second)

    /** Only the intentional age-only relaxation, never a replacement for a native exact predicate. */
    @JvmStatic
    fun canMergeThermal(first: ItemStack, second: ItemStack): Boolean {
        if (first.isEmpty || second.isEmpty || !first.isEdible || !second.isEdible || !first.isStackable || !second.isStackable) return false
        if (!ItemStack.isSameItem(first, second) || !first.areCapsCompatible(second) || first.tag == second.tag) return false
        if (first.tag?.contains(KEY) != true && second.tag?.contains(KEY) != true) return false
        return tagWithoutThermalState(first) == tagWithoutThermalState(second)
    }

    /** Cheap guard before snapshot allocation; native merge compatibility is a separate decision. */
    @JvmStatic
    fun needsThermalMerge(first: ItemStack, second: ItemStack): Boolean =
        !first.isEmpty && !second.isEmpty && first.isEdible && second.isEdible &&
            (first.tag?.contains(KEY) == true || second.tag?.contains(KEY) == true)

    /** Fold a native replacement before publishing it or invoking any inventory listeners. */
    @JvmStatic
    fun foldReplacement(inventory: Container, slot: Int, replacement: ItemStack) {
        if (!replacement.isEdible) return
        val before = inventory.getItem(slot)
        if (before.isEdible) mergeInto(replacement, before, replacement, replacement.count - before.count)
    }

    /**
     * Writes the folded state to the real destination after [movedCount] items were committed.
     * Both snapshots must have been taken before the transfer; the source remainder is never mutated.
     */
    @JvmStatic
    fun mergeInto(
        output: ItemStack,
        destinationBefore: ItemStack,
        sourceBefore: ItemStack,
        movedCount: Int,
    ) {
        if (movedCount <= 0 || !output.isEdible || !needsThermalMerge(destinationBefore, sourceBefore)) return
        // ServerLevel's persistent game-time clock is shared with the overworld. Many native
        // ItemStackHandler owners do not expose a level; only use this clock on the server thread.
        val now = ServerLifecycleHooks.getCurrentServer()?.takeIf { it.isSameThread }?.overworld()?.gameTime
            ?: maxOf(FoodThermalService.currentMergeClock(destinationBefore), FoodThermalService.currentMergeClock(sourceBefore))
        mergeAt(output, destinationBefore, sourceBefore, movedCount, now)
    }

    internal fun mergeAt(output: ItemStack, destinationBefore: ItemStack, sourceBefore: ItemStack, movedCount: Int, gameTime: Long) {
        val destinationCount = destinationBefore.count
        if (movedCount <= 0 || destinationCount <= 0 || output.isEmpty) return
        if (!destinationBefore.isEdible || !sourceBefore.isEdible || !canMerge(destinationBefore, sourceBefore)) return
        val destination = FoodThermalService.mergeSnapshot(destinationBefore, gameTime)
        val source = FoodThermalService.mergeSnapshot(sourceBefore, gameTime)
        if (!destination.present && !source.present) return
        val merged = weighted(destination, destinationCount, source, movedCount)
        val target = if (destination.present) destination else source

        val thermal = CompoundTag()
        thermal.putInt(VERSION, CURRENT_VERSION)
        thermal.putDouble(DECAY, FoodAgePolicy.normalizedDecay(merged.decay))
        thermal.putLong(LAST_TIME, merged.lastTime)
        thermal.putDouble(RATE, target.rate)
        // Units that are still colder must not become edible by merging with a warm target.
        val thawRemaining = maxOf(destination.thawRemaining ?: 0L, source.thawRemaining ?: 0L)
        FoodThawClock.write(thermal, thawRemaining.takeIf { it > 0L && target.rate > 0.0 })
        output.orCreateTag.put(KEY, thermal)
    }

    internal fun weighted(
        destination: ThermalValues,
        destinationCount: Int,
        source: ThermalValues,
        movedCount: Int,
    ): ThermalValues {
        val total = destinationCount + movedCount
        return ThermalValues(
            decay = (destination.decay * destinationCount + source.decay * movedCount) / total,
            lastTime = maxOf(destination.lastTime, source.lastTime),
            rate = destination.rate,
            present = true,
        )
    }

    private fun tagWithoutThermalState(stack: ItemStack): CompoundTag? {
        val copy = stack.tag?.copy() ?: return null
        copy.remove(KEY)
        return copy.takeUnless { it.isEmpty }
    }
}
