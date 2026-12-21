package ai.bluefox

import java.util.UUID
import kotlin.math.roundToInt

/** Coordinates relative to the window's fitted, safe frame. */
internal class OrbBounds(width: Int, height: Int, size: Int, margin: Int) {
    private val maxX = (width - size).coerceAtLeast(0)
    private val maxY = (height - size).coerceAtLeast(0)
    private val left = minOf(maxX / 2, margin)
    private val right = maxX - left
    private val top = minOf(maxY / 2, margin)
    private val bottom = maxY - top

    fun x(value: Int) = value.coerceIn(left, right)
    fun y(value: Int) = value.coerceIn(top, bottom)
    fun edge(onRight: Boolean) = if (onRight) right else left
    fun nearerRight(x: Int) = x >= maxX - x
    fun fraction(y: Int) = (y(y) - top).toFloat() / (bottom - top).coerceAtLeast(1)
    fun restore(fraction: Float) = top + ((bottom - top) * fraction.coerceIn(0f, 1f)).roundToInt()
}

internal class OrbGesture(private val slop: Int) {
    enum class Phase { NONE, PRESS, DRAG, HELD }
    var phase = Phase.NONE
        private set
    fun down() { phase = Phase.PRESS }
    fun move(dx: Float, dy: Float) {
        if (phase == Phase.PRESS && dx * dx + dy * dy > slop * slop) phase = Phase.DRAG
    }
    fun hold(): Boolean {
        if (phase != Phase.PRESS) return false
        phase = Phase.HELD
        return true
    }
    fun finish(): Phase = phase.also { phase = Phase.NONE }
}

/** Main-thread only. Neither a restored intent nor an intent extra can specify the action. */
internal class OrbTicket {
    private var nonce: String? = null
    private var action = ""
    private var expiry = 0L

    fun issue(request: String, now: Long): String? {
        if (nonce != null && now < expiry) return null
        action = request
        expiry = now + 5_000
        return UUID.randomUUID().toString().also { nonce = it }
    }

    fun consume(candidate: String?, now: Long): String? {
        if (now >= expiry) clear()
        if (candidate == null || candidate != nonce) return null
        clear()
        return action
    }

    fun clear() { nonce = null }
}
