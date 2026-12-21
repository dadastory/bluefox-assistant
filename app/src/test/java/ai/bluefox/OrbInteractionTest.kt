package ai.bluefox

import org.junit.Assert.*
import org.junit.Test

class OrbInteractionTest {
    @Test fun holdsAndDragsNeverBecomeClicks() {
        val g = OrbGesture(5)
        g.down()
        g.move(3f, 4f)
        assertEquals(OrbGesture.Phase.PRESS, g.finish())
        g.down()
        g.move(-4f, 4f)
        g.move(0f, 0f)
        assertFalse(g.hold())
        assertEquals(OrbGesture.Phase.DRAG, g.finish())
        g.down()
        assertTrue(g.hold())
        assertFalse(g.hold())
        g.move(100f, 100f)
        assertEquals(OrbGesture.Phase.HELD, g.finish())
        assertEquals(OrbGesture.Phase.NONE, g.finish())
        assertFalse(g.hold())
    }

    @Test fun snapAndRotateInsideSafeFrame() {
        val p = OrbBounds(320, 640, 60, 8)
        assertFalse(p.nearerRight(129))
        assertTrue(p.nearerRight(131))
        assertEquals(8, p.x(-10))
        assertEquals(252, p.edge(true))
        assertEquals(572, p.y(900))
        val l = OrbBounds(640, 320, 60, 8)
        assertEquals(130, l.restore(p.fraction(290)))
        assertEquals(8, l.restore(-1f))
        assertEquals(252, l.restore(2f))
        assertEquals(0, OrbBounds(40, 40, 60, 8).restore(.5f))
    }

    @Test fun onlyCurrentUnexpiredTicketWorksOnce() {
        val t = OrbTicket()
        val id = requireNotNull(t.issue("mic", 1))
        assertNull(t.issue("mic", 2))
        assertNull(t.consume("mic", 3))
        assertNull(OrbTicket().consume(id, 4))
        assertEquals("mic", t.consume(id, 5))
        assertNull(t.consume(id, 6))
        assertNull(t.consume(t.issue("mic", 10), 5010))
        val chat = t.issue("chat", 6000)
        assertEquals("chat", t.consume(chat, 6001))
        val cancelled = t.issue("mic", 7000)
        t.clear()
        assertNull(t.consume(cancelled, 7001))
    }
}
