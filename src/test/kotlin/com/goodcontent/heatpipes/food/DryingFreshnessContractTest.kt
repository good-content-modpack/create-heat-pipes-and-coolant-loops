package com.goodcontent.heatpipes.food

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

class DryingFreshnessContractTest {
    @Test
    fun `rack accepts fresh inputs but rejects stale and already stale catalogued foods`() {
        TestMinecraftBootstrap.bootstrap()
        val fresh = ItemStack(Items.BEEF)
        FoodThermalService.state(fresh, FoodThermalService.Storage.AMBIENT, 0L)
        assertTrue(FoodThermalService.canDryAt(fresh, 23_999L))
        assertFalse(FoodThermalService.canDryAt(fresh, 24_000L))

        val alreadyStale = ItemStack(Items.COD)
        FoodThermalService.state(alreadyStale, FoodThermalService.Storage.AMBIENT, 100L).putDouble("decay", 1.0)
        assertFalse(FoodThermalService.canDryAt(alreadyStale, 100L))
    }

    @Test
    fun `drying freshness settles preservation without mutating its input`() {
        TestMinecraftBootstrap.bootstrap()
        val refrigerated = ItemStack(Items.SALMON)
        FoodThermalService.state(refrigerated, FoodThermalService.Storage.COLD, 0L)
        val before = refrigerated.tag!!.copy()

        assertTrue(FoodThermalService.canDryAt(refrigerated, 24_000L))
        assertEquals(before, refrigerated.tag)

        val frozen = ItemStack(Items.PORKCHOP)
        FoodThermalService.state(frozen, FoodThermalService.Storage.FROZEN, 0L)
        assertTrue(FoodThermalService.canDryAt(frozen, 240_000L))
    }

    @Test
    fun `legacy read only eligibility matches same tick migration`() {
        TestMinecraftBootstrap.bootstrap()
        for (legacyVersion in listOf(0, 3, 4)) {
            val stock = ItemStack(Items.BEEF)
            val tag = FoodThermalService.state(stock, FoodThermalService.Storage.AMBIENT, 20)
            if (legacyVersion == 0) tag.remove("version") else tag.putInt("version", legacyVersion)
            tag.putDouble("decay", 0.9)
            tag.putDouble("preservation_rate", 1.0)
            val before = stock.tag!!.copy()
            assertTrue(FoodThermalService.canDryAt(stock, 100_000))
            assertEquals(before, stock.tag)
            val settled = stock.copy()
            FoodThermalService.settle(settled, FoodThermalService.Storage.AMBIENT, 100_000)
            assertEquals(FoodThermalService.canDryAt(stock, 100_000), FoodThermalService.canDryAt(settled, 100_000))
        }
    }

    @Test
    fun `malformed saved decay cannot pass dry rack freshness`() {
        TestMinecraftBootstrap.bootstrap()
        val stock = ItemStack(Items.BEEF)
        val tag = FoodThermalService.state(stock, FoodThermalService.Storage.AMBIENT, 0)
        tag.putDouble("rate", Double.NaN)
        tag.putDouble("decay", Double.NaN)
        assertFalse(FoodThermalService.canDryAt(stock, 100_000))
    }

    @Test
    fun `Hexerei rack mixin checks freshness at its pinned recipe match boundary`() {
        val mixins = Files.readString(Path.of("src/main/resources/heat_pipes.mixins.json"))
        val mixin = Files.readString(
            Path.of("src/main/java/com/goodcontent/heatpipes/mixin/hexerei/DryingRackRecipeMixin.java"),
        )
        assertTrue(mixins.contains("hexerei.DryingRackRecipeMixin"))
        assertTrue(mixin.contains("@Inject("))
        assertTrue(mixin.contains("matches(Lnet/minecraft/world/SimpleContainer;Lnet/minecraft/world/level/Level;)Z"))
        assertTrue(mixin.contains("FoodThermalService.canDryAt(input, level.getGameTime())"))
        assertTrue(mixin.contains("FoodThermalService.carryDryingState"))
    }
}
