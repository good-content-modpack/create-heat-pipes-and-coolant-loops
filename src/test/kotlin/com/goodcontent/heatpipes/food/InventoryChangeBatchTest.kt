package com.goodcontent.heatpipes.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class InventoryChangeBatchTest {
    @Test
    fun `linked inventory notifications survive while cycles are deferred`() {
        data class Owner(val id: Int)
        val first = Owner(0)
        val linked = Owner(0) // equals() is deliberately not the same as ownership.
        val batch = InventoryChangeBatch<Owner>()
        batch.offer(first, false)
        val visited = mutableListOf<Owner>()
        val deferred = batch.drain { owner, force ->
            visited += owner
            if (owner === first) {
                batch.offer(first, true)
                batch.offer(linked, false)
                batch.offer(linked, true)
            } else {
                assertEquals(true, force)
                batch.offer(first, false)
            }
        }
        assertEquals(2, visited.size)
        assertSame(first, visited[0])
        assertSame(linked, visited[1])
        assertEquals(1, deferred.size)
        assertSame(first, deferred.single().first)
        assertEquals(false, deferred.single().second)
    }

    @Test
    fun `reschedules overflow instead of losing queued work`() {
        val batch = InventoryChangeBatch<Any>()
        val owners = List(InventoryChangeBatch.BUDGET + 1) { Any() }
        owners.forEach { batch.offer(it, true) }
        val visit = mutableListOf<Any>()
        val deferred = batch.drain { owner, _ -> visit += owner }
        assertEquals(owners.dropLast(1), visit)
        assertEquals(listOf(owners.last() to true), deferred)
    }
}
