package com.goodcontent.heatpipes.food

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.ChunkPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NativePlacedAgeDataTest {
    @Test fun `stale provenance is retired on bite without dating later portions`() {
        TestMinecraftBootstrap.bootstrap()
        val cake = Blocks.CAKE.defaultBlockState()
        val data = NativePlacedAgeData()
        val pos = BlockPos(2, 5, 8)
        data.placed(pos, cake, 5, ItemStack(Items.CAKE))
        data.setDirty(false)
        assertFalse(data.debit(pos, cake, 4).isPresent)
        assertTrue(data.isDirty)
        assertFalse(data.debit(pos, cake, 5).isPresent)
        assertTrue(data.save(CompoundTag()).getList("entries", Tag.TAG_COMPOUND.toInt()).isEmpty())
    }

    @Test fun `a registered but unrelated original cannot become a native placed portion`() {
        TestMinecraftBootstrap.bootstrap()
        val cake = Blocks.CAKE.defaultBlockState()
        val data = NativePlacedAgeData()
        val first = BlockPos(1, 10, 0)
        val second = BlockPos(2, 10, 0)
        assertFailsWith<IllegalArgumentException> { data.placed(first, cake, 2, ItemStack(Items.BREAD)) }
        data.placed(first, cake, 2, ItemStack(Items.CAKE))
        data.placed(second, cake, 3, ItemStack(Items.CAKE))
        val save = data.save(CompoundTag())
        save.getList("entries", Tag.TAG_COMPOUND.toInt()).getCompound(0).put("original", ItemStack(Items.BREAD).save(CompoundTag()))
        val loaded = NativePlacedAgeData.load(save)
        assertFalse(loaded.debit(first, cake, 2).isPresent)
        assertTrue(loaded.debit(second, cake, 3).orElseThrow().`is`(Items.CAKE))
    }

    @Test fun `retirement cannot erase a replacement row or interrupt a final paid bite`() {
        TestMinecraftBootstrap.bootstrap()
        val data = NativePlacedAgeData()
        val cake = Blocks.CAKE.defaultBlockState()
        val pos = BlockPos(0, 10, 0)
        data.placed(pos, cake, 1, ItemStack(Items.CAKE))
        val removedBeforeBiteEvent = data.retireExisting(pos)!!
        assertTrue(data.debit(pos, cake, 1).isPresent)
        data.placed(pos, cake, 3, ItemStack(Items.CAKE))
        removedBeforeBiteEvent.run()
        val removedForReal = data.retireExisting(pos)!!
        data.setDirty(false)
        removedForReal.run()
        assertTrue(data.isDirty)
        assertFalse(data.debit(pos, cake, 3).isPresent)
    }

    @Test fun `chunk reconciliation keeps only matching rows and never queries another chunk`() {
        TestMinecraftBootstrap.bootstrap()
        val data = NativePlacedAgeData()
        val cake = Blocks.CAKE.defaultBlockState()
        val valid = BlockPos(0, 10, 0)
        val gone = BlockPos(1, 10, 0)
        val otherChunk = BlockPos(20, 10, 0)
        for (pos in listOf(valid, gone, otherChunk)) data.placed(pos, cake, 3, ItemStack(Items.CAKE))
        data.setDirty(false)
        data.reconcileChunk(ChunkPos(valid), { pos ->
            check(pos == valid || pos == gone)
            if (pos == valid) cake else Blocks.AIR.defaultBlockState()
        }, { 3 })
        assertTrue(data.isDirty)
        assertFalse(data.debit(gone, cake, 3).isPresent)
        assertTrue(data.debit(valid, cake, 3).isPresent)
        assertTrue(data.debit(otherChunk, cake, 3).isPresent)
    }

    @Test fun `cold edible original ages in ambient after placement even across reload`() {
        TestMinecraftBootstrap.bootstrap()
        val data = NativePlacedAgeData()
        val state = Blocks.SWEET_BERRY_BUSH.defaultBlockState()
        val pos = BlockPos(0, 10, 0)
        val original = ItemStack(state.block.asItem(), 3)
        assertTrue(original.isEdible)
        val cold = FoodThermalService.Storage.COLD
        val ambient = FoodThermalService.Storage.AMBIENT
        FoodThermalService.settle(original, cold, 100)
        data.placedAt(pos, state, 2, original, 1100)
        val loaded = NativePlacedAgeData.load(data.save(CompoundTag()))
        val paid = loaded.debit(pos, state, 2).orElseThrow()
        assertEquals(1, paid.count)
        FoodThermalService.settle(paid, ambient, 2100)
        assertTrue(kotlin.math.abs(paid.orCreateTag.getCompound("heat_pipes_food").getDouble("decay") - 1100.0 / 24000) < 1e-9)
        assertEquals(100L, original.orCreateTag.getCompound("heat_pipes_food").getLong("last_time"))
    }

    @Test fun `missing block on one row does not prevent reloading other rows`() {
        TestMinecraftBootstrap.bootstrap()
        val data = NativePlacedAgeData()
        val cake = Blocks.CAKE.defaultBlockState()
        val first = BlockPos(0, 10, 0)
        val second = BlockPos(1, 10, 0)
        data.placed(first, cake, 2, ItemStack(Items.CAKE))
        data.placed(second, cake, 4, ItemStack(Items.CAKE))
        val save = data.save(CompoundTag())
        val rows = save.getList("entries", Tag.TAG_COMPOUND.toInt()) as ListTag
        rows.getCompound(0).putString("block", "removed_mod:food")
        val before = save.copy()
        val loaded = NativePlacedAgeData.load(save)
        assertEquals(before, save)
        assertFalse(loaded.debit(first, cake, 2).isPresent)
        assertTrue(loaded.debit(second, cake, 4).orElseThrow().`is`(Items.CAKE))
        val roundTrip = NativePlacedAgeData.load(loaded.save(CompoundTag()))
        assertTrue(roundTrip.debit(second, cake, 3).isPresent)
    }
}
