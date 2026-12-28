package com.goodcontent.heatpipes.api

import net.minecraft.core.Direction
import kotlin.test.Test
import kotlin.test.fail
import kotlin.test.assertEquals

/** Reproduces the native pipe heat floor and a receiver with limited space. */
class Wave2FluidsHeatConservationTest {
    private class Reservoir(
        private var heat: Float,
        private val minimum: Float,
        private val maximum: Float,
        private val actualAcceptLimit: Float = Float.POSITIVE_INFINITY,
    ) : HeatBlockEntity {
        override fun getHeat() = heat
        override fun maxHeat() = maximum
        override fun addHeat(heat: Float) { addHeat(heat, false) }
        override fun setHeat(heat: Float) { this.heat = heat.coerceIn(minimum, maximum) }
        override fun addHeat(amount: Float, simulate: Boolean): Float {
            val moved = amount.coerceAtMost((maximum - heat).coerceAtLeast(0f))
                .let { if (simulate) it else it.coerceAtMost(actualAcceptLimit) }
            if (!simulate) setHeat(heat + moved)
            return moved
        }
        override fun extractHeat(amount: Float, simulate: Boolean): Float {
            val moved = amount.coerceAtMost((heat - minimum).coerceAtLeast(0f))
            if (!simulate) setHeat(heat - moved)
            return moved
        }
    }

    @Test
    fun `pipe near native floor transfers only extractable heat`() {
        val pipe = Reservoir(105f, 100f, 400f)
        val receiver = Reservoir(10f, 0f, 400f)
        assertEquals(5f, HeatBlockEntity.settleHeat(pipe, receiver, 80f))
        assertEquals(100f, pipe.getHeat())
        assertEquals(15f, receiver.getHeat())
        assertEquals(115f, pipe.getHeat() + receiver.getHeat())
    }

    @Test
    fun `receiver saturation and reduced actual acceptance cannot duplicate or lose heat`() {
        val sender = Reservoir(200f, 0f, 400f)
        val receiver = Reservoir(147f, 0f, 150f, actualAcceptLimit = 1f)
        assertEquals(1f, HeatBlockEntity.settleHeat(sender, receiver, 80f))
        assertEquals(199f, sender.getHeat())
        assertEquals(148f, receiver.getHeat())
        assertEquals(347f, sender.getHeat() + receiver.getHeat())
    }

    @Test
    fun `invalid quotes never reach commitment or later capability calls`() {
        val sender = Reservoir(200f, 0f, 400f)
        val receiver = Reservoir(100f, 0f, 400f)
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 81f)) {
            val badSender = object : IHeatStorage by sender {
                override fun extractHeat(amount: Float, simulate: Boolean): Float {
                    if (!simulate) fail("Invalid sender quote admitted a committed extraction")
                    return invalid
                }
            }
            val uncalledReceiver = object : HeatBlockEntity by receiver {
                override fun addHeat(amount: Float, simulate: Boolean): Float = fail("Invalid sender quote reached receiver")
            }
            assertEquals(0f, HeatBlockEntity.settleHeat(badSender, uncalledReceiver, 80f))
            val badReceiver = object : IHeatStorage by receiver {
                override fun addHeat(amount: Float, simulate: Boolean): Float {
                    if (!simulate) fail("Invalid receiver quote admitted committed insertion")
                    return invalid
                }
            }
            assertEquals(0f, HeatBlockEntity.settleHeat(sender, badReceiver, 80f))
        }
        assertEquals(200f, sender.getHeat())
        assertEquals(100f, receiver.getHeat())
    }

    @Test
    fun `extract-only external output is debited only for actual native receiver acceptance`() {
        val sender = Reservoir(200f, 0f, 400f)
        val oneWay = object : IHeatStorage by sender {
            override fun canAdd(side: Direction?) = false
            override fun canExtract(side: Direction?) = side == Direction.WEST
            override fun addHeat(amount: Float, simulate: Boolean): Float = fail("Attempted to refund extract-only provider")
        }
        val receiver = Reservoir(147f, 0f, 150f, actualAcceptLimit = 1f)
        assertEquals(0f, HeatBlockEntity.settleHeat(oneWay, receiver, 80f, Direction.EAST))
        assertEquals(1f, HeatBlockEntity.settleHeat(oneWay, receiver, 80f, Direction.WEST))
        assertEquals(199f, sender.getHeat())
        assertEquals(148f, receiver.getHeat())
        val unowned = object : IHeatStorage by receiver {}
        assertEquals(0f, HeatBlockEntity.settleHeat(oneWay, unowned, 80f, Direction.WEST))
        assertEquals(199f, sender.getHeat())
    }

    @Test
    fun `native receiver rolls back provisional credit when external extraction underdelivers`() {
        val sender = Reservoir(200f, 0f, 400f)
        val external = object : IHeatStorage by sender {
            override fun extractHeat(amount: Float, simulate: Boolean): Float =
                sender.extractHeat(if (simulate) amount else amount.coerceAtMost(2f), simulate)
        }
        val receiver = Reservoir(147f, 0f, 150f)
        assertEquals(2f, HeatBlockEntity.settleHeat(external, receiver, 80f))
        assertEquals(198f, sender.getHeat())
        assertEquals(149f, receiver.getHeat())
    }

    @Test
    fun `partially rejected transfer can restore native excess`() {
        val receiver = Reservoir(147f, 0f, 150f, actualAcceptLimit = 1f)
        val overheated = object : HeatBlockEntity {
            private var heat = 450f
            override fun getHeat() = heat
            override fun maxHeat() = 400f
            override fun addHeat(heat: Float) { this.heat += heat }
            override fun setHeat(heat: Float) { this.heat = heat }
        }
        assertEquals(1f, HeatBlockEntity.settleHeat(overheated, receiver, 80f))
        assertEquals(449f, overheated.getHeat())
        assertEquals(148f, receiver.getHeat())
    }

    @Test
    fun `absent capacity and invalid requests are inert`() {
        val sender = Reservoir(100f, 100f, 400f)
        val receiver = Reservoir(0f, 0f, 400f)
        assertEquals(0f, HeatBlockEntity.settleHeat(sender, receiver, 80f))
        assertEquals(0f, HeatBlockEntity.settleHeat(sender, receiver, Float.NaN))
        assertEquals(100f, sender.getHeat())
        assertEquals(0f, receiver.getHeat())
    }
}
