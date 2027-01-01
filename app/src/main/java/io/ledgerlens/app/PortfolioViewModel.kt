package io.ledgerlens.app

import android.app.Application
import android.app.ActivityManager
import android.os.Build
import android.os.PowerManager
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.ledgerlens.app.data.*
import io.ledgerlens.app.ledger.*
import io.ledgerlens.app.model.*
import io.ledgerlens.app.alerts.PriceAlertController
import io.ledgerlens.app.alerts.PriceAlertWorker
import io.ledgerlens.app.alerts.BackgroundTestWorker
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger

class PortfolioViewModel(app: Application): AndroidViewModel(app) {
    private val store = EncryptedStore(app)
    private val http = Http()
    private var storageLocked = false
    private val initial = try { store.load().withNormalizedAddresses() } catch (e: Exception) { storageLocked = true; PortfolioState(message = "Encrypted portfolio cannot be opened. Data has not been overwritten.") }
    private val prices = BinancePrices(http, initial.spotMarkets)
    private val balances = ChainBalances(http, initial.knownTokens())
    private val mutableState = MutableStateFlow(initial)
    val state = mutableState.asStateFlow()
    private val saveMutex = Mutex()
    private val alerts = PriceAlertController.get(app)
    val priceAlerts = alerts.status
    private val mutableBackgroundHealth = MutableStateFlow(BackgroundHealth())
    val backgroundHealth = mutableBackgroundHealth.asStateFlow()
    private val historyCache = HistoryCache(app)
    private var historyRepository: HistoryRepository? = null
    private val mutableHistory = MutableStateFlow(PortfolioHistory())
    val history = mutableHistory.asStateFlow()
    private val recordStore = DayRecordStore(app)
    private val mutableRecords = MutableStateFlow(try { DayRecords(recordStore.load()) } catch (_: Exception) { DayRecords(unreadable = true) })
    val records = mutableRecords.asStateFlow()
    private var historyJob: Job? = null
    private var requestedHistoryAssets: List<Asset> = emptyList()
    init {
        alerts.setPresentation(initial.preferences.language, initial.preferences.privacy)
        viewModelScope.launch {
            alerts.schedule()
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(PriceAlertWorker.UNIQUE_NAME).collect { work ->
                val current = work.firstOrNull { it.state == WorkInfo.State.RUNNING } ?: work.firstOrNull { !it.state.isFinished }
                val label = when (current?.state) { WorkInfo.State.RUNNING -> "backgroundRunning"; WorkInfo.State.ENQUEUED -> "backgroundScheduled"; WorkInfo.State.BLOCKED -> "backgroundWaiting"; else -> "backgroundUnscheduled" }
                mutableBackgroundHealth.update { it.copy(workState = label) }
            }
        }
    }
    fun refreshBackgroundHealth() {
        val app = getApplication<Application>()
        val optimized = runCatching { !app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName) }.getOrNull()
        val restricted = Build.VERSION.SDK_INT >= 28 && app.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        mutableBackgroundHealth.update { it.copy(batteryOptimized = optimized, restricted = restricted) }
    }
    fun scheduleBackgroundTest() {
        if (!alerts.status.value.settings.let { it.enabled && it.background }) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { BackgroundTestWorker.schedule(getApplication()).result.get(5, java.util.concurrent.TimeUnit.SECONDS) }
                reportMessage(io.ledgerlens.app.ui.Strings(mutableState.value.preferences.language)["backgroundTestScheduled"])
            } catch (e: CancellationException) { throw e } catch (e: Exception) { reportMessage(e.message ?: "Background test could not be scheduled") }
        }
    }
    private val quoteMutex = Mutex()
    private var foregroundJob: Job? = null
    private var transport: LedgerTransport? = null
    /** How to reach the device again: opening another Ledger app drops the current USB/BLE session. */
    private var reopen: (suspend () -> LedgerTransport)? = null
    private val engine = SigningEngine(app)
    private val transactions = TransactionData(http)
    private val receiptData = ReceiptData(http)
    private val balanceSync = BalanceSync(viewModelScope, mutableState,
        main = { account -> withContext(Dispatchers.Default) { balances.main(account, mutableState.value.preferences) } },
        names = { account, read, onBatch -> withContext(Dispatchers.Default) { balances.names(account, mutableState.value.preferences, read, onBatch) } },
        tokens = { balances.tokenCache }, save = { persist() }, report = ::reportMessage)
    private val receiptSync = ReceiptSync(viewModelScope, mutableState, fetch = { account, old ->
        val current = mutableState.value
        val tokens = current.assets.filter { it.chain == account.chain && it.contract != null }.associate { it.contract!! to TokenMeta(it.symbol, it.name, it.decimals) }
        withContext(Dispatchers.Default) { receiptData.fetch(account, current.preferences, old, tokens) }
    }, save = { persist() }, report = ::reportMessage)
    private val transferSync = TransferSync(mutableState, status = { record -> transactions.status(record, mutableState.value.accounts.find { it.id == record.accountId }?.address, mutableState.value.preferences) }, save = { persist() }, report = ::reportMessage)
    private val balanceAfterTransfer = BalanceAfterTransfer(mutableState, save = { persist() }) { account, done -> balanceSync.start(listOf(account)) { done(); refreshQuotes() } }
    private var openedBefore = false
    private val mutableTransfer = MutableStateFlow(TransferUi())
    val transfer = mutableTransfer.asStateFlow()
    private val mutableDevices = MutableStateFlow<List<NearbyLedger>>(emptyList())
    val devices = mutableDevices.asStateFlow()
    private val mutableConnection = MutableStateFlow<String?>(null)
    val connection = mutableConnection.asStateFlow()
    private val mutableWizard = MutableStateFlow<ImportWizard?>(null)
    val wizard = mutableWizard.asStateFlow()
    private var importJob: Job? = null
    private val mutableSources = MutableStateFlow(SourceReport())
    val sources = mutableSources.asStateFlow()
    private var leftAt: Long? = null
    private val mutableLocked = MutableStateFlow(initial.preferences.appLock)
    val locked = mutableLocked.asStateFlow()
    fun unlock() { leftAt = null; mutableLocked.value = false }
    /** Without a phone screen lock there is nothing to authenticate against, so the app stays usable. */
    fun appVisible(now: Long, deviceSecure: Boolean) {
        val p = mutableState.value.preferences
        if (!deviceSecure || !p.appLock) mutableLocked.value = false
        else if (shouldLock(true, leftAt, now, p.lockGraceMinutes)) mutableLocked.value = true
        leftAt = null
    }
    fun appHidden(now: Long) { if (!mutableLocked.value) leftAt = now }

    fun setForeground(active: Boolean) {
        alerts.setForeground(active)
        foregroundJob?.cancel(); foregroundJob = null
        // Closing the app during a first query must not leave the account without a balance. Once per launch, so a failure never loops.
        if (active && !openedBefore) { openedBefore = true; startBalances(mutableState.value.run { accounts.filter { (snapshots[it.id]?.at ?: 0) == 0L } }) }
        // Once a day, so that the day can be recorded. Never in the middle of a transfer: scanning a QR code also leaves the app for a moment.
        if (active && mutableTransfer.value.assetId == null && !mutableState.value.busy) startBalances(mutableState.value.dueToday(System.currentTimeMillis()), automatic = true)
        if (active) foregroundJob = viewModelScope.launch {
            supervisorScope {
                launch { while (isActive) { try { refreshQuotes() } catch (e: CancellationException) { throw e } catch (e: Exception) { reportMessage(e.message ?: "Price refresh failed") }; delay(30_000) } }
                launch { while (isActive) { try { checkTransfers() } catch (e: CancellationException) { throw e } catch (e: Exception) { reportMessage(e.message ?: "Status query failed") }; delay(30_000) } }
            }
        }
    }
    fun refreshPrices() { viewModelScope.launch { refreshQuotes() } }

    fun openMarket() {
        viewModelScope.launch { refreshQuotes(waitForCurrent = true) }
    }

    fun updateWatchlist(coins: Set<WatchCoin>) {
        if (storageLocked) {
            reportMessage("Encrypted storage is unavailable")
            return
        }
        mutableState.update { it.copy(watchlist = coins) }
        saveAsync()
        openMarket()
    }

    fun refreshHistory() {
        if (storageLocked) return
        requestedHistoryAssets = mutableState.value.countedAssets
        if (historyJob?.isActive == true) return
        historyJob = viewModelScope.launch {
            mutableHistory.update { it.copy(loading = true) }
            try {
                val repository = historyRepository ?: withContext(Dispatchers.IO) {
                    HistoryRepository(BinancePrices(http), historyCache.load(), save = { data -> withContext(Dispatchers.IO) { historyCache.save(data) } })
                }.also { historyRepository = it }
                do {
                    val requested = requestedHistoryAssets
                    val batch = repository.load(requested)
                    val latest = mutableState.value
                    val points = withContext(Dispatchers.Default) { valuePortfolioHistory(latest.countedAssets, batch.histories, System.currentTimeMillis()) }
                    mutableHistory.value = PortfolioHistory(points, loading = requestedHistoryAssets != requested, error = batch.error, unknownBalances = latest.unknownBalances)
                } while (requestedHistoryAssets != requested)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableHistory.update { it.copy(error = e.message ?: "Historical prices unavailable") } }
            finally { mutableHistory.update { it.copy(loading = false) } }
        }
    }
    private suspend fun refreshQuotes(waitForCurrent: Boolean = false) {
        if (storageLocked) return
        if (waitForCurrent) quoteMutex.lock() else if (!quoteMutex.tryLock()) return
        try {
            val current = mutableState.value
            val assets = current.assets
            val watch = setOf(WatchCoin.ADA, WatchCoin.NIGHT, WatchCoin.ETH)
            mutableState.update { it.copy(priceBusy = true) }
            refreshTwdRate()
            val batch = prices.prices(assets, watch)
            mutableState.update { s -> s.withQuotes(batch, assets).copy(priceError = batch.error, spotMarkets = prices.cache,
                watchQuotes = watch.mapNotNull { coin ->
                    val quote = batch.watchQuotes[coin] ?: s.watchQuotes[coin]?.copy(state = QuoteState.STALE)
                    quote?.let { coin to it }
                }.toMap(),
                watchPriceError = batch.watchError
            ) }
            refreshDayOpens()
            persist()
            val alertSnapshot = mutableState.value
            // Alert reference I/O is independent of quote cadence; this child stops with its caller.
            CoroutineScope(currentCoroutineContext()).launch { alerts.check(alertSnapshot, batch.quotes) }
        } finally { mutableState.update { it.copy(priceBusy = false) }; quoteMutex.unlock() }
    }
    /** The 24-hour reference moves slowly, so it is read far less often than prices. A failure only hides the change. */
    private suspend fun refreshDayOpens() {
        val current = mutableState.value; val now = System.currentTimeMillis()
        val symbols = current.assets.filter { it.quantity.signum() > 0 && it.quote?.state == QuoteState.LIVE }.mapNotNull(PriceMapping::symbol).toSet() - "USDT"
        if (symbols.all { symbol -> current.dayOpens[symbol]?.let { now - it.at in 0 until DAY_OPEN_REFRESH_MS } == true }) return
        val fresh = try { prices.dayOpens(symbols) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        mutableState.update { it.copy(dayOpens = fresh) }
    }
    private suspend fun refreshTwdRate() {
        val current = mutableState.value; val now = System.currentTimeMillis()
        if (current.preferences.currency != "TWD" || current.twdRate?.let { it.state == QuoteState.LIVE && now - it.at in 0..300_000 } == true) return
        val fresh = try { twdRate(http) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        mutableState.update { it.copy(twdRate = fresh ?: it.twdRate?.copy(state = QuoteState.STALE)) }
    }
    fun checkSources() {
        if (mutableSources.value.running) return
        mutableSources.update { it.copy(running = true) }
        viewModelScope.launch {
            try { val results = SourceCheck(Http()).run(mutableState.value.preferences); mutableSources.value = SourceReport(results, at = System.currentTimeMillis()) }
            finally { mutableSources.update { it.copy(running = false) } }
        }
    }
    private suspend fun persist() { if (storageLocked) return; saveMutex.withLock { val snapshot = mutableState.value; withContext(Dispatchers.IO) { store.save(snapshot) }; keepRecord() } }
    /**
     * A failure here never stops what was being saved: the accounts are already on disk, and the next save tries again.
     * Not cancellable: memory and file have to hold the same days, because every save writes all of them.
     */
    private suspend fun keepRecord() = withContext(NonCancellable) {
        val now = mutableRecords.value; if (now.unreadable) return@withContext
        val days = mutableState.value.dayRecord(System.currentTimeMillis())?.let { now.days.keeping(it) } ?: return@withContext
        mutableRecords.value = try { withContext(Dispatchers.IO) { recordStore.save(days) }; DayRecords(days) } catch (_: Exception) { now.copy(unsaved = true) }
    }
    fun deleteRecords() { viewModelScope.launch { saveMutex.withLock {
        try { withContext(Dispatchers.IO) { recordStore.save(emptyList()) }; mutableRecords.value = DayRecords() } catch (e: CancellationException) { throw e } catch (e: Exception) { reportMessage(e.message ?: "Operation failed") }
    } } }
    private fun action(block: suspend () -> Unit) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try { block() } catch (e: TimeoutCancellationException) { reportMessage("Ledger confirmation timed out") } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableState.update { it.copy(message = e.message ?: "Operation failed") } }
            finally { mutableState.update { it.copy(busy = false) } }
        }
    }
    fun connectUsb() = action { link("USB · Ledger") { UsbLedger.open(getApplication()) } }
    fun scanBle() = action { mutableDevices.value = BleLedger.scan(getApplication()); if (mutableDevices.value.isEmpty()) error("No Ledger Flex found. Enable Bluetooth on the device.") }
    fun connectBle(address: String) = action { link("BLE · Ledger Flex") { BleLedger.open(getApplication(), address) }; mutableDevices.value = emptyList() }
    private suspend fun link(label: String, open: suspend () -> LedgerTransport) {
        disconnect(); transport = open(); reopen = open; mutableConnection.value = label; mutableWizard.update { it?.connected() }
    }
    fun disconnect() { if (mutableTransfer.value.working) return; transport?.close(); transport = null; reopen = null; mutableConnection.value = null }
    fun openWizard() { if (mutableState.value.busy) return; mutableWizard.value = ImportWizard().let { if (mutableConnection.value != null) it.connected() else it } }
    fun closeWizard() {
        val left = mutableWizard.value ?: return; mutableWizard.value = null
        val job = importJob; job?.cancel()
        // Accounts imported before leaving early still need their first balance.
        if (left.step == WizardStep.DEVICE && left.imported.isNotEmpty()) viewModelScope.launch { job?.join(); loadImported(left.imported) }
    }
    fun toggleWizardChain(chain: Chain) { mutableWizard.update { it?.toggle(chain) } }
    fun startWizard(index: Int) { mutableWizard.update { it?.start(index) } }
    fun skipWizardChain() { mutableWizard.update { it?.skipped() }; finishWizard() }
    fun readWizardChain() {
        val form = mutableWizard.value ?: return; val chain = form.chain ?: return
        if (form.working || form.step != WizardStep.DEVICE || mutableState.value.busy) return
        mutableWizard.value = form.reading(); mutableState.update { it.copy(busy = true) }
        importJob = viewModelScope.launch {
            try {
                check(!storageLocked) { "Encrypted storage is unavailable" }
                val session = freshSession()
                val account = withContext(Dispatchers.Default) { PublicKeyReader.read(session, chain, form.accountIndex, "") }
                addAccount(account)
                mutableWizard.update { it?.succeeded(account.id) }
            } catch (e: TimeoutCancellationException) { mutableWizard.update { it?.failed("Ledger confirmation timed out") }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutableWizard.update { it?.failed(e.message ?: "Import failed") }
            } finally { mutableState.update { it.copy(busy = false) } }
            finishWizard()
        }
    }
    private suspend fun freshSession(): LedgerTransport {
        val open = reopen ?: error("Connect Ledger first")
        transport?.close(); transport = null
        val session = try { open() } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            delay(1_500); open()
        }
        transport = session
        return session
    }
    private suspend fun addAccount(account: Account) {
        check(mutableState.value.accounts.none { !it.watchOnly && it.chain == account.chain && it.path == account.path && it.publicKey == account.publicKey }) { "Account already imported" }
        // Importing the real account supersedes a watched copy, otherwise its balance would be counted twice.
        val replaced = mutableState.value.watchedCopies(account)
        balanceSync.cancel(replaced)
        mutableState.update { it.copy(accounts = it.accounts.filter { a -> a.id !in replaced } + account, receipts = it.receipts - replaced, snapshots = it.snapshots - replaced + (account.id to AccountSnapshot(listOf(nativePlaceholder(account)), at = 0, complete = false))) }
        persist()
    }
    /** Fetch balances for what was just imported instead of asking the user to press refresh. */
    private fun finishWizard() {
        val done = mutableWizard.value?.takeIf { it.step == WizardStep.DONE } ?: return
        if (done.imported.isNotEmpty()) loadImported(done.imported)
    }
    fun watchAddress(chain: Chain, address: String, name: String, onAdded: () -> Unit) = action {
        check(!storageLocked) { "Encrypted storage is unavailable" }
        val checked = validAddress(chain, address)
        val known = withContext(Dispatchers.Default) { mutableState.value.hasAddress(chain, checked) }
        check(!known) { "Account already imported" }
        val account = Account(java.util.UUID.randomUUID().toString(), name.trim().take(60).ifBlank { chain.title }, chain, "", "", checked, watchOnly = true)
        mutableState.update { it.copy(accounts = it.accounts + account, snapshots = it.snapshots + (account.id to AccountSnapshot(listOf(nativePlaceholder(account)), at = 0, complete = false))) }
        persist(); onAdded()
        // Accounts with many addresses are read again as well: only that tells whether this is one of theirs and already counted.
        // A query that is already under way may have written its answer before this address was there, so it starts over.
        val owners = mutableState.value.accounts.filter { it.chain == chain && it.canRotateReceivingAddress }; balanceSync.cancel(owners.map { it.id }.toSet())
        startBalances(listOf(account) + owners)
    }
    /** The same check as for sending, so a saved address can always be used. */
    fun saveContact(chain: Chain, address: String, name: String, onSaved: () -> Unit) = action {
        check(!storageLocked) { "Encrypted storage is unavailable" }
        val checked = validAddress(chain, address); val title = name.trim().take(60); require(title.isNotEmpty())
        mutableState.value.contact(chain, checked)?.let { error("Address is already saved") }
        check(mutableState.value.contacts.none { it.chain == chain && it.name.equals(title, ignoreCase = true) }) { "Contact name is already used" }
        val contact = Contact(java.util.UUID.randomUUID().toString(), title, chain, checked)
        mutableState.update { it.copy(contacts = it.contacts + contact) }
        try { persist() } catch (e: Exception) { mutableState.update { it.copy(contacts = it.contacts - contact) }; throw e }
        onSaved()
    }
    fun renameContact(id: String, name: String) {
        val title = name.trim().take(60); val contact = mutableState.value.contacts.find { it.id == id } ?: return; if (title.isEmpty()) return
        if (mutableState.value.contacts.any { it.id != id && it.chain == contact.chain && it.name.equals(title, ignoreCase = true) }) { reportMessage("Contact name is already used"); return }
        mutableState.update { it.copy(contacts = it.contacts.map { c -> if (c.id == id) c.copy(name = title) else c }) }; saveAsync()
    }
    fun deleteContact(id: String) { mutableState.update { it.copy(contacts = it.contacts.filterNot { c -> c.id == id }) }; saveAsync() }
    private suspend fun validAddress(chain: Chain, address: String): String {
        val valid = try { engine.run("validate", JSONObject().put("chain", chain.name).put("address", address.trim())) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error(if (e.message?.contains("Offline transaction engine") == true) e.message!! else "Invalid watch address") }
        return normalizeAddress(chain, JSONObject(valid).getString("address"))
    }
    fun renameAccount(id: String, name: String) {
        if (name.isBlank()) return
        mutableState.update { it.copy(accounts = it.accounts.map { a -> if (a.id == id) a.copy(name = name.trim().take(60)) else a }) }; saveAsync()
    }
    fun refresh() { if (!mutableState.value.busy) startBalances(mutableState.value.accounts) }
    /** Prices are asked once for the rows already listed; rows that a balance query adds are priced after it. */
    private fun startBalances(targets: List<Account>, automatic: Boolean = false) {
        if (storageLocked || targets.isEmpty()) return
        val listed = viewModelScope.async(start = CoroutineStart.LAZY) { priceRows(mutableState.value.assets) }
        balanceSync.start(targets, automatic) { added ->
            val first = listed.await()
            val priced = added.filter { PriceMapping.symbol(it) != null }
            if (priced.isNotEmpty()) priceRows(priced, first.error)
        }
        listed.start()
    }
    private suspend fun priceRows(rows: List<Asset>, earlierError: String? = null): PriceBatch = prices.prices(rows).also { batch ->
        mutableState.update { it.withQuotes(batch, rows).copy(priceError = listOfNotNull(earlierError, batch.error).joinToString("\n").ifEmpty { null }, spotMarkets = prices.cache) }
        persist()
    }
    /** Waits for a running Ledger or transfer step instead of dropping the first balance of a new account. */
    private fun loadImported(ids: List<String>) {
        viewModelScope.launch { mutableState.first { !it.busy }; startBalances(mutableState.value.accounts.filter { it.id in ids }) }
    }
    fun updatePreferences(p: Preferences) {
        val currencyChanged = p.currency != mutableState.value.preferences.currency
        mutableState.update { it.copy(preferences = p) }; alerts.setPresentation(p.language, p.privacy); saveAsync()
        if (currencyChanged) openMarket()
    }
    fun updatePriceAlerts(settings: PriceAlertSettings) { viewModelScope.launch { try { alerts.updateSettings(settings) } catch (e: Exception) { alerts.reportFailure(e.message ?: "Price alert check failed") } } }
    fun testPriceNotification() { if (!alerts.testNotification(mutableState.value)) reportMessage(io.ledgerlens.app.ui.Strings(mutableState.value.preferences.language)["alertBlocked"]) }
    fun toggleHidden(id: String) { mutableState.update { s -> s.copy(snapshots = s.snapshots.mapValues { (_, snapshot) -> snapshot.copy(assets = snapshot.assets.map { if (it.id == id) it.copy(hidden = !it.hidden) else it }) }) }; saveAsync() }
    fun removeAccount(id: String) {
        if (mutableState.value.busy) return
        if (mutableState.value.transfers.any { it.accountId == id && it.status in unresolved }) { reportMessage(io.ledgerlens.app.ui.Strings(mutableState.value.preferences.language)["pendingAccount"]); return }
        balanceSync.cancel(setOf(id))
        mutableState.update { it.copy(accounts = it.accounts.filterNot { a -> a.id == id }, snapshots = it.snapshots - id, receipts = it.receipts - id) }; saveAsync()
    }
    fun dismissMessage() { mutableState.update { it.copy(message = null) } }
    fun reportMessage(message: String) { mutableState.update { it.copy(message = message) } }
    fun openTransfer(assetId: String) {
        if (mutableTransfer.value.working || mutableState.value.sendLocked) return
        endAutomaticBalances()
        val asset = mutableState.value.assets.find { it.id == assetId } ?: return
        if (canTransfer(asset) && mutableState.value.accounts.any { it.id == asset.accountId && !it.watchOnly }) mutableTransfer.value = TransferUi(assetId = assetId,
            given = mutableState.value.transfers.filter { it.accountId == asset.accountId && (it.status == TransferStatus.RELEASED || it.status == TransferStatus.EXPIRED) }.map { it.txid }.toSet())
    }
    fun editTransfer(recipient: String, amount: String, maximum: Boolean) {
        if (!mutableTransfer.value.working) mutableTransfer.update { it.copy(recipient = recipient.take(300), amount = amount.take(90), maximum = maximum, draft = null, error = null, stage = null) }
    }
    /** The balance of the account is read again before every transfer, so nothing is lost by stopping the update the app started by itself. */
    private fun endAutomaticBalances() = mutableState.value.run { yielding.intersect(balanceWork.keys) }.let { if (it.isNotEmpty()) balanceSync.cancel(it) }
    fun closeTransfer() { if (!mutableTransfer.value.working) mutableTransfer.value = TransferUi() }
    private suspend fun freshAccount(account: Account) {
        val attempted = System.currentTimeMillis()
        val old = mutableState.value.snapshots[account.id]
        mutableState.update { s -> s.copy(snapshots = s.snapshots + (account.id to (old ?: AccountSnapshot(listOf(nativePlaceholder(account)), at = 0)).copy(lastAttemptAt = attempted))) }
        persist()
        val fresh = withContext(Dispatchers.Default) { balances.fetch(account, mutableState.value.preferences) }
        mutableState.update { s -> s.copy(snapshots = s.snapshots + (account.id to mergeSnapshot(fresh, s.snapshots[account.id]).copy(lastAttemptAt = attempted))) }
        persist()
    }
    fun prepareTransfer() {
        if (mutableTransfer.value.working || mutableState.value.sendLocked || storageLocked) return
        val form = mutableTransfer.value
        val asset = mutableState.value.assets.find { it.id == form.assetId } ?: return
        val account = mutableState.value.accounts.find { it.id == asset.accountId } ?: return
        mutableTransfer.update { it.copy(working = true, error = null, stage = "preparing", draft = null) }
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                check(canTransfer(asset)) { "Unsupported asset" }
                check(mutableState.value.transfers.none { it.accountId == account.id && it.status in unresolved }) { "This account has an unresolved transaction. Check its status before sending again." }
                val recipient = JSONObject(engine.run("validate", JSONObject().put("chain", account.chain.name).put("address", form.recipient.trim()))).getString("address")
                val units = if (form.maximum) BigInteger.ZERO else BigDecimal(form.amount).movePointRight(asset.decimals).toBigIntegerExact().also { require(it.signum() > 0) { "Amount must be positive" } }
                freshAccount(account)
                val data = transactions.prepare(account, asset, recipient, units, form.maximum, mutableState.value.preferences)
                val request = JSONObject().put("account", accountJson(account)).put("to", recipient).put("amount", units.toString()).put("maximum", form.maximum)
                    .put("contract", asset.contract ?: JSONObject.NULL).put("data", data)
                val prepared = engine.run("build", request); val row = JSONObject(prepared)
                val draft = TransferDraft(asset.id, account.id, account.chain, asset.symbol, row.getString("to"), rawAmount(row.getString("amount"), asset.decimals),
                    rawAmount(row.getString("fee"), account.chain.decimals), rawAmount(row.getString("extraNative"), account.chain.decimals), prepared, row.getLong("expiresAt"))
                transferSync.beforeSending(account.id, draft.nonce, form.given)
                mutableTransfer.update { it.copy(draft = draft, stage = "review") }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableTransfer.update { it.copy(error = e.message ?: "Preparation failed", stage = null) } }
            finally { mutableTransfer.update { it.copy(working = false) }; mutableState.update { it.copy(busy = false) } }
        }
    }
    /** Called only by the phone's explicit final confirmation button. */
    fun confirmTransfer() {
        val form = mutableTransfer.value; val draft = form.draft ?: return
        if (form.working || mutableState.value.sendLocked || storageLocked) return
        mutableTransfer.update { it.copy(working = true, error = null, stage = "ledgerApproval") }; mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                check(System.currentTimeMillis() < draft.expiresAt) { "Transaction estimate expired; prepare again" }
                transferSync.beforeSending(draft.accountId, draft.nonce, form.given)
                check(mutableState.value.transfers.none { it.accountId == draft.accountId && it.status in unresolved }) { "An unresolved transaction already exists" }
                // Opening the coin app drops the earlier session. Reconnect before, never during, signing.
                val session = freshSession()
                val signed = JSONObject(engine.run("sign", JSONObject(draft.preparedJson), session, LedgerPermit.reviewedTransaction(draft.chain)))
                check(System.currentTimeMillis() < draft.expiresAt) { "Transaction estimate expired during signing. Nothing was broadcast; prepare again." }
                val id = signed.getString("txid"); require(id.matches(Regex(if (draft.chain == Chain.ETH) "0x[0-9a-fA-F]{64}" else "[0-9a-fA-F]{64}")))
                val record = TransferRecord(id, draft.accountId, draft.chain, draft.symbol, draft.recipient, draft.amount.toPlainString(), TransferStatus.SUBMITTING, nonce = draft.nonce, validUntil = draft.validUntil)
                mutableState.update { it.copy(transfers = listOf(record) + it.transfers) }; persist()
                mutableTransfer.update { it.copy(stage = "broadcasting") }; var submission = Submission.ACCEPTED
                try {
                    transactions.broadcast(draft.chain, signed.getString("raw"), id, mutableState.value.preferences)
                    mutableState.update { it.copy(transfers = it.transfers.map { r -> if (r.txid == id) r.copy(status = TransferStatus.PENDING) else r }) }
                } catch (e: Exception) {
                    // A transport timeout can happen after node acceptance. Never automatically submit again.
                    submission = submissionAfter(e)
                    mutableState.update { it.copy(transfers = it.transfers.map { r -> if (r.txid == id) r.copy(status = TransferStatus.UNKNOWN, error = e.message) else r }) }
                }
                persist(); mutableTransfer.update { it.copy(stage = "submitted", draft = null, submission = submission) }
            } catch (e: TimeoutCancellationException) { mutableTransfer.update { it.copy(error = "Ledger confirmation timed out", stage = null, draft = null) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { mutableTransfer.update { it.copy(error = e.message ?: "Signing failed", stage = null, draft = null) } }
            finally { mutableTransfer.update { it.copy(working = false) }; mutableState.update { it.copy(busy = false) } }
        }
    }
    fun generateReceiveAddress(accountId: String) = action {
        check(!storageLocked) { "Encrypted storage is unavailable" }
        val account = mutableState.value.accounts.first { it.id == accountId }
        check(account.canRotateReceivingAddress)
        // The scan would overwrite the highest used index with an older one.
        if (accountId in mutableState.value.yielding) balanceSync.cancel(setOf(accountId))
        check(accountId !in mutableState.value.balanceWork) { "Account balance update in progress" }
        val knownUsed = mutableState.value.snapshots[accountId]?.highestUsedReceiveIndex ?: -1
        val first = maxOf(account.receiveIndex + 1, knownUsed + 1)
        val candidate = if (account.chain == Chain.BTC) balances.nextBitcoinReceiveIndex(account, mutableState.value.preferences, first, knownUsed) else BtcReceiveCandidate(first, knownUsed)
        val index = candidate.index
        check(index - candidate.highestUsed <= mutableState.value.preferences.scanGap) { "Unused receiving address gap reached" }
        check(index in 1..MAX_RECEIVE_INDEX) { "Receiving address scan limit reached" }
        withContext(Dispatchers.Default) { account.receivingAddress(index) }
        fun issued(s: PortfolioState) = s.copy(accounts = s.accounts.map { a -> if (a.id == accountId) a.copy(receiveIndex = index) else a }, snapshots = s.snapshots.mapValues { (id, snapshot) -> if (id == accountId) snapshot.copy(highestUsedReceiveIndex = candidate.highestUsed) else snapshot })
        saveMutex.withLock {
            // Publish only after encrypted persistence succeeds, before another save can acquire the lock.
            val saved = issued(mutableState.value)
            withContext(Dispatchers.IO) { store.save(saved) }
            mutableState.update { issued(it) }
        }
    }
    fun verifyAddress(accountId: String, receiveIndex: Int = 0) = action {
        val a = mutableState.value.accounts.find { it.id == accountId } ?: error("Account unavailable")
        check(!a.watchOnly) { "Unsupported asset" }
        val session = freshSession()
        require(receiveIndex in 0..a.receiveIndex)
        val receiving = withContext(Dispatchers.Default) { a.receivingAddress(receiveIndex) }
        engine.run("verifyAddress", accountJson(a).put("address", receiving.address).put("receiveIndex", receiveIndex), session, LedgerPermit.address(a.chain))
        reportMessage(io.ledgerlens.app.ui.Strings(mutableState.value.preferences.language)["addressVerified"])
    }
    /** Opening the page passes [force] = false and reuses recent results; the refresh button always queries. */
    fun refreshReceipts(force: Boolean = false) { if (!storageLocked) receiptSync.start(force) }
    fun unlockTransfer(txid: String) { if (!storageLocked) viewModelScope.launch { transferSync.unlock(txid) } }
    fun refreshTransfers() { viewModelScope.launch { checkTransfers(manual = true) } }
    private suspend fun checkTransfers(manual: Boolean = false) {
        if (storageLocked) return
        transferSync.check(manual)
        if (!mutableState.value.busy) balanceAfterTransfer.check()
    }
    private fun saveAsync() { viewModelScope.launch { try { persist() } catch (e: Exception) { mutableState.update { it.copy(message = e.message) } } } }
    override fun onCleared() { foregroundJob?.cancel(); transport?.close(); engine.close(); super.onCleared() }
}
