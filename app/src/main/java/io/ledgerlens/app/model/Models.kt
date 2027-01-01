package io.ledgerlens.app.model

import java.math.BigDecimal

enum class Chain(val symbol: String, val title: String, val coinType: Int, val decimals: Int) {
    BTC("BTC", "Bitcoin", 0, 8), ETH("ETH", "Ethereum", 60, 18), TRON("TRX", "TRON", 195, 6), ADA("ADA", "Cardano", 1815, 6);
    fun path(index: Int) = when (this) {
        BTC -> "84'/0'/$index'"
        ADA -> "1852'/1815'/$index'"
        else -> "44'/$coinType'/$index'/0/0"
    }
}
/** [includedIn] is the imported account whose balance query already read this watched address. */
data class Account(val id: String, val name: String, val chain: Chain, val path: String, val publicKey: String, val address: String, val importedAt: Long = System.currentTimeMillis(), val receiveIndex: Int = 0, val watchOnly: Boolean = false, val includedIn: String? = null)
enum class QuoteState { LIVE, MISSING, STALE }
data class Quote(val price: BigDecimal, val state: QuoteState, val at: Long)
data class SpotMarket(val tradable: Boolean, val checkedAt: Long)
data class Asset(
    val id: String, val accountId: String, val chain: Chain, val symbol: String, val name: String,
    val quantity: BigDecimal, val contract: String? = null, val decimals: Int = 0,
    val quote: Quote? = null, val hidden: Boolean = false, val balanceKnown: Boolean = true
) {
    val value: BigDecimal get() = quantity.multiply(quote?.price ?: BigDecimal.ZERO)
}
data class Preferences(val language: String = "zh-TW", val theme: String = "system", val hideZeroBalance: Boolean = false, val hideZeroValue: Boolean = false, val revealHidden: Boolean = false, val privacy: Boolean = false, val scanGap: Int = 20, val scanMax: Int = 200, val blockfrostKey: String = "", val alchemyKey: String = "", val tronGridKey: String = "",
    val currency: String = "USDT", val countWatched: Boolean = false, val appLock: Boolean = true, val lockGraceMinutes: Int = 5,
    /** Taiwan and mainland China mark gains in red; most other markets use green. */
    val redUp: Boolean = true)
data class TokenMeta(val symbol: String, val name: String, val decimals: Int)
/** Kept in the saved [AccountSnapshot.minor], so a list cut short by closing the app is still known to be incomplete. */
const val TOKENS_UNREAD = "Other tokens not read yet"
private val brokenContracts = setOf("Zero length BigInteger", "TRON token metadata call failed", "Integer overflow in token metadata", "TRC-10 metadata unavailable", "Failed requirement.")
/** Only for lines of [AccountSnapshot.minor]: the contract itself lacks data, so asking again gives the same answer. */
fun isBrokenContract(reason: String) = reason in brokenContracts
/** [minor] marks a gap limited to tokens without a price: totals stay valid, but old rows must be retained.
 * [unread] names the tokens still missing from a list that is otherwise complete; null means the gaps are unknown.
 * [covered] holds every address this balance speaks for, null for a single address. Neither is saved. */
data class AccountSnapshot(val assets: List<Asset>, val error: String? = null, val at: Long = System.currentTimeMillis(), val scanLimited: Boolean = false, val warning: String? = null, val complete: Boolean = true, val lastAttemptAt: Long = 0, val highestUsedReceiveIndex: Int = -1, val minor: String? = null, val unread: Set<String>? = null, val covered: Set<String>? = null) {
    val tokensUnread get() = minor?.endsWith(TOKENS_UNREAD) == true
}
/** MAIN reads balances and token amounts, TOKENS the names of the remaining tokens. */
enum class BalanceStage { MAIN, TOKENS }
data class PortfolioState(val accounts: List<Account> = emptyList(), val snapshots: Map<String, AccountSnapshot> = emptyMap(), val preferences: Preferences = Preferences(), val busy: Boolean = false, val message: String? = null, val priceError: String? = null, val updatedAt: Long? = null, val spotMarkets: Map<String, SpotMarket> = emptyMap(), val priceBusy: Boolean = false, val transfers: List<TransferRecord> = emptyList(),
    val watchlist: Set<WatchCoin> = emptySet(), val watchQuotes: Map<WatchCoin, Quote> = emptyMap(),
    val watchPriceError: String? = null, val twdRate: Quote? = null, val tokenMeta: Map<String, TokenMeta> = emptyMap(),
    val receipts: Map<String, ReceiptLog> = emptyMap(), val dayOpens: Map<String, DayOpen> = emptyMap(),
    /** Accounts being queried right now. Nothing from here on is saved, so nothing looks busy after a restart. */
    val balanceWork: Map<String, BalanceStage> = emptyMap(), val receiptWork: Set<String> = emptySet(),
    /** A status query the user asked for, and why it failed by transaction ID. Automatic queries stay silent. */
    val transferWork: Boolean = false, val transferErrors: Map<String, String> = emptyMap(),
    /** Accounts whose balance job the app started by itself. Sending does not wait for these, it ends them. */
    val yielding: Set<String> = emptySet(),
    /** Saved, unlike the rows above. */
    val contacts: List<Contact> = emptyList()
) {
    /** Sending waits for every balance job that was asked for, including token names. */
    val sendLocked get() = busy || balanceWork.keys.any { it !in yielding }
    /** A new account counts from the moment it is listed: the app asks for its first balance by itself, at the latest when it is opened again. */
    fun readingBalance(accountId: String) = balanceWork[accountId] == BalanceStage.MAIN || snapshots[accountId].let { it == null || it.at == 0L && it.lastAttemptAt == 0L && it.error == null }
    val assets get() = accounts.flatMap { snapshots[it.id]?.assets.orEmpty() }
    /** Watched addresses may belong to someone else, so they only count toward totals when the user opts in. */
    val countedAccounts get() = accounts.filter { !it.watchOnly || preferences.countWatched && holder(it) == null }
    /** The imported account that already contains this watched address. */
    fun holder(a: Account) = a.includedIn?.let { id -> accounts.find { it.id == id } }
    val countedAssets get() = countedAccounts.flatMap { snapshots[it.id]?.assets.orEmpty() }
    val total get() = countedAssets.fold(BigDecimal.ZERO) { sum, a -> sum + a.value }
    val visible get() = assets.filter { isVisible(it, preferences) }
    val hasKnownHoldings get() = assets.any { it.balanceKnown }
    val hasKnownValuation get() = countedAssets.any { it.balanceKnown && it.quote != null }
    val valuationComplete get() = countedAccounts.all { snapshots[it.id]?.let { s -> (s.complete || s.minor != null) && s.error == null && !s.scanLimited && s.warning == null } == true } && countedAssets.all { it.balanceKnown && it.quote != null && it.quote.state != QuoteState.STALE }
    /** Amounts are shown in TWD with a rate that could not be renewed, or has not been since the app was opened. */
    val rateOld get() = preferences.currency == "TWD" && twdRate != null && twdRate.state != QuoteState.LIVE
    /** Balances the history chart has to leave out. */
    val unknownBalances get() = countedAssets.count { !it.balanceKnown }
    /** Names on saved rows count too: earlier versions remembered fewer names than some accounts have tokens. */
    fun knownTokens(): Map<String, TokenMeta> = assets.filter { it.chain == Chain.TRON && it.contract != null && !it.isStaking }.associate { it.contract!! to TokenMeta(it.symbol, it.name, it.decimals) } + tokenMeta
}
fun isVisible(a: Asset, p: Preferences): Boolean = (p.revealHidden || !a.hidden) && (!p.hideZeroBalance || !a.balanceKnown || a.quantity.signum() != 0) && (!p.hideZeroValue || !a.balanceKnown || a.quote == null || a.quote.state == QuoteState.STALE || a.value.signum() != 0)
fun nativePlaceholder(a: Account) = Asset("${a.id}:native", a.id, a.chain, a.chain.symbol, a.chain.title, BigDecimal.ZERO, decimals = a.chain.decimals, balanceKnown = false)

/** Absent assets become zero only after a complete discovery, or when the gaps are known and they are not one of them. Past the scan limit they are unknown. */
fun mergeSnapshot(fresh: AccountSnapshot, old: AccountSnapshot?): AccountSnapshot {
    val before = old?.assets.orEmpty().associateBy { it.id }
    // A zero token is only worth a row when it replaces a holding that was there before.
    val current = fresh.assets.filter { a -> a.contract == null || a.quantity.signum() != 0 || a.id in before }.map { a ->
        val previous = before[a.id]
        a.copy(hidden = previous?.hidden ?: false, quote = previous?.quote?.copy(state = QuoteState.STALE))
    }
    val listed = current.map { it.id }.toSet()
    val missing = before.values.filter { it.id !in listed }.map {
        val row = it.copy(quote = it.quote?.copy(state = QuoteState.STALE)); val listed = fresh.unread != null && it.contract != null && it.contract !in fresh.unread
        // On none of the addresses that were read. If there are more, neither the old amount nor zero would be true.
        if (fresh.complete || listed) row.copy(quantity = BigDecimal.ZERO, balanceKnown = fresh.complete || !fresh.scanLimited || it.isStaking) else row
    }
    return fresh.copy(assets = current + missing)
}
fun rawAmount(raw: String, decimals: Int): BigDecimal {
    require(decimals in 0..255)
    return BigDecimal(raw).movePointLeft(decimals)
}
