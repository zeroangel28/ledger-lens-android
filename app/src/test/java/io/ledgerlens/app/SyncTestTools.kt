package io.ledgerlens.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.fail
import kotlin.coroutines.ContinuationInterceptor

internal class Gate { private val open = CompletableDeferred<Unit>(); var reached = false; fun open() { open.complete(Unit) }
    suspend fun pass() { reached = true; open.await() }
    /** Like a blocking request: cancelling does not end it. */
    suspend fun passBlocking() { reached = true; withContext(NonCancellable) { open.await() } } }
/** Once with queued launches and once with launches that run at once, as the app's main dispatcher does. */
internal fun both(test: suspend (CoroutineScope) -> Unit) {
    for (immediate in listOf(false, true)) runBlocking { withTimeout(5_000) {
        val job = Job(); val scope = CoroutineScope((if (immediate) Dispatchers.Unconfined else coroutineContext[ContinuationInterceptor]!!) + job)
        test(scope); job.cancelAndJoin()
    } }
}
internal suspend fun until(what: String, done: () -> Boolean) { repeat(1_000) { if (done()) return; yield() }; fail("Never happened: $what") }
internal suspend fun settle() = repeat(100) { yield() }

internal suspend fun soon(done: () -> Boolean) = withTimeout(3_000) { while (!done()) delay(5) }
