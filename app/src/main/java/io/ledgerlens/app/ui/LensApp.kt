package io.ledgerlens.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.ledgerlens.app.BuildConfig
import io.ledgerlens.app.ledger.NearbyLedger
import io.ledgerlens.app.model.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val grouped = java.text.DecimalFormat("#,##0.00", java.text.DecimalFormatSymbols(Locale.US)).apply { roundingMode = RoundingMode.HALF_UP }
private fun money(n: BigDecimal): String = synchronized(grouped) { grouped.format(n) }
private val plainNumber = Regex("([+−-]?)([0-9]+)(\\.[0-9]+)?")
/** Works on text, so the phone's language never changes the separators. Anything but a plain decimal is returned as it is. */
internal fun groupDigits(plain: String): String {
    val (sign, whole, fraction) = plainNumber.matchEntire(plain)?.destructured ?: return plain
    return sign + whole.reversed().chunked(3).joinToString(",").reversed() + fraction
}
private fun quantity(n: BigDecimal) = groupDigits(n.stripTrailingZeros().toPlainString())
/** Rows shorten long balances, but never make a tiny holding look like zero. */
internal fun shortQuantity(n: BigDecimal): String {
    val cut = n.setScale(minOf(6, maxOf(0, n.scale())), RoundingMode.DOWN)
    return if (cut.signum() == 0 && n.signum() > 0) "<0.000001" else cut.stripTrailingZeros().toPlainString()
}
/** Two decimals are enough for a reference rate; only rates below 1 keep significant digits. */
internal fun shortRate(n: BigDecimal): String = if (n >= BigDecimal.ONE) money(n) else n.round(java.math.MathContext(3)).stripTrailingZeros().toPlainString()
/** Signs are written out: color alone would not work for color-blind readers or when the convention is swapped. */
internal fun signedPercent(n: BigDecimal): String = when (n.signum()) { 1 -> "+"; -1 -> "−"; else -> "" } + money(n.abs()) + "%"
internal fun sharePercent(n: BigDecimal): String = if (n < BigDecimal("0.1")) "<0.1%" else n.setScale(1, RoundingMode.HALF_UP).toPlainString() + "%"
@Composable private fun moveColor(n: BigDecimal, redUp: Boolean, hero: Boolean = false): Color {
    val c = LocalLensColors.current
    return when { n.signum() == 0 -> if (hero) c.heroMuted else MaterialTheme.colorScheme.onSurfaceVariant; (n.signum() > 0) == redUp -> if (hero) c.heroRed else c.red; else -> if (hero) c.heroGreen else c.green }
}
/** Receipts can be years old, so the year appears whenever it is not the current one. */
private fun receivedAt(at: Long): String { val zone = java.time.ZoneId.systemDefault(); val day = java.time.Instant.ofEpochMilli(at).atZone(zone); return if (day.year == java.time.LocalDate.now(zone).year) timestamp(at) else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(at)) }
private fun timestamp(at: Long?) = if (at == null || at == 0L) "—" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))
internal val primaryButton = Modifier.fillMaxWidth().heightIn(min = 52.dp)
private const val HOME = 5
private const val ACTIVITY = 3
private const val ACCOUNTS = 1
private const val SETTINGS = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun LensApp(
    state: PortfolioState, devices: List<NearbyLedger>, connection: String?, onRefresh: () -> Unit,
    onUsb: () -> Unit, onScan: () -> Unit, onBle: (String) -> Unit, onDisconnect: () -> Unit,
    onPreferences: (Preferences) -> Unit,
    onHide: (String) -> Unit, onRemove: (String) -> Unit, onDismiss: () -> Unit,
    onPrices: () -> Unit = onRefresh,
    transfer: TransferUi = TransferUi(), onSend: (String) -> Unit = {}, onTransferEdit: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onTransferClose: () -> Unit = {}, onTransferScan: () -> Unit = {}, onPrepare: () -> Unit = {}, onConfirm: () -> Unit = {},
    onVerify: (String, Int) -> Unit = { _, _ -> }, onStatus: () -> Unit = {}, onGenerateReceive: (String) -> Unit = {},
    priceAlerts: PriceAlertStatus = PriceAlertStatus(), onPriceAlerts: (PriceAlertSettings) -> Unit = {}, onTestNotification: () -> Unit = {}, onNotificationSettings: () -> Unit = {},
    history: PortfolioHistory = PortfolioHistory(), onHistory: () -> Unit = {}, backgroundHealth: BackgroundHealth = BackgroundHealth(),
    onBatterySettings: () -> Unit = {}, onBatteryOptimizationSettings: () -> Unit = {}, onBackgroundTest: () -> Unit = {},
    onMarketOpened: () -> Unit = {}, wizard: ImportWizard? = null, sources: SourceReport = SourceReport(), features: FeatureActions = FeatureActions(), records: DayRecords = DayRecords()
) {
    val s = remember(state.preferences.language) { Strings(state.preferences.language) }
    var tab by rememberSaveable { mutableIntStateOf(HOME) }
    var settingsPage by rememberSaveable { mutableStateOf<String?>(null) }
    var connect by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var assetId by rememberSaveable { mutableStateOf<String?>(null) }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var txid by rememberSaveable { mutableStateOf<String?>(null) }
    var receiptId by rememberSaveable { mutableStateOf<String?>(null) }
    var allocationOpen by rememberSaveable { mutableStateOf(false) }
    var receiving by rememberSaveable { mutableStateOf<String?>(null) }
    var receivingAsset by rememberSaveable { mutableStateOf<String?>(null) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var contactId by rememberSaveable { mutableStateOf<String?>(null) }
    /** The address to save as a contact. Without a chain the user picks both. */
    var saving by rememberSaveable { mutableStateOf<String?>(null) }; var savingChain by rememberSaveable { mutableStateOf<Chain?>(null) }
    fun save(chain: Chain?, address: String) { savingChain = chain; saving = address }
    // The preview never covers real accounts: the first one ends it, and removing the last one does not bring it back.
    val previewing = preview && state.accounts.isEmpty()
    LaunchedEffect(state.accounts.isEmpty()) { if (preview && state.accounts.isNotEmpty()) { preview = false; tab = HOME } }
    // The refresh button depends on what the activity page shows. Leaving the page resets the choice.
    var activityKind by rememberSaveable(tab, previewing) { mutableStateOf("all") }
    var activityChain by rememberSaveable(tab, previewing) { mutableStateOf<String?>(null) }
    val shown = if (previewing) demoState().copy(preferences = state.preferences) else state
    val destinations = listOf(Triple(HOME, "overview", Icons.Outlined.AccountBalanceWallet), Triple(ACTIVITY, "activity", Icons.Outlined.Receipt), Triple(ACCOUNTS, "accounts", Icons.Outlined.Key), Triple(SETTINGS, "settings", Icons.Outlined.Settings))
    LaunchedEffect(tab, previewing) { if (tab == ACTIVITY && !previewing) features.receipts(false) }
    LaunchedEffect(connection) { if (connection != null) connect = false }
    BackHandler(tab != HOME) { if (tab == SETTINGS && settingsPage != null) settingsPage = null else tab = HOME }
    fun openReceive(asset: Asset) { receiving = asset.accountId; receivingAsset = asset.id }
    Scaffold(
        topBar = { Column {
            TopAppBar(title = { Text(when { tab == HOME -> "Ledger Lens"; tab == SETTINGS && settingsPage != null -> s["set" + settingsPage]; else -> s[destinations.first { it.first == tab }.second] }, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { if (tab == SETTINGS && settingsPage != null) IconButton(onClick = { settingsPage = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, s["back"]) } },
                actions = {
                    if (tab == HOME) {
                        IconButton(onClick = { onPreferences(state.preferences.copy(privacy = !state.preferences.privacy)) }) { Icon(if (state.preferences.privacy) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, s[if (state.preferences.privacy) "reveal" else "private"]) }
                        IconButton(onClick = { if (state.accounts.isEmpty()) onPrices() else onRefresh() }, enabled = !previewing && !state.busy && (state.accounts.isEmpty() || state.accounts.any { state.balanceWork[it.id] != BalanceStage.MAIN })) { Icon(Icons.Outlined.Refresh, s["refreshAll"]) }
                    }
                    if (tab == ACTIVITY) {
                        val can = activityRefresh(state, activityKind, activityChain)
                        IconButton(onClick = { if (can.transfers) onStatus(); if (can.receipts) features.receipts(true) }, enabled = !previewing && (can.transfers || can.receipts)) { Icon(Icons.Outlined.Refresh, s["checkStatus"]) }
                    }
                })
            if (state.busy || BalanceStage.MAIN in state.balanceWork.values) LinearProgressIndicator(Modifier.fillMaxWidth())
        } },
        bottomBar = { NavigationBar { destinations.forEach { (id, key, icon) ->
            NavigationBarItem(selected = tab == id, onClick = {
                if (id == HOME && tab != id && !previewing) onMarketOpened()
                if (id == SETTINGS) settingsPage = null
                tab = id
            }, icon = {
                val waiting = if (id == ACTIVITY) shown.transfers.count { it.status in unresolved } else 0
                if (waiting > 0) BadgedBox(badge = { Badge { Text("$waiting") } }) { Icon(icon, null) } else Icon(icon, null)
            }, label = { Text(s[key]) })
        } } }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val page = Modifier.widthIn(max = 840.dp).fillMaxWidth()
            when (tab) {
                // A chain picked in the preview must not hide the first real account.
                HOME -> key(previewing) { Home(shown, s, previewing, page, onPreview = { preview = !preview }, onAdd = { adding = true }, onHistory = { historyOpen = true; onHistory() }, onPick = { picking = it },
                    onAsset = { assetId = it.id }, onSources = { settingsPage = "Data"; tab = SETTINGS }, onAllocation = { allocationOpen = true }) }
                ACTIVITY -> Activity(shown, s, previewing, { preview = false }, page, activityKind, { activityKind = it }, activityChain, { activityChain = it }, { settingsPage = "Data"; tab = SETTINGS }, { receiptId = it.id }) { txid = it.txid }
                ACCOUNTS -> Accounts(shown, s, previewing, { preview = false }, page, { adding = true }) { accountId = it.id }
                else -> Settings(settingsPage, { settingsPage = it }, state.preferences, s, onPreferences, page, sources, features.checkSources, book = { AddressBookPage(state.contacts, s, { save(null, "") }) { contactId = it.id } }) {
                    PriceAlertSettingsPanel(priceAlerts, s, onPriceAlerts, onTestNotification, onNotificationSettings, backgroundHealth, onBatterySettings, onBatteryOptimizationSettings, onBackgroundTest)
                }
            }
        }
    }
    // Half open, the chart would be below the edge.
    if (historyOpen) ModalBottomSheet(onDismissRequest = { historyOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) { HistorySheet(history, records, state.preferences, s, onHistory, features.deleteRecords) }
    }
    if (allocationOpen) ModalBottomSheet(onDismissRequest = { allocationOpen = false }) {
        if (previewing) Box(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp)) { Notice(s["demoNotice"], Icons.Outlined.Info) }
        AllocationSheet(shown, s)
    }
    shown.assets.find { it.id == assetId }?.let { asset ->
        AssetScreen(asset, shown, s, previewing, { assetId = null }, { onSend(asset.id) }, { openReceive(asset) }, { onHide(asset.id) }, { receiptId = it.id }) { txid = it.txid }
    }
    shown.accounts.find { it.id == accountId }?.let { a ->
        AccountScreen(a, shown, s, previewing, { accountId = null }, { receiving = a.id; receivingAsset = null }, { features.rename(a.id, it) }) { onRemove(a.id); accountId = null }
    }
    shown.transfers.find { it.txid == txid }?.let { TransferDetail(it, s, state.preferences.privacy, previewing, state.transferWork, features.unlock, state.contact(it.chain, it.recipient), { save(it.chain, it.recipient) }) { txid = null } }
    shown.receipts.values.firstNotNullOfOrNull { log -> log.rows.find { it.id == receiptId } }?.let { ReceiptDetail(it, shown, s, previewing) { receiptId = null } }
    picking?.let { mode -> PickAsset(mode, state, s, { picking = null }) { asset -> picking = null; if (mode == "send") onSend(asset.id) else openReceive(asset) } }
    if (connect) ModalBottomSheet(onDismissRequest = { if (!state.busy) connect = false }) { ConnectionPanel(state, devices, connection, s, onUsb, onScan, onBle, onDisconnect) }
    if (!connect) {
        state.accounts.find { it.id == receiving }?.let { a -> ReceiveScreen(a, s, state.busy, connection, { receiving = null }, { connect = true }, { onVerify(a.id, it) }, state.assets.find { it.id == receivingAsset }, { onGenerateReceive(a.id) }) }
        state.assets.find { it.id == transfer.assetId }?.let { asset -> state.accounts.find { it.id == asset.accountId }?.let { account ->
            val used = state.transfers.any { it.chain == asset.chain && it.recipient == transfer.draft?.recipient && it.status == TransferStatus.CONFIRMED }
            val address = transfer.draft?.recipient ?: transfer.recipient
            val known = remember(state.accounts, state.contacts, state.transfers, state.receipts, asset.chain) { state.knownAddresses(asset.chain) }
            SendScreen(transfer, asset, account, s, connection, onTransferClose, { connect = true }, onTransferEdit, onTransferScan, onPrepare, onConfirm, newRecipient = !used, privacy = state.preferences.privacy,
                onActivity = { assetId = null; tab = ACTIVITY; onTransferClose() }, contacts = state.contacts.filter { it.chain == asset.chain }.sortedBy { it.name.lowercase() },
                contact = state.contact(asset.chain, address), similar = remember(known, address) { known.lookalike(asset.chain, address) }, onSaveContact = { save(asset.chain, transfer.recipient) })
        } }
    }
    state.contacts.find { it.id == contactId }?.let { c -> ContactScreen(c, s, { features.renameContact(c.id, it) }, { contactId = null; features.deleteContact(c.id) }) { contactId = null } }
    saving?.let { address -> ContactForm(state, s, savingChain, address, features.saveContact) { saving = null } }
    if (adding && wizard == null) AddAccountScreen(s, state.busy, { adding = false }, { adding = false; features.openWizard() }, features.watch)
    wizard?.let { ImportWizardScreen(it, state.accounts, state.busy, devices, s, features, onUsb, onScan, onBle, state.balanceWork) }
    state.message?.let { message -> AlertDialog(onDismissRequest = onDismiss, title = { Text("Ledger Lens") }, text = { Text(s.explain(message)) }, confirmButton = { TextButton(onClick = onDismiss) { Text(s["close"]) } }) }
}

internal fun Collection<Account>.chainTitles() = map { it.chain.title }.distinct().joinToString("、")
private fun PortfolioState.missingBalance(accountId: String, s: Strings) = s[if (readingBalance(accountId)) "balanceLoading" else "unknownBalance"]
@Composable internal fun LoadingLine(text: String) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(text, style = MaterialTheme.typography.bodyMedium) }
private fun watchLabel(a: Account, state: PortfolioState, s: Strings) = if (!a.watchOnly) null else listOfNotNull(s["watchTag"], state.holder(a)?.let { s["watchIncluded"].format(it.name) }).joinToString(" · ")
private fun stakingLabel(asset: Asset, s: Strings) = if (asset.isStaking) " · " + s[asset.contract!!] else ""
/** Null hides the row when the balance or price is unknown, so a missing value never looks like zero. */
private fun assetValue(asset: Asset, state: PortfolioState): String? {
    if (!asset.balanceKnown || asset.quote == null || asset.quote.state == QuoteState.MISSING) return null
    if (state.preferences.privacy) return "••••"
    return inCurrency(asset.value, state)
}
private fun inCurrency(value: BigDecimal, state: PortfolioState): String {
    val rate = state.twdRate?.takeIf { state.preferences.currency == "TWD" }
    return if (rate != null) formatTwd(value, rate) else money(value) + " USDT"
}

@Composable private fun Coin(symbol: String, chain: Chain) {
    if (isUnnamed(symbol)) return UnknownCoin()
    val color = when (chain) { Chain.BTC -> Color(0xFFB25A00); Chain.ETH -> Color(0xFF5A6178); Chain.TRON -> Color(0xFFBF2630); Chain.ADA -> Color(0xFF1267B8) }
    Box(Modifier.size(40.dp).background(color, CircleShape), contentAlignment = Alignment.Center) { Text(symbol.take(4), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}
/** An unverified token must not borrow a familiar badge: "USDT-GIFT" would otherwise be shortened to "USDT". */
@Composable private fun UnknownCoin() = Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) { Text("?", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold) }
/** Without [onClick] the row only shows something. [note] gets a line of its own at the bottom. */
@Composable internal fun ListRow(title: String, subtitle: String, onClick: (() -> Unit)?, lead: (@Composable () -> Unit)? = null, end: String? = null, endSub: String? = null, alert: Boolean = false, note: AnnotatedString? = null) {
    val below = AnnotatedString(subtitle)
    val amounts: @Composable (Modifier) -> Unit = { modifier -> Column(modifier, horizontalAlignment = Alignment.End) {
        FitText(end.orEmpty(), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
        endSub?.let { FitText(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End) }
    } }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val apart = end != null && !amountFitsBeside(title, below, end, endSub, maxWidth - if (lead == null) 0.dp else 52.dp)
            Column(Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).heightIn(min = 64.dp).padding(vertical = 10.dp), verticalArrangement = Arrangement.Center) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    lead?.invoke()
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (below.isNotEmpty()) FitText(below, style = MaterialTheme.typography.bodySmall, color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        note?.let { FitText(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    if (end != null) { if (!apart) amounts(Modifier.widthIn(max = amountColumn)) }
                    else if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (apart) amounts(Modifier.fillMaxWidth())
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
    }
}
private val amountColumn = 180.dp
/** Long amounts wrap instead of squeezing out the name on the left. With large fonts even that is not enough, and the amounts get a line of their own. */
@Composable private fun amountFitsBeside(title: String, below: AnnotatedString, end: String, endSub: String?, room: Dp): Boolean {
    val fitter = rememberTextFitter(); val density = LocalDensity.current; val big = MaterialTheme.typography.titleMedium; val small = MaterialTheme.typography.bodySmall
    return remember(title, below, end, endSub, room, fitter, big, small) { with(density) {
        val texts = listOfNotNull(AnnotatedString(end) to big, endSub?.let { AnnotatedString(it) to small }); val column = amountColumn.toPx()
        val widest = texts.maxOf { (text, style) -> fitter.width(text, style) }; val left = (room - 12.dp).toPx() - minOf(column, widest)
        (widest <= column || texts.all { (text, style) -> fitter.fits(text, style, column) }) && fitter.fitsAsIs(AnnotatedString(title), big, left) && fitter.fits(below, small, left)
    } }
}
@Composable private fun ChainChips(selected: String?, s: Strings, onSelect: (String?) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(s["all"]) })
        Chain.entries.forEach { c -> FilterChip(selected = selected == c.name, onClick = { onSelect(c.name) }, label = { Text(c.title) }) }
    }
}
/** [amount] keeps the number in one piece. The send review does not ask for it, so that page looks as before. */
@Composable internal fun DetailLine(key: String, value: String, amount: Boolean = false) {
    Column { Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) { Text(key, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); if (amount) FitText(value, Modifier.weight(1.2f), textAlign = TextAlign.End) else Text(value, Modifier.weight(1.2f), textAlign = TextAlign.End) }; HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)) }
}
@Composable private fun AssetRow(asset: Asset, state: PortfolioState, s: Strings, onClick: () -> Unit) {
    val privacy = state.preferences.privacy; val account = state.accounts.find { it.id == asset.accountId }
    // "No price" next to a balance or price that is still being read would look like a final answer.
    val price = when { privacy -> null; asset.quote == null || asset.quote.state == QuoteState.MISSING -> s["noPrice"].takeIf { asset.balanceKnown && (asset.quote != null || !state.readingBalance(asset.accountId)) }; else -> quantity(asset.quote.price) + " USDT" + if (asset.quote.state == QuoteState.STALE) " · " + s["stale"] else "" }
    val several = state.accounts.count { it.chain == asset.chain } > 1
    val subtitle = listOfNotNull(asset.chain.title, unnamedContract(asset.symbol, asset.contract), account?.let { watchLabel(it, state, s) }, account?.name.takeIf { (several || account?.watchOnly == true) && it != asset.chain.title }, s["hidden"].takeIf { asset.hidden }, price).joinToString(" · ")
    val amount = if (privacy) "••••" else if (!asset.balanceKnown) state.missingBalance(asset.accountId, s) else groupDigits(shortQuantity(asset.quantity)) + " " + tokenLabel(asset.symbol, s)
    val value = assetValue(asset, state)
    val change = if (privacy) null else priceDayChange(asset, state.dayOpens)?.let { buildAnnotatedString { withStyle(SpanStyle(color = moveColor(it, state.preferences.redUp), fontWeight = FontWeight.Medium)) { append(signedPercent(it)) } } }
    ListRow(tokenLabel(asset.symbol, s) + stakingLabel(asset, s), subtitle, onClick, { Coin(asset.symbol, asset.chain) }, value ?: amount, amount.takeIf { value != null }, note = change)
}

@Composable private fun ShareRow(symbol: String, percent: BigDecimal, detail: String? = null) {
    val scale = LocalDensity.current.fontScale; val row = Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}
    // One hue for every row: the label names the coin, so the bar only has to show size.
    val bar: @Composable (Modifier) -> Unit = { modifier -> Box(modifier.height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(percent.toFloat().div(100f).coerceIn(0.01f, 1f)).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
    } }
    val amount: @Composable (String) -> Unit = { FitText(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    // Decided by the font size alone: bars can only be compared when every row has the same layout.
    if (detail != null && scale >= 1.3f) Column(row, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(symbol, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); FitText(sharePercent(percent), style = MaterialTheme.typography.bodyMedium) }
        bar(Modifier.fillMaxWidth()); amount(detail)
    } else Row(row, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(symbol, Modifier.width(72.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        bar(Modifier.weight(1f))
        // A fixed column keeps every track the same length, otherwise the bars could not be compared.
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(if (detail == null) 56.dp * scale else 120.dp)) {
            FitText(sharePercent(percent), style = MaterialTheme.typography.bodyMedium)
            detail?.let { amount(it) }
        }
    }
}
@Composable private fun AllocationCard(slices: List<AllocationSlice>, s: Strings, onOpen: () -> Unit) {
    Surface(onClick = onOpen, color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(s["allocation"], Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            // Folding a single asset into "other" would hide its name without saving a row.
            val top = if (slices.size <= 4) slices else slices.take(3)
            top.forEach { ShareRow(it.symbol, it.percent) }
            if (slices.size > top.size) ShareRow(s["allocationOther"], slices.drop(top.size).fold(BigDecimal.ZERO) { sum, slice -> sum + slice.percent })
        }
    }
}
@Composable private fun AllocationSheet(state: PortfolioState, s: Strings) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(s["allocation"], style = MaterialTheme.typography.headlineSmall)
        if (state.preferences.privacy) Text(s["allocationPrivacy"], color = MaterialTheme.colorScheme.onSurfaceVariant)
        else allocation(state).forEach { ShareRow(it.symbol, it.percent, inCurrency(it.value, state)) }
        Text(s["allocationBasis"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun Home(state: PortfolioState, s: Strings, preview: Boolean, modifier: Modifier, onPreview: () -> Unit, onAdd: () -> Unit, onHistory: () -> Unit, onPick: (String) -> Unit, onAsset: (Asset) -> Unit, onSources: () -> Unit, onAllocation: () -> Unit) {
    var chain by rememberSaveable { mutableStateOf<String?>(null) }
    val list = rememberLazyListState(); LaunchedEffect(preview) { list.scrollToItem(0) }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        if (preview) item { Notice(s["demoNotice"], Icons.Outlined.Info); TextButton(onClick = onPreview) { Text(s["exitDemo"]) } }
        if (state.accounts.isEmpty()) item { EmptyPortfolio(s, onAdd, onPreview) }
        else {
            item { Total(state, s, preview, onHistory) }
            if (!preview) item {
                Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { onPick("send") }, enabled = !state.sendLocked, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Outlined.ArrowUpward, null); Spacer(Modifier.width(8.dp)); Text(s["send"]) }
                    OutlinedButton(onClick = { onPick("receive") }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Outlined.ArrowDownward, null); Spacer(Modifier.width(8.dp)); Text(s["receive"]) }
                }
            }
            val naming = state.accounts.filter { state.balanceWork[it.id] == BalanceStage.TOKENS }
            // Watched addresses cannot send anyway, so the grey button needs no explanation for them.
            if (naming.isNotEmpty()) item { Box(Modifier.padding(bottom = 12.dp)) { Notice(s["tokensLoading"] + naming.chainTitles() + if (state.sendLocked && state.accounts.any { !it.watchOnly }) "\n" + s["sendWaits"] else "", Icons.Outlined.HourglassTop) } }
            // A failed update has its own explanation below.
            if (state.accounts.any { it.id !in state.balanceWork && state.snapshots[it.id]?.let { snap -> snap.tokensUnread && snap.error == null && snap.warning == null } == true }) item { Box(Modifier.padding(bottom = 12.dp)) { Notice(s["tokensUnread"], Icons.Outlined.Info) } }
            item { HomeProblems(state, s, preview, onSources) }
            val slices = if (state.preferences.privacy) emptyList() else allocation(state)
            if (slices.size > 1) item { AllocationCard(slices, s, onAllocation) }
            item { ChainChips(chain, s) { chain = it } }
            val assets = state.visible.filter { chain == null || it.chain.name == chain }.sortedWith(compareByDescending<Asset> { it.value }.thenBy { it.symbol })
            if (assets.isEmpty()) item { Text(s["hiddenEmpty"], Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(assets, key = { it.id }) { a -> AssetRow(a, state, s) { onAsset(a) } }
        }
        if (!preview) item {
            Column(Modifier.padding(top = 24.dp, bottom = 16.dp)) {
                Text(s["referenceRates"], style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RateLine(state, s, WatchCoin.ADA, WatchCoin.NIGHT); RateLine(state, s, WatchCoin.ETH, WatchCoin.ADA)
                Text(s["referenceRateBasis"], Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
@Composable private fun RateLine(state: PortfolioState, s: Strings, base: WatchCoin, counter: WatchCoin) {
    val rate = referenceRate(state.watchQuotes, base, counter)
    DetailLine("1 ${base.label}", rate?.let { shortRate(it.quotePerBase) + " " + counter.label } ?: s["referenceRateUnavailable"], amount = true)
}
@Composable private fun Total(state: PortfolioState, s: Strings, preview: Boolean, onHistory: () -> Unit) {
    val privacy = state.preferences.privacy; val twd = state.preferences.currency == "TWD"; val rate = state.twdRate
    val balanceAt = state.countedAccounts.ifEmpty { state.accounts }.mapNotNull { state.snapshots[it.id]?.at?.takeIf { at -> at > 0 } }.minOrNull()
    val colors = LocalLensColors.current
    Surface(color = colors.hero, contentColor = colors.onHero, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.clickable(enabled = !preview, role = Role.Button, onClickLabel = s["historyTitle"], onClick = onHistory).padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s[if (state.valuationComplete || !state.hasKnownValuation) "walletEstimate" else "walletPartial"], color = colors.heroMuted)
            // A smaller unit keeps six-figure totals on one line inside the card.
            FitText(when { privacy -> AnnotatedString("••••"); !state.hasKnownValuation -> AnnotatedString("—"); twd && rate != null -> AnnotatedString(formatTwd(state.total, rate)); else -> buildAnnotatedString { append(money(state.total)); withStyle(SpanStyle(fontSize = (18 / 34f).em)) { append(" USDT") } } }, style = MaterialTheme.typography.headlineLarge)
            if (twd && !privacy) FitText(if (rate == null) s["twdUnavailable"] else (if (state.hasKnownValuation) money(state.total) + " USDT · " else "") + s[if (state.rateOld) "rateOld" else "rateAt"] + " 1 USDT = NT$ " + quantity(rate.price), style = MaterialTheme.typography.bodyMedium)
            if (!privacy) portfolioDayChange(state)?.let { change ->
                val sign = when (change.amount.signum()) { 1 -> "+"; -1 -> "−"; else -> "" }
                FitText(buildAnnotatedString { withStyle(SpanStyle(color = moveColor(change.percent, state.preferences.redUp, hero = true), fontWeight = FontWeight.SemiBold)) { append(signedPercent(change.percent)) }; append("  " + sign + inCurrency(change.amount.abs(), state)); withStyle(SpanStyle(color = colors.heroMuted)) { append(" · " + s["dayChange"]) } }, style = MaterialTheme.typography.bodyMedium)
            }
            if (!preview) Text(s["balanceAt"] + " " + timestamp(balanceAt) + " · " + s["priceAt"] + " " + timestamp(state.updatedAt) + if (twd && rate != null) " · " + s["rateAt"] + " " + timestamp(rate.at) else "", style = MaterialTheme.typography.bodySmall, color = colors.heroMuted)
            if (state.accounts.any { it.watchOnly } && !state.preferences.countWatched) Text(s["watchExcluded"], style = MaterialTheme.typography.bodySmall, color = colors.heroMuted)
            if (!preview) Text(s["viewHistory"], Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable private fun AssetScreen(asset: Asset, state: PortfolioState, s: Strings, preview: Boolean, onClose: () -> Unit, onSend: () -> Unit, onReceive: () -> Unit, onHide: () -> Unit, onReceipt: (Receipt) -> Unit, onTransfer: (TransferRecord) -> Unit) {
    val privacy = state.preferences.privacy; val account = state.accounts.find { it.id == asset.accountId }
    TransferWindow(tokenLabel(asset.symbol, s) + stakingLabel(asset, s), s, false, onClose) {
        if (preview) Notice(s["demoNotice"], Icons.Outlined.Info)
        Column {
            FitText(if (privacy) "••••" else if (!asset.balanceKnown) state.missingBalance(asset.accountId, s) else quantity(asset.quantity) + " " + tokenLabel(asset.symbol, s), style = MaterialTheme.typography.headlineSmall)
            assetValue(asset, state)?.let { FitText("≈ $it" + if (state.rateOld && !privacy) " · " + s["rateOld"] else "", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (asset.isStaking) Notice(s["stakingHint"], Icons.Outlined.Info)
        else if (!preview) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (canTransfer(asset) && account?.watchOnly == false) Button(onClick = onSend, enabled = !state.sendLocked, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["send"]) }
            OutlinedButton(onClick = onReceive, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["receive"]) }
        }
        Column {
            DetailLine(s["price"], if (privacy) "••••" else asset.quote?.takeIf { it.state != QuoteState.MISSING }?.let { quantity(it.price) } ?: s["noPrice"], amount = true)
            if (!privacy) priceDayChange(asset, state.dayOpens)?.let { DetailLine(s["dayChange"], signedPercent(it), amount = true) }
            DetailLine(s["balanceTime"], timestamp(state.snapshots[asset.accountId]?.at))
            DetailLine(s["priceTime"], timestamp(asset.quote?.at))
            DetailLine(s["network"], asset.chain.title)
            DetailLine(s["accounts"], account?.name.orEmpty())
            if (canTransfer(asset)) DetailLine(s["feePaidIn"], asset.chain.symbol)
        }
        val records = (state.transfers.filter { it.accountId == asset.accountId && it.symbol == asset.symbol }.map { it.createdAt to it as Any } +
            state.receipts[asset.accountId]?.rows.orEmpty().filter { it.contract == asset.contract }.map { it.at to it as Any }).sortedByDescending { it.first }
        if (records.isNotEmpty() && !asset.isStaking) Column { Text(s["assetActivity"], style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); records.take(10).forEach { (_, r) -> if (r is TransferRecord) TransferRow(r, s, privacy, state.contact(r.chain, r.recipient)) { onTransfer(r) } else if (r is Receipt) ReceiptRow(r, state, s) { onReceipt(r) } } }
        if (asset.contract != null && !asset.isStaking) Advanced(s) { Text(s["contract"], style = MaterialTheme.typography.labelLarge); Text(asset.contract, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        if (!preview) TextButton(onClick = onHide, modifier = primaryButton) { Text(s[if (asset.hidden) "show" else "hide"]) }
    }
}
@Composable internal fun Advanced(s: Strings, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["advancedInfo"]); Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null) }; if (open) content() }
}
@Composable private fun PickAsset(mode: String, state: PortfolioState, s: Strings, onClose: () -> Unit, onPick: (Asset) -> Unit) {
    val own = state.accounts.filter { !it.watchOnly }.map { it.id }.toSet()
    val assets = state.assets.filter { a -> a.accountId in own && canTransfer(a) && (mode != "send" || !a.balanceKnown || a.quantity.signum() > 0) }.sortedByDescending { it.value }
    TransferWindow(s[if (mode == "send") "pickSend" else "pickReceive"], s, false, onClose) {
        if (mode == "receive") Text(s["pickReceiveHint"], color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (assets.isEmpty()) Text(s[if (mode == "send") "nothingToSend" else "accountEmpty"])
        Column { assets.forEach { a -> AssetRow(a, state, s) { onPick(a) } } }
    }
}

@Composable private fun TransferRow(r: TransferRecord, s: Strings, privacy: Boolean, contact: Contact?, onClick: () -> Unit) =
    ListRow(s["send"] + " " + r.symbol, listOfNotNull(contact?.name, s["short" + r.status.name], timestamp(r.createdAt)).joinToString(" · "), onClick, { Coin(r.symbol, r.chain) }, if (privacy) "••••" else "−" + groupDigits(r.amount), alert = r.status == TransferStatus.FAILED || r.status == TransferStatus.UNKNOWN)
@Composable private fun ReceiptRow(r: Receipt, state: PortfolioState, s: Strings, onClick: () -> Unit) {
    val account = state.accounts.find { it.id == r.accountId }?.name?.takeIf { state.accounts.count { a -> a.chain == r.chain } > 1 }
    ListRow(s["received"] + " " + tokenLabel(r.symbol, s), listOfNotNull(s["unverified"].takeIf { !r.verified }, r.chain.title.takeIf { r.contract != null }, unnamedContract(r.symbol, r.contract), account, receivedAt(r.at)).joinToString(" · "), onClick, { if (r.verified) Coin(r.symbol, r.chain) else UnknownCoin() }, if (state.preferences.privacy) "••••" else "+" + groupDigits(shortQuantity(BigDecimal(r.amount))), alert = !r.verified)
}
@Composable private fun Activity(state: PortfolioState, s: Strings, preview: Boolean, onPreview: () -> Unit, modifier: Modifier, kind: String, onKind: (String) -> Unit, chain: String?, onChain: (String?) -> Unit, onSources: () -> Unit, onReceipt: (Receipt) -> Unit, onOpen: (TransferRecord) -> Unit) {
    var unverified by rememberSaveable { mutableStateOf(false) }
    val sent = if (kind == "received") emptyList() else state.transfers.filter { chain == null || it.chain.name == chain }
    val accounts = state.accounts.filter { chain == null || it.chain.name == chain }
    val logs = accounts.mapNotNull { state.receipts[it.id] }
    val (working, idle) = accounts.partition { it.id in state.receiptWork }; val unchecked = idle.any { state.receipts[it.id] == null }
    val keyNeeded = logs.any { it.error == RECEIPT_KEY_NEEDED }; val failed = idle.filter { a -> state.receipts[a.id]?.error?.let { it != RECEIPT_KEY_NEEDED } == true }
    // Anything unknown, running or failed must never read as "nothing was received".
    val settled = kind == "sent" || !keyNeeded && failed.isEmpty() && working.isEmpty() && !unchecked
    val (known, unknown) = (if (kind == "sent") emptyList() else state.receivedBy(accounts)).partition { it.verified }
    val rows = (sent.map { it.createdAt to it as Any } + (if (unverified) known + unknown else known).map { it.at to it as Any }).sortedByDescending { it.first }.map { it.second }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        if (preview) item { DemoBanner(s, onPreview) }
        item { SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            val kinds = listOf("all" to "all", "received" to "received", "sent" to "sent")
            kinds.forEachIndexed { i, (id, label) -> SegmentedButton(selected = kind == id, onClick = { onKind(id) }, shape = SegmentedButtonDefaults.itemShape(i, kinds.size), modifier = Modifier.heightIn(min = 48.dp)) { Text(s[label]) } }
        } }
        item { ChainChips(chain, s, onChain) }
        if (kind != "sent") {
            if (keyNeeded) item { Surface(onClick = onSources, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Outlined.Key, null, tint = LocalLensColors.current.warning); Column { Text(s["receiptKeyNeeded"]); Text(s["receiptKeyOpen"], color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) } }
            } }
            if (failed.isNotEmpty()) item { Box(Modifier.padding(vertical = 8.dp)) { FailureNotice(s["receiptError"] + failed.chainTitles(), failed.mapNotNull { state.receipts[it.id]?.error }, s[if (failed.any { a -> state.receipts[a.id]?.let { it.at > 0 } == true }) "receiptRetry" else "newReceiptRetry"], s, state.preferences.privacy) } }
            val visibleWork = working.filter { receiptsAvailable(it.chain, state.preferences) }
            if (visibleWork.isNotEmpty()) item { LoadingLine(s["receiptLoading"] + visibleWork.chainTitles()) }
            if (unchecked) item { Text(s["receiptNotChecked"], Modifier.padding(vertical = 8.dp)) }
            logs.map { it.at }.filter { it > 0 }.minOrNull()?.let { at -> item { Text(s["receiptCheckedAt"] + receivedAt(at), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
        if (kind != "received") {
            val errors = sent.filter { it.status in unresolved }.mapNotNull { state.transferErrors[it.txid] }
            if (state.transferWork) item { LoadingLine(s["transferLoading"]) }
            else if (errors.isNotEmpty()) item { Box(Modifier.padding(vertical = 8.dp)) { FailureNotice(s["transferError"], errors, null, s, state.preferences.privacy) } }
        }
        if (rows.isEmpty() && settled) item { Text(s[if (kind == "received") "receiptEmpty" else "activityEmpty"], Modifier.padding(vertical = 24.dp)) }
        items(rows, key = { if (it is Receipt) it.id else (it as TransferRecord).txid }) { r -> if (r is Receipt) ReceiptRow(r, state, s) { onReceipt(r) } else if (r is TransferRecord) TransferRow(r, s, state.preferences.privacy, state.contact(r.chain, r.recipient)) { onOpen(r) } }
        if (unknown.isNotEmpty()) item { TextButton(onClick = { unverified = !unverified }, modifier = Modifier.heightIn(min = 48.dp)) { Text(s[if (unverified) "unverifiedHide" else "unverifiedShow"].format(unknown.size)) } }
        if (kind != "sent" && logs.any { it.more }) item { Text(s["receiptMore"], Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { Text(s[if (kind == "received") "receiptHint" else if (kind == "sent") "sentHint" else "activityHint"], Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
@Composable private fun ReceiptDetail(r: Receipt, state: PortfolioState, s: Strings, preview: Boolean, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current; val uri = LocalUriHandler.current; var copied by remember { mutableStateOf(false) }
    TransferWindow(s["received"] + " " + tokenLabel(r.symbol, s), s, false, onClose) {
        Column { FitText(if (state.preferences.privacy) "••••" else "+${groupDigits(r.amount)} ${tokenLabel(r.symbol, s)}", style = MaterialTheme.typography.headlineSmall); Text(s["shortCONFIRMED"], color = LocalLensColors.current.success) }
        if (preview) Notice(s["demoNotice"], Icons.Outlined.Info)
        if (!r.verified) Notice(s["unverifiedHint"], Icons.Outlined.WarningAmber)
        Column { DetailLine(s["receivedAt"], receivedAt(r.at)); DetailLine(s["network"], r.chain.title); DetailLine(s["accounts"], state.accounts.find { it.id == r.accountId }?.name.orEmpty()) }
        Text(s["sender"], style = MaterialTheme.typography.labelLarge)
        if (r.sender == null) Text(s["senderUnknown"]) else {
            state.accounts.find { it.chain == r.chain && it.address == r.sender }?.let { Text(s["senderOwn"] + it.name) }
            state.contact(r.chain, r.sender)?.let { Text(s["bookIs"].format(it.name)) }
            Text(r.sender, fontFamily = FontFamily.Monospace)
            // Look-alike addresses are planted in histories so that people copy them.
            Text(s["senderWarning"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        r.contract?.let { Advanced(s) { Text(s["contract"], style = MaterialTheme.typography.labelLarge); Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } }
        Text(s["txId"], style = MaterialTheme.typography.labelLarge); Text(r.txid, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        if (!preview) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(r.txid)); copied = true }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s[if (copied) "copied" else "copyTxid"]) }
            OutlinedButton(onClick = { runCatching { uri.openUri(explorerUrl(r.chain, r.txid)) } }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["openExplorer"]) }
        }
    }
}
@Composable private fun TransferDetail(r: TransferRecord, s: Strings, privacy: Boolean, preview: Boolean, working: Boolean, onUnlock: (String) -> Unit, contact: Contact?, onSave: () -> Unit, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current; val uri = LocalUriHandler.current; var copied by remember { mutableStateOf(false) }; var unlocking by remember { mutableStateOf(false) }
    val ready = r.canUnlock(System.currentTimeMillis())
    if (unlocking) AlertDialog(onDismissRequest = { unlocking = false }, title = { Text(s["unlockTitle"]) }, text = { Text(s["unlockBody"]) },
        confirmButton = { TextButton(onClick = { unlocking = false; onUnlock(r.txid) }) { Text(s["unlockConfirm"]) } }, dismissButton = { TextButton(onClick = { unlocking = false }) { Text(s["cancel"]) } })
    TransferWindow(s["send"] + " " + r.symbol, s, false, onClose) {
        Column { FitText(if (privacy) "••••" else "−${groupDigits(r.amount)} ${r.symbol}", style = MaterialTheme.typography.headlineSmall); Text(s["tx" + r.status.name], color = when (r.status) { TransferStatus.FAILED -> MaterialTheme.colorScheme.error; TransferStatus.CONFIRMED -> LocalLensColors.current.success; TransferStatus.EXPIRED, TransferStatus.RELEASED -> MaterialTheme.colorScheme.onSurfaceVariant; else -> LocalLensColors.current.warning }) }
        if (preview) Notice(s["demoNotice"], Icons.Outlined.Info)
        when {
            ready -> Notice(s["unlockReady"], Icons.Outlined.HourglassTop)
            r.status in unresolved -> Notice(s.sentences(s["doNotResend"], s["unlockLater"].takeIf { r.needsUser }), Icons.Outlined.HourglassTop)
            r.status == TransferStatus.EXPIRED -> Notice(s["expiredBody"], Icons.Outlined.Info)
            r.status == TransferStatus.RELEASED -> Notice(s[if (r.nonce == null) "releasedRisk" else "releasedBody"], Icons.Outlined.Info)
        }
        if (ready && !preview) OutlinedButton(onClick = { unlocking = true }, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(s[if (working) "unlockChecking" else "unlockAccount"]) }
        r.error?.let { Text(s.explain(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Column { DetailLine(s["sentAt"], timestamp(r.createdAt)); DetailLine(s["network"], r.chain.title) }
        Text(s["recipient"], style = MaterialTheme.typography.labelLarge); contact?.let { Text(it.name, style = MaterialTheme.typography.titleMedium) }; Text(r.recipient, fontFamily = FontFamily.Monospace)
        if (contact == null && !preview) TextButton(onClick = onSave, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["bookSave"]) }
        Text(s["txId"], style = MaterialTheme.typography.labelLarge); Text(r.txid, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        if (!preview) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(r.txid)); copied = true }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s[if (copied) "copied" else "copyTxid"]) }
            OutlinedButton(onClick = { runCatching { uri.openUri(explorerUrl(r)) } }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["openExplorer"]) }
        }
    }
}
internal fun explorerUrl(r: TransferRecord) = explorerUrl(r.chain, r.txid)
internal fun explorerUrl(chain: Chain, txid: String) = when (chain) { Chain.BTC -> "https://mempool.space/tx/"; Chain.ETH -> "https://etherscan.io/tx/"; Chain.TRON -> "https://tronscan.org/#/transaction/"; Chain.ADA -> "https://cardanoscan.io/transaction/" } + txid

@Composable private fun Accounts(state: PortfolioState, s: Strings, preview: Boolean, onPreview: () -> Unit, modifier: Modifier, onAdd: () -> Unit, onOpen: (Account) -> Unit) {
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        if (preview) item { DemoBanner(s, onPreview) }
        if (state.accounts.isEmpty()) item { EmptyAccounts(s) }
        items(state.accounts, key = { it.id }) { a ->
            val snap = state.snapshots[a.id]; val reading = state.readingBalance(a.id); val problem = !reading && (snap?.error != null || snap?.warning != null)
            val privacy = state.preferences.privacy; val value = state.accountValue(a.id); val missing = state.missingBalance(a.id, s)
            val coins = nativeAsset(a, state).takeIf { it.balanceKnown }?.let { groupDigits(shortQuantity(it.quantity)) + " " + it.symbol }
            val amounts = if (privacy) listOf("••••", "••••") else accountAmounts(a, value, coins, missing, state).ifEmpty { listOf(missing) }
            val at = snap?.at?.takeIf { it > 0 }?.let { s["balanceAt"] + " " + timestamp(it) }
            val status = (if (reading) listOf(s["balanceLoading"]) else if (problem) listOf(s["accountPartial"], at) else listOf(at ?: missing)).filter { it != amounts.first() }
            ListRow(a.name, (listOf(a.chain.title, watchLabel(a, state, s)) + status + listOf(s["acctPartial"].takeIf { value.total != null && value.partial }, s["rateOld"].takeIf { value.total != null && state.rateOld && !privacy }, s["tokensLoadingShort"].takeIf { state.balanceWork[a.id] == BalanceStage.TOKENS })).filterNotNull().joinToString(" · "),
                { onOpen(a) }, { Coin(a.chain.symbol, a.chain) }, amounts.first(), amounts.getOrNull(1), alert = problem)
        }
        item { Button(onClick = onAdd, modifier = Modifier.padding(vertical = 20.dp).then(primaryButton)) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text(s["addAccount"]) } }
    }
}
private fun nativeAsset(a: Account, state: PortfolioState) = state.snapshots[a.id]?.assets?.find { it.contract == null } ?: nativePlaceholder(a)
/** The estimate first, then the chain's own coin, so an account holding only USDT does not look empty. Nothing at all while neither is known. */
private fun accountAmounts(a: Account, value: AccountValue, coins: String?, missing: String, state: PortfolioState) =
    if (value.total == null) listOfNotNull(coins) else listOf(inCurrency(value.total, state), coins ?: "${a.chain.symbol} · $missing")
/** The chain's own coin always, then the most valuable assets with a price. The asset page has the rest. */
@Composable private fun AccountAssets(a: Account, state: PortfolioState, s: Strings) {
    val privacy = state.preferences.privacy; val native = nativeAsset(a, state); val all = state.snapshots[a.id]?.assets.orEmpty()
    val others = all.filter { it.contract != null && !it.hidden && isVisible(it, state.preferences) && (it.isStaking || assetValue(it, state) != null) }.sortedByDescending { it.value }.take(4)
    // One row and one sentence in private mode, whatever the account holds, so the number of tokens stays private.
    val listed = if (privacy) listOf(native) else (others + native).sortedByDescending { it.value }
    Column {
        listed.forEach { asset ->
            val amount = if (!asset.balanceKnown) "—" else groupDigits(shortQuantity(asset.quantity)) + " " + tokenLabel(asset.symbol, s); val value = assetValue(asset, state)
            ListRow(tokenLabel(asset.symbol, s) + stakingLabel(asset, s), (unnamedContract(asset.symbol, asset.contract) ?: asset.name) + if (asset.balanceKnown || privacy) "" else " · " + state.missingBalance(a.id, s), null, { Coin(asset.symbol, asset.chain) }, if (privacy) "••••" else value ?: amount, if (privacy) "••••" else amount.takeIf { value != null })
        }
        if (privacy || state.balanceWork[a.id] == BalanceStage.TOKENS || all.any { it !in listed }) Text(s["acctMore"], Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun AccountScreen(a: Account, state: PortfolioState, s: Strings, preview: Boolean, onClose: () -> Unit, onReceive: () -> Unit, onRename: (String) -> Unit, onRemove: () -> Unit) {
    val clipboard = LocalClipboardManager.current; var copied by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }; var removing by remember { mutableStateOf(false) }; val snap = state.snapshots[a.id]
    val privacy = state.preferences.privacy; val value = state.accountValue(a.id); val missing = state.missingBalance(a.id, s)
    val coins = nativeAsset(a, state).takeIf { it.balanceKnown }?.let { quantity(it.quantity) + " " + it.symbol }
    TransferWindow(a.name, s, false, onClose) {
        if (preview) Notice(s["demoNotice"], Icons.Outlined.Info)
        Text(listOfNotNull(a.chain.title, watchLabel(a, state, s)).joinToString(" · "), color = MaterialTheme.colorScheme.primary)
        Text(a.address, fontFamily = FontFamily.Monospace)
        // Three lines of a fixed height: whatever they say, the buttons below stay where the finger expects them.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val amounts = if (privacy) listOf("••••", "••••") else accountAmounts(a, value, coins, missing, state)
            val kind = s[when { value.total == null -> "balanceAt"; value.partial -> "acctPartial"; else -> "acctValue" }] + if (value.total != null && state.rateOld && !privacy) " · " + s["rateOld"] else ""
            FitText(if (value.total == null && coins == null) missing else if (state.readingBalance(a.id)) kind + " · " + s["balanceLoading"] else kind, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, singleLine = true)
            FitText(amounts.getOrElse(0) { "" }, style = MaterialTheme.typography.headlineSmall, singleLine = true)
            FitText(amounts.getOrElse(1) { "" }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, singleLine = true)
            if (a.watchOnly && (a.chain == Chain.BTC || a.chain == Chain.ADA)) Text(s["watchPartial"], Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!preview) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onReceive, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["receive"]) }
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(a.address)); copied = true }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s[if (copied) "copied" else "copy"]) }
        }
        DetailLine(s["balanceTime"], timestamp(snap?.at))
        if (!preview) {
            if (!a.watchOnly) Advanced(s) { Text(s["path"] + " · m/" + a.path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { renaming = true }, modifier = primaryButton) { Text(s["rename"]) }
            TextButton(onClick = { removing = true }, enabled = !state.busy, modifier = primaryButton) { Text(s["remove"], color = MaterialTheme.colorScheme.error) }
        }
        // Changes height while reading, so it stays below: above, it would move "remove" under a finger aiming at "rename".
        AccountProblems(a, state, s)
        AccountAssets(a, state, s)
    }
    if (renaming) { var name by remember { mutableStateOf(a.name) }
        AlertDialog(onDismissRequest = { renaming = false }, title = { Text(s["rename"]) }, text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onRename(name); renaming = false }, enabled = name.isNotBlank()) { Text(s["watchlistDone"]) } }, dismissButton = { TextButton(onClick = { renaming = false }) { Text(s["cancel"]) } }) }
    if (removing) AlertDialog(onDismissRequest = { removing = false }, title = { Text(s["remove"]) }, text = { Text(a.name + "\n\n" + s["removeBody"]) },
        confirmButton = { TextButton(onClick = { removing = false; onRemove() }) { Text(s["remove"], color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onClick = { removing = false }) { Text(s["cancel"]) } })
}

@Composable private fun ConnectionPanel(state: PortfolioState, devices: List<NearbyLedger>, connection: String?, s: Strings, onUsb: () -> Unit, onScan: () -> Unit, onBle: (String) -> Unit, onDisconnect: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(s["connection"], style = MaterialTheme.typography.headlineSmall)
        Text(s["connectHint"], color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (connection == null) {
            Button(onClick = onUsb, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Outlined.Usb, null); Spacer(Modifier.width(8.dp)); Text(s["usb"]) }
            OutlinedButton(onClick = onScan, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Outlined.Bluetooth, null); Spacer(Modifier.width(8.dp)); Text(s["ble"]) }
            devices.forEach { device -> OutlinedButton(onClick = { onBle(device.address) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text(device.name + " · " + device.address.takeLast(5)) } }
        } else {
            Notice(connection, Icons.Outlined.Link)
            TextButton(onClick = onDisconnect, enabled = !state.busy) { Text(s["disconnect"]) }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Spacer(Modifier.height(24.dp))
    }
}

@Composable private fun Settings(page: String?, onPage: (String) -> Unit, p: Preferences, s: Strings, onChange: (Preferences) -> Unit, modifier: Modifier, sources: SourceReport, onCheckSources: () -> Unit, book: @Composable () -> Unit, alerts: @Composable () -> Unit) {
    if (page == null) { LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        items(listOf("Book", "Security", "Alerts", "Display", "Data", "Advanced")) { k -> ListRow(s["set$k"], s["set${k}Hint"], { onPage(k) }) }
        item { Column(Modifier.padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(s["security"], color = MaterialTheme.colorScheme.onSurfaceVariant); Text("Ledger Lens · v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium) } }
    }; return }
    var key by remember(p.blockfrostKey) { mutableStateOf(p.blockfrostKey) }
    var ethKey by remember(p.alchemyKey) { mutableStateOf(p.alchemyKey) }
    var tronKey by remember(p.tronGridKey) { mutableStateOf(p.tronGridKey) }
    val uri = LocalUriHandler.current
    var gap by remember(p.scanGap) { mutableStateOf(p.scanGap.toString()) }; var max by remember(p.scanMax) { mutableStateOf(p.scanMax.toString()) }
    LazyColumn(modifier.imePadding(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) { when (page) {
        "Security" -> { item {
            Section(s["lockSection"]) {
                val secure = (LocalContext.current.getSystemService(android.app.KeyguardManager::class.java))?.isDeviceSecure == true
                SwitchRow(s["lockEnable"], s[if (secure) "lockHint" else "lockUnavailable"], p.appLock) { onChange(p.copy(appLock = it)) }
                if (p.appLock) {
                    Text(s["lockGrace"], style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LOCK_GRACE_MINUTES.forEach { m -> FilterChip(selected = p.lockGraceMinutes == m, onClick = { onChange(p.copy(lockGraceMinutes = m)) }, label = { Text(if (m == 0) s["lockNow"] else "$m " + s["minutes"]) }) } }
                }
            }
        }
        item { Section(s["security"]) { Text(s["securityHint"], color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
        "Alerts" -> item { alerts() }
        "Book" -> item { book() }
        "Display" -> { item {
            Section(s["currency"]) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("USDT" to "USDT", "TWD" to s["twd"]).forEach { (code, label) -> FilterChip(selected = p.currency == code, onClick = { onChange(p.copy(currency = code)) }, label = { Text(label) }) } }
                Text(s["currencyHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwitchRow(s["watchCount"], s["watchCountHint"], p.countWatched) { onChange(p.copy(countWatched = it)) }
            }
        }
        item {
            Section(s["appearance"]) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("zh-TW" to "繁體中文", "zh-CN" to "简体中文", "en" to "English").forEach { (code, label) -> FilterChip(selected = p.language == code, onClick = { onChange(p.copy(language = code)) }, label = { Text(label) }) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("system", "light", "dark").forEach { mode -> FilterChip(selected = p.theme == mode, onClick = { onChange(p.copy(theme = mode)) }, label = { Text(s[mode]) }) } }
                Text(s["moveColors"], style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(true, false).forEach { redUp -> FilterChip(selected = p.redUp == redUp, onClick = { onChange(p.copy(redUp = redUp)) }, label = { Text(s[if (redUp) "redUp" else "greenUp"]) }) } }
            }
        }
        item {
            Section(s["visibility"]) {
                SwitchRow(s["zeroBalance"], s["zeroBalanceHint"], p.hideZeroBalance) { onChange(p.copy(hideZeroBalance = it)) }
                SwitchRow(s["zeroValue"], s["zeroValueHint"], p.hideZeroValue) { onChange(p.copy(hideZeroValue = it)) }
                SwitchRow(s["revealHidden"], "", p.revealHidden) { onChange(p.copy(revealHidden = it)) }
                Text(s["totalHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }
        "Data" -> item {
            Section(s["data"]) {
                Text(s["dataHint"], style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = key, onValueChange = { key = it.trim() }, label = { Text(s["cardanoKey"]) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(s["cardanoKeyHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(s["cardanoSync"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(s["keyHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = ethKey, onValueChange = { ethKey = it.trim() }, label = { Text(s["ethKey"]) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(s["ethKeyHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = tronKey, onValueChange = { tronKey = it.trim() }, label = { Text(s["tronKey"]) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(s["tronKeyHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { uri.openUri("https://www.trongrid.io/") }) { Icon(Icons.Outlined.OpenInNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(s["createTronKey"]) }
                Button(onClick = { onChange(p.copy(blockfrostKey = key, alchemyKey = ethKey, tronGridKey = tronKey)) }) { Text(s["save"]) }
                OutlinedButton(onClick = { onChange(p.copy(blockfrostKey = key, alchemyKey = ethKey, tronGridKey = tronKey)); onCheckSources() }, enabled = !sources.running, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(s[if (sources.running) "sourceTesting" else "sourceTest"]) }
                SourcePanel(sources, s)
            }
        }
        else -> item {
            Section(s["scan"]) {
                Text(s["scanHint"], style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val valid = gap.toIntOrNull()?.let { it in 5..100 } == true && max.toIntOrNull()?.let { it in 20..1000 && it >= (gap.toIntOrNull() ?: 1001) } == true
                OutlinedTextField(value = gap, onValueChange = { gap = it.take(3) }, label = { Text(s["gap"]) }, supportingText = { Text("5–100") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = max, onValueChange = { max = it.take(4) }, label = { Text(s["max"]) }, supportingText = { Text("20–1000") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Button(onClick = { onChange(p.copy(scanGap = gap.toInt(), scanMax = max.toInt())) }, enabled = valid) { Text(s["save"]) }
            }
        }
    } }
}

@Composable fun PriceAlertSettingsPanel(status: PriceAlertStatus, s: Strings, onChange: (PriceAlertSettings) -> Unit, onTest: () -> Unit, onSystemSettings: () -> Unit, health: BackgroundHealth = BackgroundHealth(), onBattery: () -> Unit = {}, onOptimization: () -> Unit = {}, onBackgroundTest: () -> Unit = {}) {
    val settings = status.settings
    Section(s["priceAlerts"]) {
        SwitchRow(s["alertEnable"], s["alertScope"], settings.enabled) { onChange(settings.copy(enabled = it)) }
        Text(s["alertThreshold"], style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(3, 5).forEach { percent ->
            FilterChip(selected = settings.thresholdPercent == percent, onClick = { onChange(settings.copy(thresholdPercent = percent)) }, modifier = Modifier.heightIn(min = 48.dp), label = { Text("±$percent%") })
        } }
        SwitchRow(s["alertBackground"], s["alertBackgroundHint"], settings.background) { onChange(settings.copy(background = it)) }
        Text(s["alertRule"], color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text(s["alertLastCheck"] + " · " + timestamp(status.lastCheckedAt), style = MaterialTheme.typography.bodySmall)
        if (settings.enabled && settings.background) {
            HorizontalDivider()
            Text(s["backgroundHealth"], style = MaterialTheme.typography.titleSmall)
            Text(s[health.workState], style = MaterialTheme.typography.bodyMedium)
            Text(s["backgroundLastAttempt"] + " · " + timestamp(status.lastBackgroundAttemptAt), style = MaterialTheme.typography.bodySmall)
            Text(s["backgroundLastSuccess"] + " · " + timestamp(status.lastBackgroundCheckAt), style = MaterialTheme.typography.bodySmall)
            Text(s["backgroundResult" + (status.backgroundResult?.name ?: "NONE")], style = MaterialTheme.typography.bodySmall)
            status.backgroundError?.let { Text(s.explain(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            health.batteryOptimized?.let { Text(s[if (it) "backgroundOptimized" else "backgroundUnrestricted"], style = MaterialTheme.typography.bodySmall) }
            if (health.restricted) Text(s["backgroundRestricted"], color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Text(s["backgroundBatteryHelp"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onBattery, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["backgroundAppSettings"]) }
            TextButton(onClick = onOptimization, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["backgroundBatterySettings"]) }
            OutlinedButton(onClick = onBackgroundTest, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(s["backgroundTest"]) }
            Text(s["backgroundTestHint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(s["backgroundTestLast"] + " · " + timestamp(status.lastBackgroundTestAt), style = MaterialTheme.typography.bodySmall)
            status.backgroundTestError?.let { Text(s.explain(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        status.error?.let { Text(s.explain(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        OutlinedButton(onClick = onTest, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Outlined.NotificationsActive, null); Spacer(Modifier.width(8.dp)); Text(s["alertTest"]) }
        Text(s["alertTestHint"], color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onSystemSettings, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["alertSystemSettings"]) }
    }
}

@Composable internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary); content() }
}
@Composable internal fun SwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) { Text(title); if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked, onChange, modifier = Modifier.semantics { contentDescription = title })
    }
}
@Composable private fun KeyValue(key: String, value: String) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(key, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, fontFamily = FontFamily.Monospace) } }
@Composable internal fun Notice(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) { Row(Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(icon, null, Modifier.size(20.dp)); Text(text, style = MaterialTheme.typography.bodyMedium) } }
}
@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun PortfolioPreview() {
    LensTheme("dark") { Home(demoState(), Strings("zh-TW"), true, Modifier.fillMaxWidth(), {}, {}, {}, {}, {}, {}, {}) }
}
