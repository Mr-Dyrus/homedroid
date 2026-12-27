package dev.homedroid

/** Requested process intent for one foreground-service session, separate from saved autostart. */
class GameSessionCore(initialAutostart: Set<String>) {
    private var wanted = initialAutostart.toMutableSet()
    private var previousOwner: Any? = null

    @Synchronized fun begin(autostart: Set<String>, previousOwner: Any?) {
        wanted = autostart.toMutableSet()
        this.previousOwner = previousOwner
    }
    @Synchronized fun want(id: String) { wanted.add(GameServersCore.checkId(id)) }
    @Synchronized fun stop(id: String) { wanted.remove(GameServersCore.checkId(id)) }
    /** Never infer a terminal attempt from the previous service's Supervisor or an absent daemon. */
    @Synchronized fun requested(owner: Any?, runs: Map<String, GameServersCore.RunState>, pendingTarget: String?): Set<String> {
        if (owner != null && owner !== previousOwner) previousOwner = null
        if (owner !== previousOwner) wanted.removeAll { id -> GameServersCore.clearRequest(runs[id], id == pendingTarget) }
        return wanted.toSet()
    }
}
