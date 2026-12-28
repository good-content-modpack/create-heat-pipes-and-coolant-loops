package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.api.HeatStateMath
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.mojang.authlib.GameProfile
import java.util.UUID
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.common.util.FakePlayerFactory
import net.minecraftforge.gametest.GameTestHolder
import net.minecraftforge.gametest.PrefixGameTestTemplate

@GameTestHolder(HeatSyncMod.MOD_ID)
@PrefixGameTestTemplate(false)
class ThermalFireboxGameTests {
    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun consumesFuelBeforeProducingHeat(helper: GameTestHelper) {
        val pos = BlockPos(1, 1, 1)
        helper.setBlock(pos, HeatSyncRegistries.THERMAL_FIREBOX.get())
        val firebox = requireNotNull(helper.getBlockEntity(pos) as? ThermalFireboxBlockEntity)
        val inventory = firebox.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve()
            .orElseThrow { IllegalStateException("Thermal firebox item capability was unavailable") }
        val forged = firebox.saveWithoutMetadata()
        val savedFuel = CompoundTag().also { tag ->
            tag.putInt("Size", 0)
            tag.put("Items", ListTag().also { items ->
                items.add(ItemStack(Items.COAL, 4).save(CompoundTag()).also { it.putInt("Slot", 0) })
                items.add(ItemStack(Items.CHARCOAL, 2).save(CompoundTag()).also { it.putInt("Slot", 3) })
            })
        }
        forged.put("Fuel", savedFuel)
        firebox.load(forged)
        firebox.load(firebox.saveWithoutMetadata())
        helper.assertTrue(inventory.slots == 1 && inventory.getStackInSlot(0).count == 4,
            "Invalid saved inventory size cannot discard or resize the active slot")
        helper.assertTrue(firebox.fuelInventory().getItem(1).`is`(Items.CHARCOAL) && firebox.fuelInventory().getItem(1).count == 2,
            "Fuel from malformed extra slots must survive a resave and be available to native block drops")
        withdrawWithPartialRoom(helper, pos)
        val remainder = inventory.insertItem(0, ItemStack(Items.COAL), false)
        require(remainder.isEmpty) { "Thermal firebox rejected valid furnace fuel" }

        val beforeHeat = firebox.getHeat()
        val starts = beforeHeat < minOf(HeatSyncConfig.fireboxTargetHeat(), firebox.maxHeat())
        val expected = if (starts) HeatStateMath.delta(beforeHeat, HeatSyncConfig.fireboxHeatPerTick(), firebox.maxHeat()) ?: beforeHeat else beforeHeat
        ThermalFireboxBlockEntity.tick(helper.level, helper.absolutePos(pos), helper.getBlockState(pos), firebox)

        helper.succeedIf {
            helper.assertTrue(inventory.getStackInSlot(0).count == (if (starts) 0 else 1), "Firebox fuel use disagreed with configured ignition target")
            helper.assertTrue(firebox.getHeat() == expected, "Expected configured heat $expected, found ${firebox.getHeat()}")
        }
    }

    private fun withdrawWithPartialRoom(helper: GameTestHelper, relative: BlockPos) {
        val pos = helper.absolutePos(relative)
        val center = Vec3.atCenterOf(pos)
        val player = FakePlayerFactory.get(helper.level, GameProfile(UUID.randomUUID(), "firebox-test"))
        player.setPos(center.x, center.y, center.z)
        val bounds = AABB(pos).inflate(2.0)
        fun drops() = helper.level.getEntitiesOfClass(ItemEntity::class.java, bounds) { it.item.`is`(Items.COAL) }
        val previous = drops().toSet()
        try {
            for (i in 0 until player.inventory.items.size) player.inventory.setItem(i, ItemStack(Items.COBBLESTONE, 64))
            player.inventory.setItem(0, ItemStack(Items.COAL, 63))
            val hit = BlockHitResult(center, Direction.UP, pos, false)
            val result = helper.getBlockState(relative).use(helper.level, player, InteractionHand.OFF_HAND, hit)
            helper.assertTrue(result.consumesAction() && player.inventory.getItem(0).count == 64,
                "Withdrawal must fill the one available inventory space")
            helper.assertTrue(drops().filterNot { it in previous }.sumOf { it.item.count } == 3,
                "Withdrawal must drop all three uninserted fuel items")
        } finally {
            drops().filterNot { it in previous }.forEach { it.discard() }
            player.inventory.clearContent()
        }
    }
}
