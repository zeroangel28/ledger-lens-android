package io.ledgerlens.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.ledgerlens.app.data.*
import io.ledgerlens.app.ledger.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PortfolioViewModel(app: Application): AndroidViewModel(app) {
    private val store = EncryptedStore(app)
    private val http = Http(); private val balances = ChainBalances(http); private val prices = BinancePrices(http)
    private var storageLocked = false
    private val initial = try { store.load() } catch (e: Exception) { storageLocked = true; PortfolioState(message = "Encrypted portfolio cannot be opened. Data has not been overwritten.") }
    private val mutableState = MutableStateFlow(initial)
    val state = mutableState.asStateFlow()
    private val saveMutex = Mutex()
    private var transport: LedgerTransport? = null
    private val mutableDevices = MutableStateFlow<List<NearbyLedger>>(emptyList())
    val devices = mutableDevices.asStateFlow()
    private val mutableConnection = MutableStateFlow<String?>(null)
    val connection = mutableConnection.asStateFlow()
    private suspend fun persist() { if (storageLocked) return; saveMutex.withLock { val snapshot = mutableState.value; withContext(Dispatchers.IO) { store.save(snapshot) } } }
    private fun action(block: suspend () -> Unit) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableState.update { it.copy(message = e.message ?: "Operation failed") } }
            finally { mutableState.update { it.copy(busy = false) } }
        }
    }
    fun connectUsb() = action { disconnect(); transport = UsbLedger.open(getApplication()); mutableConnection.value = "USB · Ledger" }
    fun scanBle() = action { mutableDevices.value = BleLedger.scan(getApplication()); if (mutableDevices.value.isEmpty()) error("No Ledger Flex found. Enable Bluetooth on the device.") }
    fun connectBle(address: String) = action { disconnect(); transport = BleLedger.open(getApplication(), address); mutableConnection.value = "BLE · Ledger Flex"; mutableDevices.value = emptyList() }
    fun disconnect() { transport?.close(); transport = null; mutableConnection.value = null }
    fun importAccount(chain: Chain, index: Int, name: String) = action {
        check(!storageLocked) { "Encrypted storage is unavailable" }
        val session = transport ?: error("Connect Ledger first")
        val account = withContext(Dispatchers.Default) { PublicKeyReader.read(session, chain, index, name) }
        check(mutableState.value.accounts.none { it.chain == account.chain && it.path == account.path && it.publicKey == account.publicKey }) { "Account already imported" }
        mutableState.update { it.copy(accounts = it.accounts + account, snapshots = it.snapshots + (account.id to AccountSnapshot(listOf(nativePlaceholder(account)), at = 0, complete = false))) }; persist()
    }
    fun refresh() = action {
        mutableState.update { s -> s.copy(snapshots = s.snapshots + s.accounts.filter { s.snapshots[it.id]?.assets.isNullOrEmpty() }.associate {
            it.id to (s.snapshots[it.id] ?: AccountSnapshot(emptyList(), at = 0)).copy(assets = listOf(nativePlaceholder(it)), complete = false)
        }) }
        val before = mutableState.value
        if (before.accounts.isEmpty()) return@action
        coroutineScope {
        // Prices start immediately; a slow address scan never holds them back.
        val firstPrices = async {
            prices.prices(before.assets).also { batch ->
                mutableState.update { s -> s.copy(snapshots = s.snapshots.mapValues { (_, snapshot) -> snapshot.copy(assets = snapshot.assets.map { a -> a.copy(quote = batch.quotes[a.id] ?: a.quote?.copy(state = QuoteState.STALE)) }) }, priceError = batch.error) }
            }
        }
        for (account in before.accounts) {
            val old = mutableState.value.snapshots[account.id]
            val attemptedAt = System.currentTimeMillis()
            if (account.chain == Chain.ADA && !cardanoSyncDue(old, attemptedAt)) continue
            if (account.chain == Chain.ADA) {
                // Persist before network access, so failure, cancellation and process death cannot reset the daily budget.
                mutableState.update { s -> s.copy(snapshots = s.snapshots + (account.id to (old ?: AccountSnapshot(listOf(nativePlaceholder(account)), at = 0, complete = false)).copy(lastAttemptAt = attemptedAt))) }
                persist()
            }
            val snapshot = try {
                val fresh = withContext(Dispatchers.Default) { balances.fetch(account, before.preferences) }
                mergeSnapshot(fresh, old).copy(lastAttemptAt = attemptedAt)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { (old ?: AccountSnapshot(listOf(nativePlaceholder(account)), at = 0)).copy(error = e.message ?: "Balance query failed", complete = false, lastAttemptAt = attemptedAt) }
            mutableState.update { it.copy(snapshots = it.snapshots + (account.id to snapshot)) }
        }
        val initial = firstPrices.await()
        val requestedIds = before.assets.map { it.id }.toSet()
        val discovered = prices.prices(mutableState.value.assets.filter { it.id !in requestedIds })
        val quotes = initial.quotes + discovered.quotes
        val priceError = listOfNotNull(initial.error, discovered.error).takeIf { it.isNotEmpty() }?.joinToString("\n")
        mutableState.update { s -> s.copy(snapshots = s.snapshots.mapValues { (_, snapshot) -> snapshot.copy(assets = snapshot.assets.map { a -> a.copy(quote = quotes[a.id] ?: a.quote?.copy(state = QuoteState.STALE)) }) }, priceError = priceError, updatedAt = System.currentTimeMillis()) }
        }
        persist()
    }
    fun updatePreferences(p: Preferences) { mutableState.update { it.copy(preferences = p) }; saveAsync() }
    fun toggleHidden(id: String) { mutableState.update { s -> s.copy(snapshots = s.snapshots.mapValues { (_, snapshot) -> snapshot.copy(assets = snapshot.assets.map { if (it.id == id) it.copy(hidden = !it.hidden) else it }) }) }; saveAsync() }
    fun removeAccount(id: String) { if (mutableState.value.busy) return; mutableState.update { it.copy(accounts = it.accounts.filterNot { a -> a.id == id }, snapshots = it.snapshots - id) }; saveAsync() }
    fun dismissMessage() { mutableState.update { it.copy(message = null) } }
    fun reportMessage(message: String) { mutableState.update { it.copy(message = message) } }
    private fun saveAsync() { viewModelScope.launch { try { persist() } catch (e: Exception) { mutableState.update { it.copy(message = e.message) } } } }
    override fun onCleared() { disconnect(); super.onCleared() }
}
