package sunny.app.sb.vapo.app

/**
 * Controls reachable without opening the app: the quick settings tile, the control notification
 * and the safety warning. Lock screens show all of them (inbox/vapo-app#87).
 */
enum class LockedAction {
    /** Tile: switch the heater on (connected, heater off). */
    TileHeaterOn,
    /** Tile: connect the last device and heat. */
    TileConnectAndHeat,
    /** Tile: switch the heater off. */
    TileHeaterOff,
    /** Control notification "+" (raise the target temperature). */
    NotificationPlus,
    /** Control notification "Continue" (a waiting workflow goes on, e.g. a pump step). */
    NotificationContinue,
    /** Control notification "−". */
    NotificationMinus,
    /** Control notification "Heater off". */
    NotificationHeaterOff,
    /** Control notification "Stop" (cancel the workflow). */
    NotificationStop,
    /** Control notification "Disconnect". */
    NotificationDisconnect,
    /** Safety warning "Keep heating". */
    SafetyKeepHeating,
    /** Safety warning "Heater off". */
    SafetyHeaterOff,
}

/**
 * Whether [action] needs the phone unlocked first: only what heats or pumps does. Everything in
 * the safe direction (off, stop, lower, disconnect) stays usable on a locked phone.
 */
fun needsUnlock(action: LockedAction): Boolean = when (action) {
    LockedAction.TileHeaterOn,
    LockedAction.TileConnectAndHeat,
    LockedAction.NotificationPlus,
    LockedAction.NotificationContinue,
    LockedAction.SafetyKeepHeating,
    -> true
    LockedAction.TileHeaterOff,
    LockedAction.NotificationMinus,
    LockedAction.NotificationHeaterOff,
    LockedAction.NotificationStop,
    LockedAction.NotificationDisconnect,
    LockedAction.SafetyHeaterOff,
    -> false
}
