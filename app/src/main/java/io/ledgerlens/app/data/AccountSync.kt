package io.ledgerlens.app.data

import io.ledgerlens.app.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.ContinuationInterceptor

private fun chainLocks() = Chain.entries.associateWith { Mutex() }
/** Without a connection a query ends within milliseconds; a status that only flickers looks like a button that did nothing. */
private const val MIN_VISIBLE_MS = 600L
private suspend fun keepVisible(since: Long, minVisibleMs: Long) { val left = minVisibleMs - (System.nanoTime() - since) / 1_000_000; if (left > 0) delay(left) }

/**
 * One balance job per account, tracked in [PortfolioState.balanceWork] because sending waits for all of them.
 * [scope] and every caller share one thread. A cancelled job can sit in a blocking request for a while, so
 * it is forgotten first: afterwards it may neither write balances nor clear the state of the job that replaced it.
 */
class BalanceSync(
    private val scope: CoroutineScope, private val state: MutableStateFlow<PortfolioState>,
    private val main: suspend (Account) -> BalanceRead,
    private val names: suspend (Account, BalanceRead, suspend (AccountSnapshot) -> Unit) -> AccountSnapshot,
    private val tokens: () -> Map<String, TokenMeta>, private val save: suspend () -> Unit, private val report: (String) -> Unit,
    private val minVisibleMs: Long = MIN_VISIBLE_MS
) {
    private val jobs = mutableMapOf<String, Job>()
    private val chains = chainLocks()

    /** [afterMain] receives the rows that the main balances added. Accounts still waiting for theirs are left alone. */
    fun start(accounts: List<Account>, afterMain: suspend (List<Asset>) -> Unit = {}) {
        val targets = accounts.filter { state.value.balanceWork[it.id] != BalanceStage.MAIN }; val since = System.nanoTime()
        for (a in targets) jobs.remove(a.id)?.cancel()
        state.update { s -> s.copy(balanceWork = s.balanceWork + targets.associate { it.id to BalanceStage.MAIN },
            snapshots = s.snapshots + targets.filter { s.snapshots[it.id]?.assets.isNullOrEmpty() }.associate {
                it.id to (s.snapshots[it.id] ?: AccountSnapshot(emptyList(), at = 0)).copy(assets = listOf(nativePlaceholder(it)), complete = false)
            }) }
        for (a in targets) {
            // The main dispatcher runs a new job at once, so it has to be registered before it starts.
            val job = scope.launch(start = CoroutineStart.LAZY) { run(a, since, afterMain) }
            jobs[a.id] = job; job.start()
        }
    }
    /** Call before removing accounts. */
    fun cancel(ids: Set<String>) {
        for (id in ids) jobs.remove(id)?.cancel()
        state.update { it.copy(balanceWork = it.balanceWork - ids) }
    }
    private suspend fun run(account: Account, since: Long, afterMain: suspend (List<Asset>) -> Unit) {
        val self = currentCoroutineContext()[Job]
        try {
            try { read(account, since, afterMain) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e.message ?: "Balance query failed") }
            keepVisible(since, minVisibleMs)
        } finally {
            if (jobs[account.id] === self) { jobs.remove(account.id); state.update { it.copy(balanceWork = it.balanceWork - account.id) } }
        }
    }
    private suspend fun read(account: Account, since: Long, afterMain: suspend (List<Asset>) -> Unit) {
        val home = currentCoroutineContext()[ContinuationInterceptor]!!
        var read: BalanceRead? = null; val attemptedAt = System.currentTimeMillis()
        // Names are read outside this lock, so the next account of the chain does not wait for them.
        val snapshot = chains.getValue(account.chain).withLock {
            refreshHoldingsSnapshot(account, state.value.snapshots[account.id], attemptedAt) { a -> main(a).also { read = it }.snapshot }
        }
        currentCoroutineContext().ensureActive()
        val rest = read?.takeIf { it.rest.isNotEmpty() }
        val before = state.value.snapshots[account.id]?.assets.orEmpty().map { it.id }.toSet()
        state.update { it.withBalances(account, snapshot).copy(tokenMeta = tokens()) }
        save()
        afterMain(state.value.snapshots[account.id]?.assets.orEmpty().filter { it.id !in before })
        if (rest == null) return
        keepVisible(since, minVisibleMs)
        // Nothing would ever clear this entry again if the job had been cancelled.
        currentCoroutineContext().ensureActive()
        state.update { it.copy(balanceWork = it.balanceWork + (account.id to BalanceStage.TOKENS)) }
        // Back on the shared thread, where a cancelled job is stopped before it can write.
        suspend fun write(fresh: AccountSnapshot) = withContext(home) {
            state.update { it.withBalances(account, fresh.copy(lastAttemptAt = attemptedAt)).copy(tokenMeta = tokens()) }
            save()
        }
        write(names(account, rest, ::write))
    }
}

/** Receipt queries wait only for main balances of the same chain; token names may take minutes and use the same request queue. */
class ReceiptSync(
    private val scope: CoroutineScope, private val state: MutableStateFlow<PortfolioState>,
    private val fetch: suspend (Account, ReceiptLog?) -> ReceiptLog, private val save: suspend () -> Unit, private val report: (String) -> Unit,
    private val minVisibleMs: Long = MIN_VISIBLE_MS
) {
    private val chains = chainLocks()

    /** Without [force], recent results are reused. Accounts already being queried are never queried twice. */
    fun start(force: Boolean) {
        val now = System.currentTimeMillis(); val s = state.value
        val due = s.accounts.filter { it.id !in s.receiptWork && (force || receiptsDue(s.receipts[it.id], now)) }
        if (due.isEmpty()) return
        val since = System.nanoTime()
        state.update { it.copy(receiptWork = it.receiptWork + due.map { a -> a.id }) }
        scope.launch { refreshByChain(due) { account ->
            try {
                chains.getValue(account.chain).withLock { read(account) }
                keepVisible(since, minVisibleMs)
            } finally { state.update { it.copy(receiptWork = it.receiptWork - account.id) } }
        } }
    }
    private fun PortfolioState.has(account: Account) = accounts.any { it.id == account.id }
    private suspend fun read(account: Account) {
        try {
            state.first { s -> s.accounts.none { it.chain == account.chain && s.balanceWork[it.id] == BalanceStage.MAIN } }
            if (!state.value.has(account)) return
            val old = state.value.receipts[account.id]; val attemptedAt = System.currentTimeMillis()
            val log = try { fetch(account, old) } catch (e: CancellationException) { throw e }
                catch (e: Exception) { (old ?: ReceiptLog()).copy(attemptedAt = attemptedAt, error = e.message ?: "Receipt query failed") }
            state.update { s -> if (s.has(account)) s.copy(receipts = s.receipts + (account.id to log)) else s }
            save()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { report(e.message ?: "Receipt query failed") }
    }
}

/** Status of sent transactions, one round at a time. A failed query is not a failed transaction, so it never changes the status. */
class TransferSync(
    private val state: MutableStateFlow<PortfolioState>, private val status: suspend (TransferRecord) -> TransferStatus,
    private val save: suspend () -> Unit, private val report: (String) -> Unit,
    private val minVisibleMs: Long = MIN_VISIBLE_MS, private val clock: () -> Long = System::currentTimeMillis
) {
    private val round = Mutex()
    private val checkedAt = mutableMapOf<String, Long>()
    /** Queries started since the button was last pressed, by whichever round. */
    private val fresh = mutableSetOf<String>()

    /** An automatic round gives way to a running one. A [manual] one shows up at once, waits for it and then skips what is already new. */
    suspend fun check(manual: Boolean) {
        if (!manual) { if (round.tryLock()) try { reporting { readAll(false) } } finally { round.unlock() }; return }
        if (state.value.transferWork) return
        val since = System.nanoTime(); fresh.clear()
        state.update { it.copy(transferWork = true, transferErrors = emptyMap()) }
        try {
            reporting { round.withLock { readAll(true) } }
            keepVisible(since, minVisibleMs)
        } finally { state.update { it.copy(transferWork = false) } }
    }
    private suspend fun reporting(block: suspend () -> Unit) = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { report(e.message ?: "Status query failed") }
    private suspend fun readAll(manual: Boolean) {
        for (record in state.value.transfers.filter { it.status in unresolved }.take(20)) {
            val now = clock(); val interval = if (record.chain == Chain.ADA) 60_000 else 30_000
            if (if (manual) record.txid in fresh else now - (checkedAt[record.txid] ?: 0) < interval) continue
            checkedAt[record.txid] = now; fresh += record.txid
            try {
                val found = status(record)
                state.update { s -> s.copy(transferErrors = s.transferErrors - record.txid, transfers = s.transfers.map { r ->
                    if (r.txid == record.txid) r.copy(status = found, error = if (found == TransferStatus.UNKNOWN || found == TransferStatus.SUBMITTING) r.error else null) else r }) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                state.update { s -> s.copy(transferErrors = if (s.transferWork) s.transferErrors + (record.txid to (e.message ?: "Status query failed")) else s.transferErrors,
                    transfers = s.transfers.map { r -> if (r.txid == record.txid) r.copy(error = e.message) else r }) }
            }
            save()
        }
    }
}
