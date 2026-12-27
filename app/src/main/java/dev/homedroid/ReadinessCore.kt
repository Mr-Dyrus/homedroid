package dev.homedroid

/** Bounded, opt-in log observations. Not a network probe or a guarantee of game health. */
object ReadinessCore {
    enum class Mode { MINECRAFT }
    enum class Status { INACTIVE, UNCONFIRMED, STARTING, READY, STOPPING }
    data class Snapshot(val attempt: Long = 0, val status: Status = Status.INACTIVE)

    private const val MAX_LINE = 2048
    private val color = Regex("\u001b\\[[0-9;]{0,32}m")
    private const val TIME = "(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]"
    // Only known modern Vanilla server-thread and Paper INFO prefixes, not arbitrary logger/plugin groups.
    private val prefix = Regex("^(?:\\[$TIME] \\[Server thread/INFO]: |\\[$TIME INFO]: )(.*)$")
    private val done = Regex("""^Done \([0-9]{1,8}(?:\.[0-9]{1,9})?s\)! For help, type "help"(?: or "\?")?$""")
    private val starting = Regex("^Starting minecraft server version [A-Za-z0-9._+\\-]{1,80}$")

    /** Independent implementation of standard log formats; no upstream parser code is copied. */
    fun observe(mode: Mode, line: String): Status? {
        if (line.length > MAX_LINE) return null
        val plain = color.replace(line, "")
        if (plain.any { it.isISOControl() }) return null
        val message = prefix.matchEntire(plain)?.groupValues?.get(1) ?: return null
        return when (mode) {
            Mode.MINECRAFT -> when {
                done.matches(message) -> Status.READY
                starting.matches(message) -> Status.STARTING
                message == "Stopping server" -> Status.STOPPING
                else -> null
            }
        }
    }

    /** One tracker per supervised daemon. Tokens isolate output/end events across process attempts. */
    class Tracker(private val mode: Mode) {
        @Volatile var snapshot = Snapshot(); private set

        @Synchronized fun begin(): Long {
            snapshot = Snapshot(snapshot.attempt + 1, Status.UNCONFIRMED)
            return snapshot.attempt
        }

        @Synchronized fun line(attempt: Long, line: String) {
            val current = snapshot
            if (attempt != current.attempt || (current.status == Status.INACTIVE || current.status == Status.STOPPING)) return
            val observed = observe(mode, line) ?: return
            // Repeated startup output cannot demote a ready attempt. Stop always wins.
            if (observed == Status.STARTING && current.status == Status.READY) return
            snapshot = current.copy(status = observed)
        }

        @Synchronized fun stopping(attempt: Long = snapshot.attempt) {
            if (attempt == snapshot.attempt && snapshot.status != Status.INACTIVE) {
                snapshot = snapshot.copy(status = Status.STOPPING)
            }
        }

        @Synchronized fun end(attempt: Long) {
            if (attempt == snapshot.attempt) snapshot = snapshot.copy(status = Status.INACTIVE)
        }
    }
}
