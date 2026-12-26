package io.ledgerlens.app.model

import io.ledgerlens.app.data.PriceMapping
import java.math.BigDecimal
import java.math.RoundingMode

/** Price 24 hours before [at]. Kept in memory only, so an old reference never meets a new price after a restart. */
data class DayOpen(val price: BigDecimal, val at: Long)
data class DayChange(val amount: BigDecimal, val percent: BigDecimal)
data class AllocationSlice(val symbol: String, val value: BigDecimal, val percent: BigDecimal)

const val DAY_OPEN_REFRESH_MS = 300_000L
private const val DAY_OPEN_MAX_GAP_MS = 900_000L
private val hundred = BigDecimal(100)
private fun percent(part: BigDecimal, whole: BigDecimal) = part.multiply(hundred).divide(whole, 2, RoundingMode.HALF_UP)

private fun openPrice(asset: Asset, opens: Map<String, DayOpen>): BigDecimal? {
    val quote = asset.quote?.takeIf { it.state == QuoteState.LIVE && it.price.signum() > 0 } ?: return null
    val symbol = PriceMapping.symbol(asset) ?: return null
    // USDT is the unit everything is priced in, so it cannot move against itself.
    if (symbol == "USDT") return quote.price
    return opens[symbol]?.takeIf { quote.at - it.at in -DAY_OPEN_MAX_GAP_MS..DAY_OPEN_MAX_GAP_MS }?.price
}
/** Null means unknown and must not be shown as 0%. */
fun priceDayChange(asset: Asset, opens: Map<String, DayOpen>): BigDecimal? {
    if (PriceMapping.symbol(asset) == "USDT") return null
    val open = openPrice(asset, opens) ?: return null
    return percent(asset.quote!!.price - open, open)
}
/** Today's holdings at both prices: deposits and withdrawals never look like gains. One missing price makes the sum unknown. */
fun portfolioDayChange(state: PortfolioState): DayChange? {
    var before = BigDecimal.ZERO; var now = BigDecimal.ZERO
    for (asset in state.countedAssets) {
        if (asset.quantity.signum() == 0) continue
        val quote = asset.quote ?: return null
        if (quote.state == QuoteState.MISSING) continue
        before += asset.quantity * (openPrice(asset, state.dayOpens) ?: return null); now += asset.value
    }
    if (before.signum() <= 0) return null
    return DayChange(now - before, percent(now - before, before))
}
/** The same coin on different chains or in staking is one slice. Assets without a price are left out, as in the total. */
fun allocation(state: PortfolioState): List<AllocationSlice> {
    val values = state.countedAssets.filter { it.value.signum() > 0 }.groupBy { PriceMapping.symbol(it) ?: it.symbol }.mapValues { (_, rows) -> rows.fold(BigDecimal.ZERO) { sum, a -> sum + a.value } }
    val total = values.values.fold(BigDecimal.ZERO, BigDecimal::add)
    return values.map { (symbol, value) -> AllocationSlice(symbol, value, percent(value, total)) }.sortedWith(compareByDescending<AllocationSlice> { it.value }.thenBy { it.symbol })
}
