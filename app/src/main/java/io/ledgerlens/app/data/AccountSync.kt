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

    /** [afterMain] receives the rows that the main balances added. Accounts still waiting for theirs are left alone. [automatic] jobs may be ended by [cancel] when the user wants to send; asked for again by the user, a running one counts as theirs. */
    fun start(accounts: List<Account>, automatic: Boolean = false, afterMain: suspend (List<Asset>) -> Unit = {}) {
        val targets = accounts.filter { state.value.balanceWork[it.id] != BalanceStage.MAIN }; val since = System.nanoTime()
        for (a in targets) jobs.remove(a.id)?.cancel()
        state.update { s -> s.copy(balanceWork = s.balanceWork + targets.associate { it.id to BalanceStage.MAIN },
            yielding = if (automatic) s.yielding + targets.map { it.id } else s.yielding - accounts.map { it.id }.toSet(),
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

/**
 * Reads the balance again once a sent transaction is confirmed. [start] hands the work to [BalanceSync], so leaving the app
 * or turning the phone does not stop it. A transaction is ticked off only after its balance was read or the reading failed:
 * if the app is closed before that, the next start tries again. Once per start, so nothing can repeat forever.
 */
class BalanceAfterTransfer(private val state: MutableStateFlow<PortfolioState>, private val save: suspend () -> Unit, private val start: (Account, suspend () -> Unit) -> Unit) {
    private val tried = mutableSetOf<String>()
    fun check() {
        val s = state.value
        val due = s.transfers.filter { it.status == TransferStatus.CONFIRMED && !it.balanceUpdateAttempted && it.txid !in tried && it.accountId !in s.balanceWork }
        for (account in s.accounts) {
            val ids = due.filter { it.accountId == account.id }.map { it.txid }.toSet(); if (ids.isEmpty()) continue
            tried += ids
            start(account) { state.update { now -> now.copy(transfers = now.transfers.map { if (it.txid in ids) it.copy(balanceUpdateAttempted = true) else it }) }; save() }
        }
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
        fun due(record: TransferRecord) = if (manual) record.txid !in fresh else
            clock() - (checkedAt[record.txid] ?: 0) >= if (record.status == TransferStatus.RELEASED) 600_000 else if (record.chain == Chain.ADA) 60_000 else 30_000
        val all = state.value.transfers
        for (record in (all.filter { it.status in unresolved } + all.filter { it.status == TransferStatus.RELEASED }).filter(::due).sortedBy { checkedAt[it.txid] ?: 0 }.take(20)) {
            if (!due(record)) continue
            checkedAt[record.txid] = clock(); fresh += record.txid
            try { settle(record, look(record)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                state.update { s -> s.copy(transferErrors = if (s.transferWork) s.transferErrors + (record.txid to (e.message ?: "Status query failed")) else s.transferErrors,
                    transfers = s.transfers.map { r -> if (r.txid == record.txid && r.status in unresolved) r.copy(error = e.message) else r }) }
            }
            save()
        }
    }
    /** Of the transactions with the same Ethereum number, one at most goes through. */
    private suspend fun look(record: TransferRecord): TransferStatus {
        val rivals = state.value.transfers.filter { record.nonce != null && it.nonce == record.nonce && it.accountId == record.accountId && it.chain == record.chain && it.txid != record.txid }
        if (rivals.any { it.status == TransferStatus.CONFIRMED || it.status == TransferStatus.FAILED }) return TransferStatus.EXPIRED
        // While another one waits, the number being used says nothing new about this one.
        return status(record).let { if (it == TransferStatus.UNKNOWN && record.status == TransferStatus.RELEASED && rivals.any { r -> r.status in unresolved }) record.status else it }
    }
    /** An answer to an older question must not undo what happened in the meantime, unless it comes from the chain itself. */
    private fun settle(record: TransferRecord, found: TransferStatus) = state.update { s -> s.copy(transferErrors = s.transferErrors - record.txid, transfers = s.transfers.map { r ->
        if (r.txid == record.txid && (r.status == record.status || found == TransferStatus.CONFIRMED || found == TransferStatus.FAILED)) r.copy(status = found, error = if (found == TransferStatus.UNKNOWN || found == TransferStatus.SUBMITTING) r.error else null) else r }) }
    /** The user's own decision. The number is forgotten: the app no longer vouches that the next transaction takes its place. */
    suspend fun unlock(txid: String) {
        if (state.value.transferWork || state.value.transfers.none { it.txid == txid && it.canUnlock(clock()) }) return
        val since = System.nanoTime(); state.update { it.copy(transferWork = true) }
        try {
            reporting { round.withLock {
                val record = state.value.transfers.find { it.txid == txid } ?: return@withLock
                val found = if (record.canUnlock(clock())) look(record) else record.status; settle(record, found)
                if (found == TransferStatus.UNKNOWN) state.update { s -> s.copy(transfers = s.transfers.map { if (it.txid == txid && it.status == found) it.copy(status = TransferStatus.RELEASED, nonce = null, error = null) else it }) }
                save(); check(found == TransferStatus.UNKNOWN || found == TransferStatus.RELEASED) { "Transaction found on the network after all" }
            } }
            keepVisible(since, minVisibleMs)
        } finally { state.update { it.copy(transferWork = false) } }
    }
    /**
     * An unlocked transaction could go through after all. Sending stops if one did since the page was opened ([given]), if it is
     * on the network now, or if the new one, with number [nonce], would not take its place. Waits for a running round, whose answer may decide.
     */
    suspend fun beforeSending(accountId: String, nonce: Long?, given: Set<String>) {
        fun concerned() = state.value.transfers.filter { it.accountId == accountId && (it.status == TransferStatus.RELEASED || it.txid in given) }
        if (concerned().isNotEmpty()) round.withLock { for (record in concerned()) {
            var found = if (record.status == TransferStatus.RELEASED) look(record) else record.status
            if (found == TransferStatus.RELEASED && record.nonce != null && record.nonce != nonce) found = TransferStatus.UNKNOWN
            settle(record, found); save()
            check(found == TransferStatus.RELEASED || found == TransferStatus.EXPIRED) { "Earlier transaction may still go through" }
        } }
    }
}
