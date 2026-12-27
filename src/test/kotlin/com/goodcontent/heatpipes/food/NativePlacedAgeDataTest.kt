package com.goodcontent.heatpipes.food

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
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
