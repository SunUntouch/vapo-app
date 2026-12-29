package sunny.app.sb.vapo.ui

/**
 * Asks about unsaved work before a platform closes the app's window (inbox/vapo-app#137). Android needs none: its
 * back gesture goes through the app's own back handling, and a closed activity keeps its state.
 */
class CloseGuard {
    /** Set by [VapoApp] while it is shown. */
    internal var question: ((then: () -> Unit) -> Boolean)? = null

    /**
     * Runs [then] at once, or, with unsaved work, after the user has saved or discarded it. "Keep editing" drops it.
     * Returns whether there is a question on the screen now: the window has to be visible then.
     */
    fun ask(then: () -> Unit): Boolean {
        question?.let { return it(then) }
        then()
        return false
    }
}
