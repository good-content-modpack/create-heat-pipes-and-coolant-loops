package com.goodcontent.heatpipes.food

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncThermalTags
import com.goodcontent.heatpipes.api.ThermalCapabilities
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatStorageThermalBody
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.Container
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity
import net.minecraft.server.level.ServerLevel
import net.minecraftforge.common.util.FakePlayer
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent
import net.minecraftforge.event.entity.player.ItemTooltipEvent
import net.minecraftforge.event.entity.player.PlayerInteractEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.items.IItemHandlerModifiable
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ThreadLocalRandom

/**
 * Food spoilage on a storage-category model: food ages by active world time scaled by its
 * storage category (frozen 0x, cold 0.1x, ambient 1x), capped at one stage per settle so
 * no gap can one-step food from fresh to ruined. Food owned by an offline player does not
 * age at all. There is no per-stack physical temperature.
 */
object FoodThermalService {
    private const val KEY = "heat_pipes_food"
    private const val DECAY = "decay"
    private const val LAST_TIME = "last_time"
    private const val RATE = "rate"
    private const val VERSION = "version"
    private const val ACTIVE = "heat_pipes_food_active"
    private const val CURRENT_VERSION = 5
    private const val CARRIED_SETTLE_INTERVAL = 200

    /** Frozen food thaws after this much settled non-frozen storage before it can be eaten. */
    internal const val THAW_TICKS = FoodThawClock.WINDOW

    /** Thermal body temperature at or below this is frozen storage; at or below [COLD_K] is cold storage. */
    internal const val FROZEN_K = 273.15
    internal const val COLD_K = 278.15

    private val inventoryFingerprints = Collections.synchronizedMap(WeakHashMap<BlockEntity, Int>())
    private val inventoryBatch = ThreadLocal<InventoryChangeBatch<BlockEntity>>()
    private val nextInventoryPass = java.util.IdentityHashMap<ServerLevel, InventoryChangeBatch<BlockEntity>>()
    // Poll only loaded food inventories next to a possible thermal device. Passive block
    // transitions use the committed block-change hook and do not require polling.
    private val thermalInventories = java.util.IdentityHashMap<ServerLevel, MutableMap<BlockEntity, Storage>>()

    enum class Stage { FRESH, STALE, SPOILED, ROTTEN, CONVERTED }

    /** Storage category of a settled food stack; the only driver of the spoilage rate. */
    enum class Storage { FROZEN, COLD, AMBIENT }

    data class Profile(val id: String, val days: Double?, val preserved: Boolean, val meat: Boolean)

    // DRIED_FOODS also blocks recipe inputs. These staples remain cooking ingredients.
    internal val shelfStableDriedFoods = setOf(
        ResourceLocation("minecraft", "dried_kelp"),
        ResourceLocation("fruitsdelight", "dried_persimmon"),
    )

    fun profile(stack: ItemStack): Profile {
        val id = stack.item.descriptionId.lowercase()
        val meat = stack.item.foodProperties?.isMeat == true
        return when {
            stack.`is`(HeatSyncThermalTags.ALCOHOLIC_DRINKS) -> Profile("alcohol", null, false, false)
            id.contains("grog") || id.contains("nog") || id.contains("cocktail") -> Profile("preserved", 1.0, true, false)
            stack.`is`(HeatSyncThermalTags.DRIED_FOODS) -> Profile("dried", 1.0, true, meat)
            id.contains("canned") || id.contains("golden_") ||
                BuiltInRegistries.ITEM.getKey(stack.item) in shelfStableDriedFoods -> Profile("shelf_stable", null, false, meat)
            id.contains("jerky") || id.contains("pickle") || id.contains("kimchi") || id.contains("jam") || id.contains("marmalade") || id.contains("smoked") || id.contains("cheese") -> Profile("preserved", 1.0, true, meat)
            meat || id.contains("raw_") -> Profile("raw_animal", 1.0, false, meat)
            id.contains("apple") || id.contains("berry") || id.contains("carrot") || id.contains("potato") || id.contains("melon") || id.contains("vegetable") -> Profile("fresh_produce", 1.0, false, false)
            else -> Profile("prepared", 1.0, false, meat)
        }
    }

    /** Spoilage rate of a category: frozen food never ages, cold or preserved food ages at 0.1x. */
    internal fun preservationRate(profile: Profile, storage: Storage): Double = when {
        profile.days == null -> 0.0
        storage == Storage.FROZEN -> 0.0
        storage == Storage.COLD || profile.preserved -> 0.1
        else -> 1.0
    }

    /**
     * Returns the settled v5 record for [stack], migrating any legacy record in place.
     * Migration keeps accumulated decay but starts a fresh interval: a legacy timestamp is
     * rebased to now so no gap from before the migration can be charged.
     */
    fun state(stack: ItemStack, storage: Storage, gameTime: Long): CompoundTag {
        val root = stack.orCreateTag
        val existing = root.getCompound(KEY)
        // Discard only obsolete age on legacy drinks, not their native effects or purity.
        val carriedDecay = if (stack.`is`(HeatSyncThermalTags.ALCOHOLIC_DRINKS)) 0.0 else readDecay(existing)
        if (isCurrent(existing)) {
            val rate = readRate(existing)
            val lastTime = readTime(existing)
            existing.putDouble(DECAY, carriedDecay)
            if (rate == null || lastTime == null || lastTime > gameTime) {
                // An invalid rate or timestamp cannot bill a historical interval or imply frozen storage.
                FoodThawClock.write(existing, FoodThawClock.remaining(existing, lastTime ?: -1L))
                existing.putLong(LAST_TIME, gameTime)
                if (rate == null) existing.putDouble(RATE, preservationRate(profile(stack), storage))
            }
            return existing
        }
        existing.allKeys.toList().forEach(existing::remove)
        existing.putInt(VERSION, CURRENT_VERSION)
        existing.putDouble(DECAY, carriedDecay)
        existing.putLong(LAST_TIME, gameTime)
        existing.putDouble(RATE, preservationRate(profile(stack), storage))
        root.put(KEY, existing)
        return existing
    }

    /** Reads the persisted record across the save migration window without forcing a migration. */
    private fun thermalTag(stack: ItemStack): CompoundTag? = stack.tag?.getCompound(KEY)
        ?.takeIf { (it.contains(DECAY) || it.getInt(VERSION) != 0) && !stack.`is`(HeatSyncThermalTags.ALCOHOLIC_DRINKS) }

    private fun isCurrent(tag: CompoundTag): Boolean =
        tag.contains(VERSION, Tag.TAG_INT.toInt()) && tag.getInt(VERSION) == CURRENT_VERSION

    private fun readDecay(tag: CompoundTag?): Double = when {
        tag == null || !tag.contains(DECAY) -> 0.0
        !tag.contains(DECAY, Tag.TAG_ANY_NUMERIC.toInt()) -> FoodAgePolicy.normalizedDecay(Double.NaN)
        else -> FoodAgePolicy.normalizedDecay(tag.getDouble(DECAY))
    }

    private fun readRate(tag: CompoundTag): Double? =
        if (tag.contains(RATE, Tag.TAG_ANY_NUMERIC.toInt())) FoodAgePolicy.validRate(tag.getDouble(RATE)) else null

    private fun readTime(tag: CompoundTag): Long? =
        if (tag.contains(LAST_TIME, Tag.TAG_LONG.toInt())) tag.getLong(LAST_TIME).takeIf { it >= 0L } else null

    internal fun currentMergeClock(stack: ItemStack): Long = thermalTag(stack)?.takeIf(::isCurrent)?.let(::readTime) ?: 0L

    /** Same record/migration rules as state(): legacy decay survives, its clock and rate do not. */
    internal fun mergeSnapshot(stack: ItemStack, gameTime: Long): FoodStackMergeService.ThermalValues {
        val saved = thermalTag(stack)
        val profile = profile(stack)
        val current = saved?.takeIf(::isCurrent)
        val priorRate = current?.let(::readRate)
        val priorTime = current?.let(::readTime)?.takeIf { it <= gameTime }
        val elapsed = if (priorRate != null && priorTime != null) FoodThawClock.elapsed(gameTime, priorTime) else 0L
        val decay = readDecay(saved)
        val rate = priorRate ?: preservationRate(profile, Storage.AMBIENT)
        val aged = profile.days?.let { FoodAgePolicy.advanceDecay(decay, elapsed, rate, it) } ?: decay
        val remaining = if (profile.days != null && current != null) {
            if (priorRate == 0.0) THAW_TICKS
            else FoodThawClock.advance(FoodThawClock.remaining(current, readTime(current) ?: -1L), elapsed)
        } else null
        return FoodStackMergeService.ThermalValues(aged, gameTime, rate, saved != null, remaining)
    }

    fun stage(stack: ItemStack): Stage = FoodAgePolicy.stage(readDecay(thermalTag(stack)))

    fun isFrozen(stack: ItemStack): Boolean {
        val tag = thermalTag(stack) ?: return false
        return isCurrent(tag) && isFrozenTag(tag) && profile(stack).days != null
    }

    private fun isFrozenTag(tag: CompoundTag): Boolean =
        readRate(tag) == 0.0 || FoodThawClock.remaining(tag, readTime(tag) ?: -1L) != null

    /** Item-model tint: frozen food is visibly ice-blue; spoilage deepens from faded brown to near-black. */
    fun itemTint(stack: ItemStack): Int {
        val tag = thermalTag(stack) ?: return 0xFFFFFF
        if (!stack.isEdible) return 0xFFFFFF
        if (isCurrent(tag) && isFrozenTag(tag) && profile(stack).days != null) return 0x9DDCFF
        return when (FoodAgePolicy.stage(readDecay(tag))) {
            Stage.FRESH -> 0xFFFFFF
            Stage.STALE -> 0xD9C9AA
            Stage.SPOILED -> 0x916D43
            Stage.ROTTEN, Stage.CONVERTED -> 0x392416
        }
    }

    @JvmStatic
    fun tintBaseColor(stack: ItemStack, base: Int): Int {
        val tint = itemTint(stack)
        if (tint == 0xFFFFFF) return base
        fun channel(shift: Int) = (((base ushr shift) and 255) * ((tint ushr shift) and 255) / 255) shl shift
        return (base and 0xFF000000.toInt()) or channel(16) or channel(8) or channel(0)
    }

    /** Settles the persisted age in place without converting the item. */
    fun settle(stack: ItemStack, storage: Storage, gameTime: Long) {
        if (com.goodcontent.heatpipes.api.CookingAgeApi.settleCarrier(stack, storage, gameTime)) return
        if (!isTrackedFood(stack)) return
        val profile = profile(stack)
        val tag = state(stack, storage, gameTime)
        val observing = com.goodcontent.heatpipes.diagnostics.PlaytestDiagnostics.LOG.enabled("food")
        val beforeDecay = if (observing) tag.getDouble(DECAY) else 0.0
        val beforeRate = if (observing) tag.getDouble(RATE) else 0.0
        val lastTime = tag.getLong(LAST_TIME)
        val elapsed = if (tag.contains(LAST_TIME, Tag.TAG_LONG.toInt())) FoodThawClock.elapsed(gameTime, lastTime) else 0L
        profile.days?.let { days ->
            // Settle elapsed age under the category persisted at the last update. This
            // makes a late move into cold or frozen storage unable to erase warm time.
            val priorRate = tag.getDouble(RATE).coerceIn(0.0, 1.0)
            tag.putDouble(DECAY, FoodAgePolicy.advanceDecay(tag.getDouble(DECAY), elapsed, priorRate, days))
        }
        val frozenBefore = isFrozenTag(tag)
        val newRate = preservationRate(profile, storage)
        val remaining = when {
            profile.days == null || newRate == 0.0 -> null
            // Leaving frozen storage starts thaw even when game time is exactly zero.
            tag.getDouble(RATE) == 0.0 -> THAW_TICKS
            else -> FoodThawClock.advance(FoodThawClock.remaining(tag, lastTime), elapsed)
        }
        FoodThawClock.write(tag, remaining)
        // The new category governs the following lazy interval. Retaining the prior rate
        // here would charge the first interval after a move at the old category's rate.
        tag.putLong(LAST_TIME, gameTime)
        tag.putDouble(RATE, newRate)
        if (observing) {
            val beforeStage = FoodAgePolicy.stage(beforeDecay)
            val afterStage = FoodAgePolicy.stage(tag.getDouble(DECAY))
            val frozenAfter = isFrozenTag(tag)
            if (beforeStage != afterStage || frozenBefore != frozenAfter || beforeRate != newRate) {
                com.goodcontent.heatpipes.diagnostics.PlaytestDiagnostics.LOG.debug("food", "food.storage_transition",
                    com.goodcontent.heatpipes.diagnostics.PlaytestLog.Context("unknown", "", gameTime, "", ""),
                    "applied", "settled") { com.goodcontent.heatpipes.diagnostics.PlaytestLog.fields(
                        "before_stage", beforeStage, "after_stage", afterStage, "before_rate", beforeRate,
                        "after_rate", newRate, "before_frozen", frozenBefore, "after_frozen", frozenAfter,
                        "elapsed_ticks", elapsed, "storage", storage) }
            }
        }
    }

    /** Settles the stack and converts it to spoiled produce/meat once it is rotten. */
    fun tick(stack: ItemStack, storage: Storage, gameTime: Long): ItemStack {
        if (!isTrackedFood(stack)) return stack
        settle(stack, storage, gameTime)
        if (!stack.isEdible) return stack // Nested ingredient records age, carrier itself is never food.
        return if (stage(stack) >= Stage.ROTTEN) {
            val converted = ItemStack(if (profile(stack).meat) FoodItems.SPOILED_MEAT.get() else FoodItems.SPOILED_PRODUCE.get(), stack.count)
            val log = com.goodcontent.heatpipes.diagnostics.PlaytestDiagnostics.LOG
            if (log.enabled("food")) log.event("food", "food.conversion", "unknown", "constructed", "rotten_result_returned") {
                com.goodcontent.heatpipes.diagnostics.PlaytestLog.fields("count", converted.count, "inventory_publication", "caller_owned")
            }
            converted
        } else stack
    }

    /** Checks the settled persisted age without mutating a recipe input during repeated matching. */
    @JvmStatic
    fun canDryAt(input: ItemStack, gameTime: Long): Boolean {
        if (!input.isEdible || !FoodItems.isDriedFoodSource(input)) return false
        val profile = profile(input)
        val lifetime = profile.days ?: return true
        val stored = thermalTag(input) ?: return true
        val decay = readDecay(stored)
        val rate = if (isCurrent(stored)) readRate(stored) else null
        val lastTime = readTime(stored)
        val elapsed = if (rate == null || lastTime == null) 0L else FoodThawClock.elapsed(gameTime, lastTime)
        return FoodAgePolicy.remainsFresh(decay, elapsed, rate ?: 1.0, lifetime)
    }

    /** Cooking changes the ordinary item but must not reset its elapsed food state. */
    @JvmStatic
    fun carryCookingState(input: ItemStack, output: ItemStack) {
        if (!input.isEdible || !output.isEdible) return
        val thermal = thermalTag(input) ?: return
        copyCookingState(CookingState(thermal, profile(input).days != null), output)
    }

    /** Inputs have already been settled by the commit-time typed adapter. Keep the complete
     * oldest record (including clocks/rate/thaw), not an average or a new fresh record.
     * Existing output age participates so this helper can never make a result younger. */
    @JvmStatic
    fun carryOldestCookingState(inputs: List<ItemStack>, output: ItemStack) {
        if (!output.isEdible) return
        val oldest = (listOf(output) + inputs).asSequence().filter { it.isEdible }
            .mapNotNull { stack -> thermalTag(stack)?.let { CookingState(it, profile(stack).days != null) } }
            .maxWithOrNull(compareBy<CookingState> { readDecay(it.tag) }.thenBy { it.perishable }) ?: return
        copyCookingState(oldest, output)
    }

    private data class CookingState(val tag: CompoundTag, val perishable: Boolean)

    private fun copyCookingState(source: CookingState, output: ItemStack) {
        if (output.`is`(HeatSyncThermalTags.ALCOHOLIC_DRINKS)) return
        val copy = source.tag.copy()
        val target = profile(output)
        if (!source.perishable && target.days != null && isCurrent(copy)) {
            // A shelf-stable zero rate is not evidence of ice. Keep a real existing output's thermal state if present.
            val previous = thermalTag(output)?.takeIf(::isCurrent)
            copy.putDouble(RATE, previous?.let(::readRate) ?: preservationRate(target, Storage.AMBIENT))
            FoodThawClock.write(copy, previous?.let { FoodThawClock.remaining(it, readTime(it) ?: -1L) })
        }
        output.orCreateTag.put(KEY, copy)
    }

    /** Drying racks preserve the input's thermal state while producing a dried food. */
    @JvmStatic
    fun carryDryingState(input: ItemStack, output: ItemStack) = carryCookingState(input, output)

    /** Updates a real block inventory from its storage category: adjacent heat devices and ice decide it. */
    fun tickContainer(level: Level, pos: BlockPos, container: Container, gameTime: Long) {
        tickContainer(container, containerStorage(level, pos), gameTime)
    }

    private fun tickContainer(container: Container, storage: Storage, gameTime: Long) {
        for (slot in 0 until container.containerSize) {
            val stack = container.getItem(slot)
            if (!isTrackedFood(stack)) continue
            val previous = stack.tag?.copy()
            val result = tick(stack, storage, gameTime)
            if (result !== stack || result.tag != previous) container.setItem(slot, result)
        }
    }

    /**
     * A powered Better Industrial Heat body is an appliance setpoint; ice and snow are
     * passive frozen storage. Everything else stores food at ambient rates.
     */
    internal fun containerStorage(level: Level, pos: BlockPos): Storage {
        val thermal = adjacentThermalTarget(level, pos)
        if (thermal != null) return when {
            thermal <= FROZEN_K -> Storage.FROZEN
            thermal <= COLD_K -> Storage.COLD
            else -> Storage.AMBIENT
        }
        return if (hasPassiveColdNeighbor(level, pos)) Storage.FROZEN else Storage.AMBIENT
    }

    fun adjacentThermalTarget(level: Level, pos: BlockPos): Double? {
        val temperatures = loadedAdjacentPositions(pos, level::isLoaded).mapNotNull { (direction, sourcePos) ->
            val source = level.getBlockEntity(sourcePos) ?: return@mapNotNull null
            source.getCapability(ThermalCapabilities.BODY, direction.opposite)
                .resolve()
                .orElseGet {
                    (source as? HeatBlockEntity)?.let(::HeatStorageThermalBody)
                }
                ?.temperatureKelvin()
        }
        return temperatures.takeIf { it.isNotEmpty() }?.average()
    }

    private fun hasPassiveColdNeighbor(level: Level, pos: BlockPos): Boolean =
        loadedAdjacentPositions(pos, level::isLoaded).any { (_, sourcePos) -> passiveCold(level.getBlockState(sourcePos)) }

    private fun passiveCold(state: net.minecraft.world.level.block.state.BlockState): Boolean = when (state.block) {
        Blocks.SNOW_BLOCK, Blocks.ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE -> true
        else -> false
    }

    @JvmStatic
    fun onStorageNeighborChanged(level: ServerLevel, pos: BlockPos, before: net.minecraft.world.level.block.state.BlockState,
                                 after: net.minecraft.world.level.block.state.BlockState) {
        if (!level.server.isSameThread || before.block === after.block) return
        if (!before.hasBlockEntity() && !after.hasBlockEntity() && passiveCold(before) == passiveCold(after)) return
        for ((_, adjacent) in loadedAdjacentPositions(pos, level::isLoaded)) {
            val owner = level.getBlockEntity(adjacent) ?: continue
            if (!owner.isRemoved && isActivated(owner)) reconcileBlockInventory(owner, force = true)
        }
    }

    @SubscribeEvent
    fun onFoodInventoryChunkLoad(event: net.minecraftforge.event.level.ChunkEvent.Load) {
        val level = event.level as? ServerLevel ?: return
        val chunk = event.chunk as? net.minecraft.world.level.chunk.LevelChunk ?: return
        val server = level.server
        server.tell(net.minecraft.server.TickTask(server.tickCount) {
            if (level.chunkSource.getChunkNow(chunk.pos.x, chunk.pos.z) !== chunk) return@TickTask
            for (owner in chunk.blockEntities.values.toList()) {
                if (!owner.isRemoved && isActivated(owner)) reconcileBlockInventory(owner, force = true)
            }
        })
    }

    /** Neighbor enumeration is loaded-only so thermal inventory ticks can never request chunk generation. */
    internal fun loadedAdjacentPositions(
        pos: BlockPos,
        isLoaded: (BlockPos) -> Boolean,
    ): List<Pair<Direction, BlockPos>> = Direction.values().mapNotNull { direction ->
        val neighbor = pos.relative(direction)
        if (isLoaded(neighbor)) direction to neighbor else null
    }

    // region Carried food lifecycle

    /** Carried food settles every few seconds so its tint and tooltip track reality during play. */
    @SubscribeEvent
    fun onPlayerTick(event: TickEvent.PlayerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        val player = event.player as? ServerPlayer ?: return
        if (player.tickCount % CARRIED_SETTLE_INTERVAL != 0) return
        settleCarriedFood(player, player.level().gameTime)
    }

    @SubscribeEvent
    fun onPlayerLoggedIn(event: net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent) {
        val player = event.entity as? ServerPlayer ?: return
        // Carried food is not simulated while the player is offline: rebase before
        // anything can settle so login cannot charge the absent interval as active age.
        rebaseCarriedFood(player, player.server.overworld().gameTime)
    }

    @SubscribeEvent
    fun onPlayerLoggedOut(event: net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent) {
        val player = event.entity as? ServerPlayer ?: return
        val now = player.server.overworld().gameTime
        // Settle the final online interval, then rebase so the offline interval is never charged.
        settleCarriedFood(player, now)
        rebaseCarriedFood(player, now)
    }

    /** Settles every carried food stack at ambient rates: inventory, ender chest, Curios, and bag handlers. */
    internal fun settleCarriedFood(player: ServerPlayer, gameTime: Long) {
        CarriedFoodWalk.walk(player) { stack -> tick(stack, Storage.AMBIENT, gameTime) }
    }

    @JvmStatic
    fun rebaseCookingClock(stack: ItemStack, now: Long) {
        val root = stack.tag ?: return
        if (!root.contains(KEY, Tag.TAG_COMPOUND.toInt())) return
        val tag = root.getCompound(KEY)
        if (isCurrent(tag)) {
            // Snapshot elapsed thaw from the last active settle, not from the login clock.
            FoodThawClock.write(tag, FoodThawClock.remaining(tag, readTime(tag) ?: -1L))
        }
        tag.putLong(LAST_TIME, now)
    }

    internal fun rebaseCarriedFood(player: ServerPlayer, now: Long) {
        CarriedFoodWalk.walk(player) { stack ->
            if (!com.goodcontent.heatpipes.api.CookingAgeApi.rebaseCarrier(stack, now))
                rebaseCookingClock(stack, now)
            stack
        }
    }

    // endregion

    // region Block and machine inventories (change-driven)

    @SubscribeEvent
    fun onBlockPlaced(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel ?: return
        if (event.entity == null) return
        val pos = event.pos.immutable()
        level.server.execute {
            if (level.hasChunkAt(pos)) level.getBlockEntity(pos)?.let { activateInventory(it, reconcileNow = true) }
        }
    }

    @SubscribeEvent
    fun onRightClickBlock(event: PlayerInteractEvent.RightClickBlock) {
        val player = event.entity as? ServerPlayer ?: return
        if (player is FakePlayer) return
        val blockEntity = player.level().getBlockEntity(event.pos) ?: return
        if (hasUnopenedLoot(blockEntity) || !isInventory(blockEntity)) return
        activateInventory(blockEntity, reconcileNow = false)
        player.server.execute { reconcileBlockInventory(blockEntity, force = true) }
    }

    @JvmStatic
    fun onBlockEntityChanged(blockEntity: BlockEntity) {
        if (blockEntity.level !is ServerLevel || blockEntity.isRemoved || !isInventory(blockEntity)) return
        reconcileBlockInventory(blockEntity, force = false)
    }

    @SubscribeEvent
    fun onInventoryTick(event: TickEvent.LevelTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        val level = event.level as? ServerLevel ?: return
        nextInventoryPass.remove(level)?.let(::drainInventoryBatch)
        val watch = thermalInventories[level] ?: return
        val changed = InventoryChangeBatch<BlockEntity>()
        for ((owner, previous) in watch.map { it.key to it.value }) {
            if (owner.isRemoved || owner.level !== level || !level.isLoaded(owner.blockPos)) watch.remove(owner)
            else if (containerStorage(level, owner.blockPos) != previous) changed.offer(owner, true)
        }
        drainInventoryBatch(changed)
    }

    @SubscribeEvent
    fun onInventoryLevelUnload(event: net.minecraftforge.event.level.LevelEvent.Unload) {
        val level = event.level as? ServerLevel ?: return
        nextInventoryPass.remove(level)
        thermalInventories.remove(level)
    }

    fun activateInventory(blockEntity: BlockEntity, reconcileNow: Boolean) {
        if (blockEntity.isRemoved || hasUnopenedLoot(blockEntity) || !isInventory(blockEntity)) return
        val data = blockEntity.persistentData
        if (!data.getBoolean(ACTIVE)) {
            data.putBoolean(ACTIVE, true)
            // Persist the marker without reentering the global inventory notification hook.
            blockEntity.level?.blockEntityChanged(blockEntity.blockPos)
        }
        if (reconcileNow) reconcileBlockInventory(blockEntity, force = true)
    }

    fun isActivated(blockEntity: BlockEntity): Boolean = blockEntity.persistentData.getBoolean(ACTIVE)

    private fun reconcileBlockInventory(blockEntity: BlockEntity, force: Boolean) {
        val level = blockEntity.level as? ServerLevel ?: return
        if (blockEntity.isRemoved || !level.server.isSameThread) return
        val batch = inventoryBatch.get()
        if (batch != null) batch.offer(blockEntity, force)
        else drainInventoryBatch(InventoryChangeBatch<BlockEntity>().also { it.offer(blockEntity, force) })
    }

    private fun drainInventoryBatch(batch: InventoryChangeBatch<BlockEntity>) {
        inventoryBatch.set(batch)
        try {
            batch.drain(::reconcileOneInventory).forEach { (owner, force) ->
                val level = owner.level as? ServerLevel ?: return@forEach
                if (!owner.isRemoved) nextInventoryPass.getOrPut(level) { InventoryChangeBatch() }.offer(owner, force)
            }
        } finally {
            inventoryBatch.remove()
        }
    }

    private fun reconcileOneInventory(blockEntity: BlockEntity, force: Boolean) {
        val level = blockEntity.level as? ServerLevel ?: return
        if (blockEntity.isRemoved || !level.hasChunkAt(blockEntity.blockPos)) return
        val unopenedLoot = hasUnopenedLoot(blockEntity)
        if (unopenedLoot) return
        val before = inventoryFingerprint(blockEntity)
        if (!force && inventoryFingerprints[blockEntity] == before) return
        if (!ContainerFoodAdmissionPolicy.shouldActivate(before != 0, unopenedLoot)) {
            thermalInventories[level]?.remove(blockEntity)
            inventoryFingerprints[blockEntity] = 0
            return
        }
        activateInventory(blockEntity, reconcileNow = false)
        val storage = containerStorage(level, blockEntity.blockPos)
        tickBlockInventory(blockEntity, storage, level.gameTime)
        val fingerprint = inventoryFingerprint(blockEntity)
        inventoryFingerprints[blockEntity] = fingerprint
        if (fingerprint != 0 && loadedAdjacentPositions(blockEntity.blockPos, level::isLoaded).any { (_, pos) ->
                level.getBlockState(pos).hasBlockEntity()
            }) {
            thermalInventories.getOrPut(level) { WeakHashMap() }[blockEntity] = storage
        } else thermalInventories[level]?.remove(blockEntity)
    }

    private fun tickBlockInventory(blockEntity: BlockEntity, storage: Storage, gameTime: Long) {
        if (blockEntity is Container) {
            tickContainer(blockEntity, storage, gameTime)
            return
        }
        blockEntity.getCapability(ForgeCapabilities.ITEM_HANDLER).ifPresent { handler ->
            val writable = handler as? IItemHandlerModifiable ?: return@ifPresent
            for (slot in 0 until writable.slots) {
                FoodInventorySlots.update(writable, slot, ::isTrackedFood) { tick(it, storage, gameTime) }
            }
        }
    }

    private fun hasUnopenedLoot(blockEntity: BlockEntity): Boolean =
        blockEntity is RandomizableContainerBlockEntity &&
            (blockEntity as com.goodcontent.heatpipes.mixin.minecraft.RandomizableContainerBlockEntityAccessor).heatSyncLootTable != null

    private fun isInventory(blockEntity: BlockEntity): Boolean =
        blockEntity is Container || blockEntity.getCapability(ForgeCapabilities.ITEM_HANDLER).isPresent

    private fun inventoryFingerprint(blockEntity: BlockEntity): Int {
        if (hasUnopenedLoot(blockEntity)) return 0
        var result = 1
        var found = false
        fun add(slot: Int, stack: ItemStack) {
            if (!isTrackedFood(stack)) return
            found = true
            result = 31 * result + slot
            result = 31 * result + stack.item.hashCode()
            result = 31 * result + stack.count
            result = 31 * result + (stack.tag?.hashCode() ?: 0)
        }
        if (blockEntity is Container) {
            (0 until blockEntity.containerSize).forEach { add(it, blockEntity.getItem(it)) }
        } else {
            blockEntity.getCapability(ForgeCapabilities.ITEM_HANDLER).ifPresent { handler ->
                (0 until handler.slots).forEach { add(it, handler.getStackInSlot(it)) }
            }
        }
        return if (found) result else 0
    }

    // endregion

    // region Eating

    @SubscribeEvent
    fun onUseStart(event: LivingEntityUseItemEvent.Start) {
        val stack = event.item
        if (!stack.isEdible) return
        val player = event.entity as? ServerPlayer
        player?.let { settle(stack, Storage.AMBIENT, it.level().gameTime) }
        if (isFrozen(stack)) {
            player?.let { FoodThermalEpisodes.onFrozenUseRejected(it, stack) }
            event.isCanceled = true
        }
    }

    @SubscribeEvent
    fun onUseFinish(event: LivingEntityUseItemEvent.Finish) {
        val player = event.entity as? ServerPlayer ?: return
        val current = event.item
        FoodThermalEpisodes.onFoodUseFinished(player, current)
        val stage = if (current.item == FoodItems.SPOILED_MEAT.get() || current.item == FoodItems.SPOILED_PRODUCE.get()) Stage.ROTTEN else stage(current)
        when (stage) {
            Stage.STALE -> player.addEffect(MobEffectInstance(FoodEffects.THIRST.get(), 1200, 3))
            Stage.SPOILED -> {
                player.addEffect(MobEffectInstance(FoodEffects.THIRST.get(), 1200, 7))
                player.addEffect(MobEffectInstance(FoodEffects.MALNOURISHMENT.get(), 1200, 0))
            }
            Stage.ROTTEN, Stage.CONVERTED ->
                player.addEffect(MobEffectInstance(net.minecraft.world.effect.MobEffects.POISON, 100, 9))
            Stage.FRESH -> Unit
        }
    }

    fun freshnessTooltip(stage: Stage): Component {
        val (key, color) = when (stage) {
            Stage.FRESH -> "fresh" to ChatFormatting.GREEN
            Stage.STALE -> "stale" to ChatFormatting.YELLOW
            Stage.SPOILED -> "spoiled" to ChatFormatting.GOLD
            Stage.ROTTEN, Stage.CONVERTED -> "rotten" to ChatFormatting.RED
        }
        return Component.translatable("tooltip.heat_pipes.food_$key").withStyle(color)
    }

    @SubscribeEvent
    fun onTooltip(event: ItemTooltipEvent) {
        val stack = event.itemStack
        if (!stack.isEdible || !stack.tag?.contains(KEY).orFalse()) return
        val p = profile(stack)
        event.toolTip.add(freshnessTooltip(stage(stack)))
        if (isFrozen(stack)) event.toolTip.add(Component.translatable("tooltip.heat_pipes.food_frozen"))
        if (p.days == null) event.toolTip.add(Component.translatable("tooltip.heat_pipes.food_shelf_stable"))
    }

    private fun Boolean?.orFalse() = this == true

    // endregion

    private fun isTrackedFood(stack: ItemStack): Boolean {
        if (!stack.isEdible) return com.goodcontent.heatpipes.api.CookingAgeApi.isCarrier(stack)
        if (FoodItems.SPOILED_MEAT.isPresent && stack.item === FoodItems.SPOILED_MEAT.get()) return false
        if (FoodItems.SPOILED_PRODUCE.isPresent && stack.item === FoodItems.SPOILED_PRODUCE.get()) return false
        return true
    }
}
