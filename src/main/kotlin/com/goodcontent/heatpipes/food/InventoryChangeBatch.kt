package com.goodcontent.heatpipes.food

import java.util.IdentityHashMap

/** An inventory may synchronously publish a different inventory while its own slots are settling. */
internal class InventoryChangeBatch<T : Any> {
    private val queue = ArrayDeque<T>()
    private val pending = IdentityHashMap<T, Boolean>()
    private var active: T? = null

    fun offer(owner: T, force: Boolean) {
        if (active === owner) return // Our own setChanged notification is not a new inventory.
        val previous = pending.put(owner, force || pending[owner] == true)
        if (previous == null) queue.addLast(owner)
    }

    fun drain(visit: (T, Boolean) -> Unit): List<Pair<T, Boolean>> {
        val visited = IdentityHashMap<T, Boolean>()
        val later = mutableListOf<Pair<T, Boolean>>()
        var count = 0
        while (queue.isNotEmpty()) {
            val owner = queue.removeFirst()
            val force = pending.remove(owner) == true
            if (count >= BUDGET || visited.put(owner, true) != null) {
                later += owner to force
                continue
            }
            active = owner
            try { visit(owner, force) }
            finally { active = null }
            count++
        }
        return later
    }

    companion object { internal const val BUDGET = 128 }
}
