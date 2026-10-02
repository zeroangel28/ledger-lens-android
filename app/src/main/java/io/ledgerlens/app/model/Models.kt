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
data class Account(val id: String, val name: String, val chain: Chain, val path: String, val publicKey: String, val address: String, val importedAt: Long = System.currentTimeMillis())
enum class QuoteState { LIVE, MISSING, STALE }
data class Quote(val price: BigDecimal, val state: QuoteState, val at: Long)
data class Asset(
    val id: String, val accountId: String, val chain: Chain, val symbol: String, val name: String,
    val quantity: BigDecimal, val contract: String? = null, val decimals: Int = 0,
    val quote: Quote? = null, val hidden: Boolean = false
) {
    val value: BigDecimal get() = quantity.multiply(quote?.price ?: BigDecimal.ZERO)
}
data class Preferences(val language: String = "zh-TW", val theme: String = "system", val hideZeroBalance: Boolean = false, val hideZeroValue: Boolean = false, val revealHidden: Boolean = false, val privacy: Boolean = false, val scanGap: Int = 20, val scanMax: Int = 200, val blockfrostKey: String = "", val alchemyKey: String = "")
data class AccountSnapshot(val assets: List<Asset>, val error: String? = null, val at: Long = System.currentTimeMillis(), val scanLimited: Boolean = false)
data class PortfolioState(val accounts: List<Account> = emptyList(), val snapshots: Map<String, AccountSnapshot> = emptyMap(), val preferences: Preferences = Preferences(), val busy: Boolean = false, val message: String? = null, val priceError: String? = null, val updatedAt: Long? = null) {
    val assets get() = accounts.flatMap { snapshots[it.id]?.assets.orEmpty() }
    val total get() = assets.fold(BigDecimal.ZERO) { sum, a -> sum + a.value }
    val visible get() = assets.filter { isVisible(it, preferences) }
}
fun isVisible(a: Asset, p: Preferences): Boolean = (p.revealHidden || !a.hidden) && (!p.hideZeroBalance || a.quantity.signum() != 0) && (!p.hideZeroValue || a.value.signum() != 0)
fun rawAmount(raw: String, decimals: Int): BigDecimal {
    require(decimals in 0..255)
    return BigDecimal(raw).movePointLeft(decimals)
}
