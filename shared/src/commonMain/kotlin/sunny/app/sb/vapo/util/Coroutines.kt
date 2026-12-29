package sunny.app.sb.vapo.util

import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching], but safe around suspending calls: a [CancellationException] is rethrown instead of being
 * wrapped into the [Result]. The plain `runCatching { suspendCall() }` swallows it, so a cancelled scope would
 * carry on with the next step until something happens to suspend again (detekt rule
 * `SuspendFunSwallowedCancellation`, inbox/vapo-app#76).
 *
 * Only [Exception]s are caught, not [Error]s (out of memory, linkage errors): those should crash, not be logged away.
 * Inside `withContext(NonCancellable)` the plain [runCatching] is fine, the block cannot be cancelled there.
 */
@Suppress("RedundantSuspendModifier") // on purpose: only for suspending callers, others use runCatching
suspend inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
