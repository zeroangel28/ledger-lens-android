package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal

class AccountSyncTests {
    private fun account(id: String, chain: Chain = Chain.TRON) = Account(id, id, chain, chain.path(0), "public", "address-$id", 1)
    private val t1 = account("t1"); private val t2 = account("t2"); private val btc = account("b", Chain.BTC); private val eth = account("e", Chain.ETH)
    private fun coin(a: Account, amount: Int) = nativePlaceholder(a).copy(quantity = BigDecimal(amount), balanceKnown = true)
    private fun token(a: Account, id: String) = Asset("${a.id}:$id", a.id, a.chain, id, id, BigDecimal.ONE, id, 6)
    private fun partial(a: Account, amount: Int = 1) = BalanceRead(AccountSnapshot(listOf(coin(a, amount)), at = 5, complete = false, minor = TOKENS_UNREAD, unread = setOf("X", "Y")), mapOf("X" to "1", "Y" to "1"))
    private fun full(a: Account, amount: Int = 1) = BalanceRead(AccountSnapshot(listOf(coin(a, amount)), at = 5))
    private fun named(read: BalanceRead, a: Account, vararg ids: String) = read.snapshot.copy(assets = read.snapshot.assets + ids.map { token(a, it) })

    /** Keeps every published state, so a moment in which sending was open by mistake cannot go unnoticed. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class Recorded(private val inner: MutableStateFlow<PortfolioState>, val history: MutableList<PortfolioState> = mutableListOf()) : MutableStateFlow<PortfolioState> by inner {
        override fun compareAndSet(expect: PortfolioState, update: PortfolioState) = inner.compareAndSet(expect, update).also { if (it) history += update }
    }
    private class Gate { private val open = CompletableDeferred<Unit>(); var reached = false; fun open() { open.complete(Unit) }
        suspend fun pass() { reached = true; open.await() }
        /** Like a blocking request: cancelling does not end it. */
        suspend fun passBlocking() { reached = true; withContext(NonCancellable) { open.await() } } }
    private inner class Rig(scope: CoroutineScope, vararg accounts: Account, minVisibleMs: Long = 0) {
        val state = Recorded(MutableStateFlow(PortfolioState(accounts.toList())))
        val calls = mutableListOf<String>(); val messages = mutableListOf<String>(); val saved = mutableListOf<PortfolioState>()
        var main: suspend (Account) -> BalanceRead = { full(it) }
        var names: suspend (Account, BalanceRead, suspend (AccountSnapshot) -> Unit) -> AccountSnapshot = { a, r, _ -> named(r, a, "X", "Y").copy(complete = true, minor = null, unread = emptySet()) }
        var save: () -> Unit = {}
        val sync = BalanceSync(scope, state, { calls += "main ${it.id}"; main(it) }, { a, r, b -> calls += "names ${a.id}"; names(a, r, b) }, { mapOf("X" to TokenMeta("X", "X", 6)) }, { save(); saved += state.value }, { messages += it }, minVisibleMs)
        val work get() = state.value.balanceWork
        fun quantity(a: Account, contract: String? = null) = state.value.snapshots[a.id]?.assets?.singleOrNull { it.contract == contract }?.quantity
        fun remove(a: Account) { sync.cancel(setOf(a.id)); state.value.let { state.compareAndSet(it, it.copy(accounts = it.accounts - a, snapshots = it.snapshots - a.id)) } }
    }
    /** Once with queued launches and once with launches that run at once, as the app's main dispatcher does. */
    private fun both(test: suspend (CoroutineScope) -> Unit) {
        for (immediate in listOf(false, true)) runBlocking { withTimeout(5_000) {
            val job = Job(); val scope = CoroutineScope((if (immediate) Dispatchers.Unconfined else coroutineContext[kotlin.coroutines.ContinuationInterceptor]!!) + job)
            test(scope); job.cancelAndJoin()
        } }
    }
    private suspend fun until(what: String, done: () -> Boolean) { repeat(1_000) { if (done()) return; yield() }; fail("Never happened: $what") }
    private suspend fun settle() = repeat(100) { yield() }

    @Test fun mainBalancesAreShownAndSavedBeforeNamesWhileSendingStaysLocked() = both { scope ->
        val r = Rig(scope, t1); val main = Gate(); val batch = Gate(); val rest = Gate(); val added = mutableListOf<List<String>>()
        r.main = { main.pass(); partial(it) }
        r.names = { a, read, onBatch -> batch.pass(); onBatch(named(read, a, "X").copy(unread = setOf("Y"))); rest.pass(); named(read, a, "X", "Y").copy(complete = true, minor = null, unread = emptySet()) }
        r.sync.start(listOf(t1)) { rows -> added += rows.map { it.id } }
        assertEquals(mapOf("t1" to BalanceStage.MAIN), r.work); assertFalse(r.state.value.assets.single().balanceKnown)
        until("main query") { main.reached }; assertTrue(r.saved.isEmpty()); main.open()
        until("names") { batch.reached }
        assertEquals(mapOf("t1" to BalanceStage.TOKENS), r.work); assertEquals(BigDecimal.ONE, r.quantity(t1)); assertEquals(1, r.saved.size); assertTrue(r.saved.single().snapshots.getValue("t1").tokensUnread)
        batch.open(); until("first batch") { rest.reached }
        assertEquals(BigDecimal.ONE, r.quantity(t1, "X")); assertNull(r.quantity(t1, "Y")); assertEquals(2, r.saved.size); assertEquals(setOf("X"), r.state.value.tokenMeta.keys)
        assertTrue(r.state.history.all { it.sendLocked })
        rest.open(); until("end") { r.work.isEmpty() }
        assertFalse(r.state.value.sendLocked); assertTrue(r.state.value.snapshots.getValue("t1").complete); assertEquals(3, r.saved.size)
        // Sending opens only after everything, including the last names, is on screen and saved.
        assertEquals(r.saved.last().snapshots, r.state.value.snapshots); assertEquals(1, r.state.history.count { !it.sendLocked })
        assertEquals(listOf(emptyList<String>()), added); assertEquals(listOf("main t1", "names t1"), r.calls)
    }
    @Test fun sendingWaitsForPricesOfNewRowsToo() = both { scope ->
        val r = Rig(scope, t1); val prices = Gate(); val added = mutableListOf<String>()
        r.main = { BalanceRead(AccountSnapshot(listOf(coin(it, 1), token(it, TRON_USDT)))) }
        r.sync.start(listOf(t1)) { rows -> added += rows.map { it.id }; prices.pass() }
        until("prices") { prices.reached }; settle()
        assertEquals(listOf("t1:$TRON_USDT"), added); assertTrue(r.state.value.sendLocked); assertEquals(1, r.saved.size)
        prices.open(); until("end") { !r.state.value.sendLocked }; assertEquals(listOf("main t1"), r.calls)
    }
    @Test fun refreshingAgainDuringMainKeepsOneQuery() = both { scope ->
        val r = Rig(scope, t1); val main = Gate(); r.main = { main.pass(); full(it) }
        r.sync.start(listOf(t1)); until("main query") { main.reached }; r.sync.start(listOf(t1)); settle()
        assertEquals(listOf("main t1"), r.calls); main.open(); until("end") { r.work.isEmpty() }; assertEquals(listOf("main t1"), r.calls)
    }
    @Test fun refreshingAgainDuringNamesReplacesTheOldJobCompletely() = both { scope ->
        val r = Rig(scope, t1); val oldNames = Gate(); val newMain = Gate(); val newNames = Gate(); var reads = 0; var oldEnded = false
        r.main = { if (++reads == 2) newMain.pass(); partial(it, reads) }
        r.names = { a, read, onBatch ->
            if (reads == 1) try { oldNames.passBlocking(); onBatch(named(read, a, "OLD")); named(read, a, "OLD") } finally { oldEnded = true }
            else { newNames.pass(); named(read, a, "X", "Y").copy(complete = true, minor = null, unread = emptySet()) }
        }
        r.sync.start(listOf(t1)); until("old names") { oldNames.reached }
        r.sync.start(listOf(t1)); until("new main") { newMain.reached }; assertEquals(mapOf("t1" to BalanceStage.MAIN), r.work)
        oldNames.open(); until("old job") { oldEnded }; settle()
        assertEquals(mapOf("t1" to BalanceStage.MAIN), r.work); assertNull(r.quantity(t1, "OLD"))
        newMain.open(); until("new names") { newNames.reached }; assertEquals(BigDecimal(2), r.quantity(t1))
        assertTrue(r.state.history.all { it.sendLocked })
        newNames.open(); until("end") { r.work.isEmpty() }
        assertEquals(BigDecimal.ONE, r.quantity(t1, "Y")); assertNull(r.quantity(t1, "OLD")); assertTrue(r.messages.isEmpty())
    }
    @Test fun oneChainReadsMainBalancesInOrderAndNamesBlockNobody() = both { scope ->
        val r = Rig(scope, t1, btc, eth, t2); val gates = listOf(t1, btc).associate { it.id to Gate() }; val names = Gate()
        r.main = { a -> gates[a.id]?.pass(); if (a == t1) partial(a) else full(a) }; r.names = { _, read, _ -> names.pass(); read.snapshot }
        r.sync.start(listOf(t1, btc, eth, t2)); until("eth") { "e" !in r.work }
        assertEquals(setOf("t1", "b", "t2"), r.work.keys); assertFalse("main t2" in r.calls)
        gates.getValue("t1").open(); until("t2") { "t2" !in r.work }
        assertEquals(mapOf("t1" to BalanceStage.TOKENS, "b" to BalanceStage.MAIN), r.work); assertTrue(names.reached); assertTrue(r.state.value.sendLocked)
        names.open(); until("t1") { "t1" !in r.work }; assertTrue(r.state.value.sendLocked)
        gates.getValue("b").open(); until("end") { !r.state.value.sendLocked }
    }
    @Test fun removedAccountsNeverComeBack() = both { scope ->
        for (stage in BalanceStage.entries) {
            val r = Rig(scope, t1, eth); val gate = Gate(); var ended = false
            r.main = { a -> if (a == t1 && stage == BalanceStage.MAIN) try { gate.passBlocking() } finally { ended = true }; if (a == t1) partial(a) else full(a) }
            r.names = { a, read, onBatch -> try { gate.passBlocking(); onBatch(named(read, a, "X")); named(read, a, "X") } finally { ended = true } }
            r.sync.start(listOf(t1)); until("query") { gate.reached }; assertEquals(stage, r.work["t1"])
            r.remove(t1); assertFalse(r.state.value.sendLocked); val before = r.state.value; val saves = r.saved.size
            gate.open(); until("old job") { ended }; settle()
            assertEquals(before, r.state.value); assertEquals(saves, r.saved.size)
            r.sync.start(listOf(eth)); until("other account") { r.work.isEmpty() && r.quantity(eth) == BigDecimal.ONE }
        }
        val r = Rig(scope, t1); r.sync.start(listOf(t1)); r.remove(t1); settle(); assertFalse(r.state.value.sendLocked); assertTrue(r.state.value.snapshots.isEmpty())
        val late = Rig(scope, t1); val prices = Gate(); late.main = { partial(it) }; late.sync.start(listOf(t1)) { prices.passBlocking() }; until("prices") { prices.reached }
        late.remove(t1); prices.open(); settle(); assertFalse(late.state.value.sendLocked); assertTrue(late.state.value.snapshots.isEmpty())
    }
    @Test fun importingTheRealAccountReplacesAWatchedOneWhoseNamesAreLoading() = both { scope ->
        val watched = t1.copy(watchOnly = true, publicKey = "", path = ""); val real = account("real").copy(address = t1.address)
        val r = Rig(scope, watched, eth); val oldNames = Gate(); val newNames = Gate(); var ended = false; r.main = { a -> if (a == eth) full(a, 9) else partial(a, if (a == real) 2 else 1) }
        r.names = { a, read, onBatch -> if (a == real) { newNames.pass(); named(read, a, "X", "Y").copy(complete = true, minor = null, unread = emptySet()) } else try { oldNames.passBlocking(); onBatch(named(read, a, "OLD")); named(read, a, "OLD") } finally { ended = true } }
        r.sync.start(listOf(watched, eth)); until("old names") { oldNames.reached && "e" !in r.work }; val other = r.state.value.snapshots.getValue("e")
        r.sync.cancel(setOf("t1")); r.state.value.let { r.state.compareAndSet(it, it.copy(accounts = it.accounts - watched + real, snapshots = it.snapshots - "t1" + ("real" to AccountSnapshot(listOf(nativePlaceholder(real)), at = 0, complete = false)))) }
        r.sync.start(listOf(real)); until("new names") { newNames.reached }; oldNames.open(); until("old job") { ended }; settle()
        assertEquals(mapOf("real" to BalanceStage.TOKENS), r.work); assertEquals(setOf("e", "real"), r.state.value.snapshots.keys); assertEquals(BigDecimal(2), r.quantity(real))
        newNames.open(); until("end") { r.work.isEmpty() }; assertEquals(BigDecimal.ONE, r.quantity(real, "Y")); assertEquals(other, r.state.value.snapshots["e"]); assertEquals(listOf(eth, real), r.state.value.accounts)
    }
    private suspend fun soon(done: () -> Boolean) = withTimeout(3_000) { while (!done()) delay(5) }
    @Test fun aQueryThatFailsAtOnceIsStillVisible() = runBlocking {
        val started = System.nanoTime(); fun elapsed() = (System.nanoTime() - started) / 1_000_000
        val r = Rig(this, t1, t2, minVisibleMs = 300); r.main = { a -> if (a == t2) partial(a) else throw IOException("offline") }; val names = Gate(); r.names = { _, read, _ -> names.pass(); read.snapshot }
        r.sync.start(listOf(t1, t2)); soon { r.saved.size == 2 }
        // Results are on screen and saved first, and the wait does not hold up the next account of the chain.
        assertTrue("Saving waited", elapsed() < 250); assertEquals("offline", r.state.value.snapshots.getValue("t1").error); assertEquals(BigDecimal.ONE, r.quantity(t2))
        assertEquals(setOf(BalanceStage.MAIN), r.work.values.toSet()); assertFalse(names.reached)
        soon { names.reached }; assertTrue(elapsed() >= 299); soon { "t1" !in r.work }; assertEquals(mapOf("t2" to BalanceStage.TOKENS), r.work); names.open(); soon { r.work.isEmpty() }
        r.sync.start(listOf(t1)); soon { r.saved.size == 4 }; r.sync.cancel(setOf("t1")); assertTrue(r.work.isEmpty()); delay(350); assertTrue(r.work.isEmpty()); assertFalse(r.state.value.sendLocked)
    }
    @Test fun aReceiptQueryThatFailsAtOnceIsStillVisible() = runBlocking {
        val r = ReceiptRig(this, PortfolioState(listOf(t1)), minVisibleMs = 300); r.fetch = { _, _ -> throw IOException("offline") }; val started = System.nanoTime()
        r.sync.start(true); soon { r.saves == 1 }; assertEquals("offline", r.state.value.receipts.getValue("t1").error); assertEquals(setOf("t1"), r.state.value.receiptWork)
        soon { r.state.value.receiptWork.isEmpty() }; assertTrue(System.nanoTime() - started >= 299_000_000)
        r.sync.start(true); soon { r.saves == 2 }; r.state.value = r.state.value.copy(accounts = emptyList(), receipts = emptyMap())
        soon { r.state.value.receiptWork.isEmpty() }; assertTrue(r.state.value.receipts.isEmpty())
    }
    @Test fun failuresAreReportedAndLeaveNothingLoading() = both { scope ->
        val unsaved = Rig(scope, t1); unsaved.main = { partial(it) }; unsaved.save = { throw IOException("disk full") }
        unsaved.sync.start(listOf(t1)); until("end") { unsaved.work.isEmpty() }
        assertEquals(listOf("disk full"), unsaved.messages); assertEquals(BigDecimal.ONE, unsaved.quantity(t1)); assertTrue(unsaved.state.value.snapshots.getValue("t1").tokensUnread)
        val lateSave = Rig(scope, t1); lateSave.main = { partial(it) }; lateSave.save = { if (lateSave.saved.size == 1) throw IOException("disk full") }
        lateSave.names = { a, read, onBatch -> onBatch(named(read, a, "X")); fail("Continued without saving"); read.snapshot }
        lateSave.sync.start(listOf(t1)); until("end") { lateSave.work.isEmpty() }; assertEquals(listOf("disk full"), lateSave.messages)
        val unpriced = Rig(scope, t1, eth); unpriced.sync.start(listOf(t1, eth)) { error("no prices") }; until("end") { unpriced.work.isEmpty() }
        assertEquals(listOf("no prices", "no prices"), unpriced.messages)
        val offline = Rig(scope, t1); offline.sync.start(listOf(t1)); until("first") { offline.work.isEmpty() }
        offline.main = { throw IOException("offline") }; var priced = 0; offline.sync.start(listOf(t1)) { priced++ }; until("end") { offline.work.isEmpty() }
        val s = offline.state.value.snapshots.getValue("t1"); assertEquals("offline", s.error); assertEquals(5L, s.at); assertEquals(BigDecimal.ONE, offline.quantity(t1)); assertEquals(1, priced); assertTrue(offline.messages.isEmpty())
    }
    @Test fun namesReadOnAnotherThreadAreWrittenOnTheSharedOne() = runBlocking {
        val threads = mutableSetOf<Thread>(); val r = Rig(this, t1); r.main = { partial(it) }; r.save = { threads += Thread.currentThread() }
        r.names = { a, read, onBatch -> withContext(Dispatchers.Default) { onBatch(named(read, a, "X")); named(read, a, "X", "Y") } }
        r.sync.start(listOf(t1)); withTimeout(5_000) { while (r.work.isNotEmpty()) delay(5) }
        assertEquals(3, r.saved.size); assertEquals(setOf(Thread.currentThread()), threads)
    }

    private inner class ReceiptRig(scope: CoroutineScope, initial: PortfolioState, minVisibleMs: Long = 0) {
        val state = MutableStateFlow(initial); val asked = mutableListOf<String>(); val messages = mutableListOf<String>(); var saves = 0
        var fetch: suspend (Account, ReceiptLog?) -> ReceiptLog = { a, _ -> ReceiptLog(listOf(row(a)), 7, 7) }; var save: () -> Unit = { saves++ }
        val sync = ReceiptSync(scope, state, { a, old -> asked += a.id; fetch(a, old) }, { save() }, { messages += it }, minVisibleMs)
        fun work(vararg stages: Pair<Account, BalanceStage>) { state.value = state.value.copy(balanceWork = stages.associate { it.first.id to it.second }) }
    }
    private fun row(a: Account) = Receipt("1".repeat(64), a.id, a.chain, "TRX", "1", 1)

    @Test fun receiptsWaitForMainBalancesOfTheirChainOnly() = both { scope ->
        val r = ReceiptRig(scope, PortfolioState(listOf(t1, t2, btc))); r.work(t1 to BalanceStage.TOKENS, btc to BalanceStage.MAIN)
        val gate = Gate(); r.fetch = { a, _ -> gate.pass(); ReceiptLog(listOf(row(a)), 7, 7) }
        r.sync.start(false); assertEquals(setOf("t1", "t2", "b"), r.state.value.receiptWork)
        until("query") { gate.reached }; gate.open(); until("tron receipts") { r.state.value.receiptWork == setOf("b") }; settle(); assertEquals(listOf("t1", "t2"), r.asked)
        r.work(btc to BalanceStage.TOKENS); until("end") { r.state.value.receiptWork.isEmpty() }; assertEquals(listOf("t1", "t2", "b"), r.asked)
    }
    @Test fun accountsAddedDuringAQueryAreQueriedOnceEach() = both { scope ->
        val r = ReceiptRig(scope, PortfolioState(listOf(t1, btc))); val gate = Gate(); val other = Gate(); r.fetch = { a, _ -> (if (a == eth) other else gate).pass(); ReceiptLog(listOf(row(a)), 7, 7) }
        r.sync.start(false); until("first query") { r.asked.size == 2 }
        r.state.value = r.state.value.copy(accounts = r.state.value.accounts + t2 + eth); r.sync.start(false); r.sync.start(true)
        assertEquals(setOf("t1", "b", "t2", "e"), r.state.value.receiptWork)
        other.open(); until("other chain") { "e" !in r.state.value.receiptWork }; assertFalse("t2" in r.asked)
        gate.open(); until("end") { r.state.value.receiptWork.isEmpty() }; assertEquals(listOf("b", "e", "t1", "t2"), r.asked.sorted())
    }
    @Test fun receiptFailuresKeepEarlierRecordsAndTheirTime() = both { scope ->
        val old = ReceiptLog(listOf(row(t1)), at = 3, attemptedAt = 3); val r = ReceiptRig(scope, PortfolioState(listOf(t1), receipts = mapOf("t1" to old)))
        r.fetch = { _, _ -> throw IOException("offline") }; r.sync.start(true); until("end") { r.state.value.receiptWork.isEmpty() }
        val log = r.state.value.receipts.getValue("t1"); assertEquals(old.rows, log.rows); assertEquals(3L, log.at); assertEquals("offline", log.error); assertTrue(log.attemptedAt > 3)
        r.sync.start(false); settle(); assertEquals(1, r.asked.size) // a recent failure is not repeated by opening the page
        r.save = { throw IOException("disk full") }; r.sync.start(true); until("end") { r.state.value.receiptWork.isEmpty() }; assertEquals(listOf("disk full"), r.messages)
    }
    @Test fun receiptsOfARemovedAccountAreDropped() = both { scope ->
        val r = ReceiptRig(scope, PortfolioState(listOf(t1, t2))); val gate = Gate(); r.fetch = { a, _ -> gate.pass(); ReceiptLog(listOf(row(a)), 7, 7) }
        r.sync.start(true); until("query") { gate.reached }
        r.state.value = r.state.value.copy(accounts = emptyList()); gate.open(); until("end") { r.state.value.receiptWork.isEmpty() }
        assertTrue(r.state.value.receipts.isEmpty()); assertEquals(listOf("t1"), r.asked)
    }
    @Test fun workInProgressIsNotSaved() {
        val state = PortfolioState(listOf(t1), balanceWork = mapOf("t1" to BalanceStage.TOKENS), receiptWork = setOf("t1")); assertTrue(state.sendLocked)
        val json = EncryptedStore.encode(state); assertFalse(json.toString().contains("Work")); val loaded = EncryptedStore.decode(json)
        assertTrue(loaded.balanceWork.isEmpty()); assertTrue(loaded.receiptWork.isEmpty()); assertFalse(loaded.sendLocked); assertTrue(loaded.copy(busy = true).sendLocked)
    }
}
