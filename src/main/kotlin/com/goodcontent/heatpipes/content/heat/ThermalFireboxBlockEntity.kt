package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.api.HeatStateMath
import com.goodcontent.heatpipes.api.IHeatStorage
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.network.Connection
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.Container
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.crafting.RecipeType
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraftforge.common.ForgeHooks
import net.minecraftforge.common.capabilities.Capability
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.common.util.LazyOptional
import net.minecraftforge.items.ItemStackHandler

class ThermalFireboxBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(HeatSyncRegistries.THERMAL_FIREBOX_BLOCK_ENTITY.get(), pos, state), HeatBlockEntity, IHaveGoggleInformation, ThermalSurfaceMachine {
    override val thermalOutput = "heat_pipes:thermal_firebox"
    private val surface = ThermalSurfaceVariant(this)
    private var heat = AMBIENT_HEAT
    private var burnTicks = 0
    private val presentation = HeatPublication()
    override fun defersHeatUpdate(): Boolean = true
    // A rejected drop remains paid property; another burn cannot overwrite it.
    private var pendingFuelRemainder = ItemStack.EMPTY
    // Older malformed inventory sizes could expose extra slots. Keep their contents drop-safe,
    // but never expose them to the one-slot handler or burn them as if they were the active slot.
    private val extraFuel = mutableListOf<ItemStack>()
    private val fuel = object : ItemStackHandler(1) {
        fun restoreSlot(stack: ItemStack) { stacks[0] = stack }
        override fun isItemValid(slot: Int, stack: ItemStack): Boolean =
            ForgeHooks.getBurnTime(stack, RecipeType.SMELTING) > 0

        override fun onContentsChanged(slot: Int) = changedPresentation()
    }
    private var heatCapability: LazyOptional<IHeatStorage> = LazyOptional.of { this }
    private var itemCapability: LazyOptional<ItemStackHandler> = LazyOptional.of { fuel }

    override fun load(tag: CompoundTag) {
        super.load(tag)
        surface.load(tag)
        heat = HeatStateMath.restore(tag.getFloat(HEAT_KEY), AMBIENT_HEAT, maxHeat())
        burnTicks = tag.getInt(BURN_KEY).coerceAtLeast(0)
        pendingFuelRemainder = ItemStack.of(tag.getCompound(FUEL_REMAINDER_KEY))
        restoreFuel(tag.getCompound(FUEL_KEY))
    }

    override fun saveAdditional(tag: CompoundTag) {
        super.saveAdditional(tag)
        surface.save(tag)
        tag.putFloat(HEAT_KEY, heat)
        tag.putInt(BURN_KEY, burnTicks)
        if (!pendingFuelRemainder.isEmpty) tag.put(FUEL_REMAINDER_KEY, pendingFuelRemainder.save(CompoundTag()))
        val savedFuel = fuel.serializeNBT()
        val items = savedFuel.getList("Items", Tag.TAG_COMPOUND.toInt())
        extraFuel.forEachIndexed { i, stack ->
            items.add(stack.save(CompoundTag()).also { it.putInt("Slot", i + 1) })
        }
        savedFuel.put("Items", items)
        tag.put(FUEL_KEY, savedFuel)
    }

    private fun restoreFuel(saved: CompoundTag) {
        var active = ItemStack.EMPTY
        extraFuel.clear()
        val items = saved.getList("Items", Tag.TAG_COMPOUND.toInt())
        for (i in 0 until items.size) {
            val row = items.getCompound(i)
            val stack = ItemStack.of(row)
            if (stack.isEmpty) continue
            if (row.contains("Slot", Tag.TAG_INT.toInt()) && row.getInt("Slot") == 0 && active.isEmpty) active = stack
            else extraFuel += stack
        }
        fuel.restoreSlot(active)
    }

    override fun getUpdateTag(): CompoundTag = saveWithoutMetadata()
    override fun handleUpdateTag(tag: CompoundTag) = load(tag)
    override fun onDataPacket(net: Connection, pkt: ClientboundBlockEntityDataPacket) { pkt.tag?.let(::handleUpdateTag) }
    override fun getUpdatePacket(): Packet<ClientGamePacketListener> = ClientboundBlockEntityDataPacket.create(this)

    override fun <T : Any> getCapability(cap: Capability<T>, side: Direction?): LazyOptional<T> = when {
        !remove && cap === HeatCapabilities.HEAT -> heatCapability.cast()
        !remove && cap === ForgeCapabilities.ITEM_HANDLER -> itemCapability.cast()
        else -> super.getCapability(cap, side)
    }

    override fun invalidateCaps() {
        super.invalidateCaps()
        heatCapability.invalidate()
        itemCapability.invalidate()
    }

    override fun reviveCaps() {
        super.reviveCaps()
        heatCapability = LazyOptional.of { this }
        itemCapability = LazyOptional.of { fuel }
    }

    override fun getHeat(): Float = heat
    override fun maxHeat(): Float = surface.cappedCapacity(MAX_HEAT)
    override fun getThermalResistance(): Float = surface.resistance()
    override fun applySurface(transfer: Double, envelope: Double, validatedSettings: CompoundTag) {
        surface.apply(transfer, envelope, validatedSettings)
        heat = heat.coerceAtMost(maxHeat())
        changedPresentation()
    }
    override fun resetSurface() { surface.reset(); changedPresentation() }
    override fun storedSurfaceTag(): CompoundTag = surface.storedTag()
    override fun transferRatio(): Float = surface.transferRatio()
    override fun envelopeRatio(): Float = surface.envelopeRatio()

    override fun addHeat(heat: Float) { HeatStateMath.delta(this.heat, heat, maxHeat())?.let(::setHeat) }

    override fun setHeat(heat: Float) {
        if (!heat.isFinite()) return
        val clamped = heat.coerceIn(0f, maxHeat())
        if (clamped == this.heat) return
        this.heat = clamped
        changedPresentation()
    }

    private fun changedPresentation() {
        setChanged()
        presentation.changed()
    }

    override fun addToGoggleTooltip(tooltip: MutableList<Component>, isPlayerSneaking: Boolean): Boolean {
        HeatBlockEntity.addToolTips(this, tooltip)
        return true
    }

    fun insertFuel(stack: ItemStack, simulate: Boolean = false): ItemStack = fuel.insertItem(0, stack, simulate)

    fun extractFuel(simulate: Boolean = false): ItemStack = fuel.extractItem(0, fuel.getSlotLimit(0), simulate)

    fun fuelInventory(): Container = SimpleContainer(2 + extraFuel.size).also { drops ->
        drops.setItem(0, fuel.getStackInSlot(0).copy())
        extraFuel.forEachIndexed { i, stack -> drops.setItem(i + 1, stack.copy()) }
        drops.setItem(extraFuel.size + 1, pendingFuelRemainder.copy())
    }

    private fun publishFuelRemainder() {
        val world = level as? ServerLevel ?: return
        val carried = pendingFuelRemainder
        if (carried.isEmpty) return
        // A direct item entity lets us observe a veto, unlike an unconditional drop helper.
        val drop = ItemEntity(world, blockPos.x + .5, blockPos.y + 1.0, blockPos.z + .5, carried.copy())
        drop.setDefaultPickUpDelay()
        if (world.addFreshEntity(drop)) {
            pendingFuelRemainder = ItemStack.EMPTY
            changedPresentation()
        }
    }

    private fun consumeFuel(): Boolean {
        if (!pendingFuelRemainder.isEmpty) return false
        val stack = fuel.getStackInSlot(0)
        val duration = ForgeHooks.getBurnTime(stack, RecipeType.SMELTING)
        if (duration <= 0) return false
        val remainder = stack.craftingRemainingItem
        stack.shrink(1)
        if (!remainder.isEmpty) {
            if (stack.isEmpty) fuel.setStackInSlot(0, remainder)
            else pendingFuelRemainder = remainder
        }
        burnTicks = duration
        changedPresentation()
        return true
    }

    internal fun serverTick(sync: (BlockEntity) -> Unit = { HeatBlockEntity.trySync(it) }) {
        val previousBurnTicks = burnTicks
        val consumedFuel = burnTicks <= 0 && heat < minOf(HeatSyncConfig.fireboxTargetHeat(), maxHeat()) && consumeFuel()
        if (consumedFuel || level?.gameTime?.rem(20L) == 0L) publishFuelRemainder()
        if (burnTicks > 0) {
            burnTicks--
            // Persist the countdown without notifying comparators or serializing a packet each tick.
            level?.blockEntityChanged(blockPos)
            addHeat(HeatSyncConfig.fireboxHeatPerTick())
        }
        // Publish the final machine state, including burn/fuel changes, only once.
        HeatBlockEntity.transferAround(this, false)
        if (fireboxBurnTransition(previousBurnTicks, burnTicks)) presentation.changed()
        presentation.flush { sync(this) }
    }

    companion object {
        private const val AMBIENT_HEAT = 100f
        private const val MAX_HEAT = 400f
        private const val HEAT_KEY = "Heat"
        private const val BURN_KEY = "BurnTicks"
        private const val FUEL_KEY = "Fuel"
        private const val FUEL_REMAINDER_KEY = "FuelRemainder"

        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun tick(level: Level, pos: BlockPos, state: BlockState, blockEntity: ThermalFireboxBlockEntity) {
            if (!level.isClientSide) blockEntity.serverTick()
        }
    }
}
