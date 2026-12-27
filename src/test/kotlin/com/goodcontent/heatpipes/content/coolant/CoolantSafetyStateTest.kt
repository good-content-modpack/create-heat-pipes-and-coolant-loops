package com.goodcontent.heatpipes.content.coolant

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CoolantSafetyStateTest {
    private val owner = UUID(0, 1)

    @Test fun `partial records do not block starting an owned episode`() {
        val state = CoolantSafetyState()
        state.restore("token", null)
        assertNull(state.pending)
        state.restore(null, owner)
        assertNull(state.pending)
        state.restore("   ", owner)
        assertNull(state.pending)
        assertNotNull(state.begin(900f, 800f, owner) { "new" })
    }

    @Test fun `external cooling retires a saved episode without rewarding later conversion`() {
        val state = CoolantSafetyState()
        state.restore("saved", owner)
        assertNull(state.resolve(790f, 800f))
        assertNull(state.pending)
        assertNull(state.resolve(780f, 800f, 790f))
        assertNull(state.resolve(700f, 800f, 900f))
    }

    @Test fun `only committed threshold crossing earns one recovery and keeps original owner`() {
        val state = CoolantSafetyState()
        val episode = assertNotNull(state.begin(1100f, 800f, owner) { "start" })
        assertNull(state.begin(1050f, 800f, UUID(0, 2)) { error("Already pending") })
        assertNull(state.resolve(1050f, 800f, 1100f))
        assertEquals(episode, state.pending)
        assertEquals(episode, state.resolve(800f, 800f, 1050f))
        assertNull(state.pending)
        assertNull(state.resolve(800f, 800f, 1050f))
    }
}
