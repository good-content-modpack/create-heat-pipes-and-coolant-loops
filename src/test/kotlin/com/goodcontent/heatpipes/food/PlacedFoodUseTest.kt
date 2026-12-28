package com.goodcontent.heatpipes.food

import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlacedFoodUseTest {
    @Test
    fun `offhand input snapshot survives consumption`() {
        TestMinecraftBootstrap.bootstrap()
        val used = ItemStack(Items.CAKE).also { it.orCreateTag.putInt("test_age", 20) }
        val capture = PlacedFoodUse.Use(null, null, InteractionHand.OFF_HAND, used)
        var paid: ItemStack? = null
        capture.capture { paid = capture.original }
        used.shrink(1)
        capture.complete(InteractionResult.CONSUME)
        assertEquals(InteractionHand.OFF_HAND, capture.hand)
        assertEquals(1, paid!!.count)
        assertEquals(20, paid!!.tag!!.getInt("test_age"))
    }

    @Test
    fun `a canceled placement cannot publish its captured row`() {
        TestMinecraftBootstrap.bootstrap()
        val capture = PlacedFoodUse.Use(null, null, InteractionHand.OFF_HAND, ItemStack(Items.CAKE))
        var published: ItemStack? = null
        capture.capture { published = capture.original }
        capture.complete(InteractionResult.FAIL)
        capture.complete(InteractionResult.CONSUME)
        assertNull(published)
    }
}
