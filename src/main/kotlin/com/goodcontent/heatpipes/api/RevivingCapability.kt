package com.goodcontent.heatpipes.api

import net.minecraftforge.common.util.LazyOptional

/** Forge invalidates attached handles but reuses the provider when it revives the dispatcher. */
internal class RevivingCapability<T : Any>(private val make: () -> T) {
    private var current: LazyOptional<T>? = null

    @Synchronized
    fun handle(): LazyOptional<T> = current ?: LazyOptional.of(make).also { current = it }

    fun invalidate() {
        val previous = synchronized(this) {
            current.also { current = null }
        }
        // Call listeners outside the lock; callers with the old handle can never see the new value.
        previous?.invalidate()
    }
}
