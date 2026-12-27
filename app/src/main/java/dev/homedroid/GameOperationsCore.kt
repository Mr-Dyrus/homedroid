package dev.homedroid

import org.json.JSONObject
import java.util.ArrayDeque
import java.util.UUID

/** One game job admitted at a time, with bounded in-memory results independent of global Jobs. */
object GameOperationsCore {
    const val HISTORY_LIMIT = 32
    enum class Kind { START, STOP, RESTART, RUNTIME, INSTALL }
    enum class State { QUEUED, RUNNING, CANCELLING, SUCCEEDED, FAILED, CANCELLED }
    data class Operation(val id: String, val kind: Kind, val instanceId: String?, val java: Int?, val state: State, val error: String? = null, val bytes: Long = 0, val total: Long? = null) {
        fun json() = JSONObject().put("id", id).put("kind", kind.name.lowercase())
            .put("instanceId", instanceId ?: JSONObject.NULL).put("java", java ?: JSONObject.NULL)
            .put("state", state.name.lowercase()).put("error", error ?: JSONObject.NULL)
            .put("cancellable", state == State.QUEUED).put("bytes", bytes).put("total", total ?: JSONObject.NULL)
    }
    class Tracker {
        private var active: Operation? = null
        private val history = ArrayDeque<Operation>()
        @Synchronized fun current(): Operation? = active
        @Synchronized fun recent(): List<Operation> = history.toList().asReversed()
        @Synchronized fun latest(instanceId: String? = null): Operation? =
            active?.takeIf { it.instanceId == instanceId } ?: history.toList().lastOrNull { it.instanceId == instanceId }
        @Synchronized fun enqueue(kind: Kind, instanceId: String? = null, java: Int? = null): Operation {
            check(active == null) { "A game operation is already pending" }
            if (instanceId != null) GameServersCore.checkId(instanceId)
            require((kind == Kind.RUNTIME) == (instanceId == null))
            require(if (kind == Kind.RUNTIME) java in setOf(17, 21, 25) else java == null)
            return Operation("op-" + UUID.randomUUID().toString().replace("-", ""), kind, instanceId, java, State.QUEUED).also { active = it }
        }
        @Synchronized fun progress(id: String, bytes: Long, total: Long?) {
            val op = active?.takeIf { it.id == id && it.state == State.RUNNING && it.kind == Kind.INSTALL } ?: return
            require(bytes >= op.bytes && bytes <= GameServersCore.MAX_JAR && (total == null || total in bytes..GameServersCore.MAX_JAR))
            active = op.copy(bytes = bytes, total = total)
        }
        /** A cancellation remains admitted until the executor acknowledges it: no unbounded no-op queue. */
        @Synchronized fun cancel(id: String): Boolean {
            val op = active?.takeIf { it.id == id && it.state == State.QUEUED } ?: return false
            active = op.copy(state = State.CANCELLING)
            return true
        }
        @Synchronized fun claim(id: String): Boolean {
            val op = active?.takeIf { it.id == id } ?: return false
            if (op.state == State.CANCELLING) { record(op.copy(state = State.CANCELLED)); return false }
            if (op.state != State.QUEUED) return false
            active = op.copy(state = State.RUNNING)
            return true
        }
        @Synchronized fun finish(id: String, error: String? = null) {
            val op = active?.takeIf { it.id == id } ?: return
            if (op.state == State.CANCELLING) { record(op.copy(state = State.CANCELLED)); return }
            check(op.state == State.RUNNING || (op.state == State.QUEUED && error != null))
            record(op.copy(state = if (error == null) State.SUCCEEDED else State.FAILED, error = error?.take(2048)))
        }
        /** A new service cannot execute callbacks discarded by the old executor's shutdown. */
        @Synchronized fun abandonQueued(error: String): String? {
            val op = active ?: return null
            if (op.state == State.RUNNING) return null // Keep admission until live work actually finishes.
            record(op.copy(state = if (op.state == State.CANCELLING) State.CANCELLED else State.FAILED, error = if (op.state == State.CANCELLING) null else error.take(2048)))
            return op.id
        }
        @Synchronized fun forget(instanceId: String) { history.removeAll { it.instanceId == instanceId } }
        private fun record(op: Operation) {
            active = null
            history.addLast(op)
            while (history.size > HISTORY_LIMIT) history.removeFirst()
        }
    }
}
