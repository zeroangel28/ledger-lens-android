package io.ledgerlens.app

import io.ledgerlens.app.model.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class AccountValueTests {
    private val tron = Account("t", "TRON 1", Chain.TRON, "", "k", "DEMO"); private val other = Account("o", "BTC 1", Chain.BTC, "", "k", "DEMO")
    private fun price(n: String, state: QuoteState = QuoteState.LIVE) = Quote(BigDecimal(n), state, 1)
    private fun native(quantity: String, quote: Quote?) = nativePlaceholder(tron).copy(quantity = BigDecimal(quantity), balanceKnown = true, quote = quote)
    private fun token(id: String, quantity: String, quote: Quote?) = Asset("t:$id", "t", Chain.TRON, id, id, BigDecimal(quantity), id, 6, quote)
    private fun value(vararg assets: Asset, edit: AccountSnapshot.() -> AccountSnapshot = { this }) = PortfolioState(listOf(tron, other), mapOf("t" to AccountSnapshot(assets.toList()).edit(),
        "o" to AccountSnapshot(listOf(nativePlaceholder(other).copy(quantity = BigDecimal(7), balanceKnown = true, quote = price("1000"))), error = "HTTP 500"))).accountValue("t")
    private fun assertValue(total: String, partial: Boolean, actual: AccountValue) { assertEquals(0, BigDecimal(total).compareTo(actual.total)); assertEquals(partial, actual.partial) }

    @Test fun hiddenStakedAndWatchedAssetsCountButOtherAccountsDoNot() {
        assertValue("25", false, value(native("10", price("0.5")), token("USDT", "15", price("1")).copy(hidden = true), stakingAsset(tron, STAKING_FROZEN, BigDecimal(10)).copy(quote = price("0.5"))))
        val watched = tron.copy(watchOnly = true)
        assertValue("5", false, PortfolioState(listOf(watched), mapOf("t" to AccountSnapshot(listOf(native("10", price("0.5")))))).accountValue("t"))
    }
    @Test fun zeroIsAValueButUnknownIsNot() {
        assertValue("0", false, value(native("0", price("0.5"))))
        assertEquals(AccountValue(null, true), value(nativePlaceholder(tron)))
        assertEquals(AccountValue(null, true), value(nativePlaceholder(tron).copy(quote = price("0.5"))))
        assertNull(PortfolioState(listOf(tron)).accountValue("t").total)
    }
    @Test fun withoutAnyPriceThereIsNoEstimate() {
        assertNull(value(native("10", null)).total)
        assertEquals(AccountValue(null, false), value(native("10", price("0", QuoteState.MISSING))))
    }
    @Test fun tokensWithoutAMarketDoNotMakeTheEstimatePartial() =
        assertValue("5", false, value(native("10", price("0.5")), token("GIFT", "900", price("0", QuoteState.MISSING))) { copy(complete = false, minor = "GIFT: unreadable") })
    @Test fun everyGapMakesTheEstimatePartial() {
        val good = native("10", price("0.5"))
        assertValue("5", true, value(native("10", price("0.5", QuoteState.STALE))))
        assertValue("5", true, value(good, token("USDT", "15", null)))
        assertValue("5", true, value(good, token("USDT", "0", price("1")).copy(balanceKnown = false)))
        assertValue("5", true, value(good) { copy(error = "HTTP 500") }); assertValue("5", true, value(good) { copy(warning = "HTTP 500") })
        assertValue("5", true, value(good) { copy(scanLimited = true) }); assertValue("5", true, value(good) { copy(complete = false) })
    }
}
