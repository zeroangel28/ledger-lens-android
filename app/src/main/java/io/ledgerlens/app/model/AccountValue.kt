package io.ledgerlens.app.model

import java.math.BigDecimal

/** [total] is null when nothing in the account has both a known balance and a price: that is unknown, not zero. */
data class AccountValue(val total: BigDecimal?, val partial: Boolean)

/** Follows the rules of the wallet total as if this were the only account, so hidden and staked assets count too. */
fun PortfolioState.accountValue(id: String): AccountValue {
    val only = copy(accounts = accounts.filter { it.id == id }, preferences = preferences.copy(countWatched = true))
    val priced = only.assets.filter { it.balanceKnown && it.quote != null && it.quote.state != QuoteState.MISSING }
    return AccountValue(if (priced.isEmpty()) null else priced.fold(BigDecimal.ZERO) { sum, a -> sum + a.value }, !only.valuationComplete)
}
