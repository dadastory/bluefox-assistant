package ai.bluefox

/** All clocks count 20 ms of captured audio, not inference or scheduling time. */
internal class StreamingTurn(followUp: Boolean) {
    private val noInput = if (followUp) 200 else 350
    private var heard = false
    private var quiet = 0
    private var stable = 0
    private var endpoint = false
    private var prefix = ""
    private var partial = ""
    var text = ""
        private set
    val waiting get() = heard && quiet >= 20
    val done get() = when {
        !heard -> quiet >= noInput
        text.isBlank() -> quiet >= 160
        stable < 40 -> false
        endpoint && text.length >= 4 -> quiet >= 100
        else -> quiet >= 135
    }
    val result get() = if (heard && done) text else ""

    fun frame(speech: Boolean) {
        if (speech) {
            heard = true
            endpoint = false
            quiet = 0
        } else quiet++
        stable++
    }

    /** A decoder hypothesis replaces its own segment; only reset seals it. */
    fun hypothesis(raw: String) {
        val value = raw.trim()
        if (value == partial) return
        partial = value
        endpoint = false
        stable = 0
        text = when {
            prefix.isEmpty() -> value
            value.isEmpty() -> prefix
            prefix.last().code < 128 && value.first().code < 128 -> "$prefix $value"
            else -> prefix + value
        }
    }

    fun seal() {
        prefix = text
        partial = ""
        endpoint = waiting
    }
}
