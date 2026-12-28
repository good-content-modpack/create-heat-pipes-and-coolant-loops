package com.goodcontent.heatpipes.content.coolant

import com.goodcontent.heatpipes.content.coolant.CoolantClientState.Mode
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import java.util.UUID
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CoolantClientStateTest {
    private fun definition(name: String, amount: Float = 2f) = LiquidCoolantDefinition(
        ResourceLocation.parse("test:$name"), ResourceLocation.parse("test:${name}_cold"),
        ResourceLocation.parse("test:${name}_hot"), amount, amount,
    )

    @Test fun `episodes are keyed by their exchanger dimension and legacy tokens round trip unchanged`() {
        val nonce = UUID(0, 42)
        val pos = BlockPos(18, 70, 4)
        val overworld = coolantEpisodeId(ResourceLocation.parse("minecraft:overworld"), pos, nonce)
        val nether = coolantEpisodeId(ResourceLocation.parse("minecraft:the_nether"), pos, nonce)
        assertNotEquals(overworld, nether)
        val state = CoolantSafetyState()
        state.restore("historical-token", nonce)
        assertEquals("historical-token", state.resolve(1f, 2f, 3f)?.token)
    }

    @Test fun `view projection carries only visible fields and server mode`() {
        val tank = CompoundTag().also { it.putInt("Amount", 100) }
        val packet = CoolantClientState.encode(110f, tank, Mode.COOLING) { it.putFloat("surface", 1.2f) }
        assertEquals(setOf("Heat", "Tank", "CoolantMode", "surface"), packet.allKeys)
        assertEquals(110f, CoolantClientState.readHeat(packet))
        assertEquals(100, packet.getCompound("Tank").getInt("Amount"))
        assertEquals(Mode.COOLING, CoolantClientState.readMode(packet))
        packet.putString("CoolantMode", "unknown")
        assertEquals(Mode.NONE, CoolantClientState.readMode(packet))
    }

    @Test fun `definitions retain a complete old snapshot until all new pairs are prepared`() {
        val index = CoolantDefinitions()
        val old = definition("old")
        index.rebuild { addDisjointCoolant(it, old) }
        val prior = index.snapshot
        val a = definition("a")
        val b = definition("b")
        index.rebuild { stage ->
            addDisjointCoolant(stage, a)
            assertSame(prior, index.snapshot)
            assertEquals(setOf(old.hotFluid, old.coldFluid), index.snapshot.keys)
            addDisjointCoolant(stage, b)
            assertSame(prior, index.snapshot)
        }
        assertEquals(setOf(a.hotFluid, a.coldFluid, b.hotFluid, b.coldFluid), index.snapshot.keys)
        assertEquals(setOf(old.hotFluid, old.coldFluid), prior.keys)
    }

    @Test fun `visible changes coalesce and removed definitions clear the published mode`() {
        val water = definition("water")
        val index = CoolantDefinitions()
        val publication = CoolantViewPublication()
        var tankFluid = water.coldFluid
        var lookups = 0
        fun flush() = publication.consume(index.snapshot) { lookups++; CoolantClientState.mode(tankFluid, index.snapshot) }
        assertFalse(flush()) // Unsupported at first.
        assertFalse(flush())
        assertEquals(1, lookups)
        index.rebuild { addDisjointCoolant(it, water) }
        assertTrue(flush()) // Reload enables heating without a tank change.
        assertFalse(flush())
        tankFluid = water.hotFluid
        publication.tankChanged()
        publication.visibleChanged()
        publication.visibleChanged()
        assertTrue(flush())
        assertFalse(flush())
        index.rebuild {}
        assertTrue(flush()) // Send absence rather than retaining stale cooling mode.
        assertFalse(flush())
        publication.visibleChanged() // An external heat write without network movement.
        assertTrue(flush())
        assertFalse(flush())
        assertEquals(4, lookups)
    }

    @Test fun `only effective transfer retries a failed exchange within the same tick`() {
        val water = definition("water", 20f)
        assertNull(CoolantExchangeLogic.computeExchange(water.coldFluid, 1000, 10f, 800f, water))
        assertFalse(CoolantExchangeLogic.shouldRetry(false, 10f, 10f))
        assertTrue(CoolantExchangeLogic.shouldRetry(false, 10f, 20f))
        assertEquals(water.hotFluid, CoolantExchangeLogic.computeExchange(water.coldFluid, 1000, 20f, 800f, water)?.targetFluid)
        assertFalse(CoolantExchangeLogic.shouldRetry(true, 10f, 20f))
    }
}
