package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.sharePercent
import io.ledgerlens.app.ui.signedPercent
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.net.URLDecoder

class DayChangeTests {
    private fun asset(chain: Chain, quantity: String, price: String?, contract: String? = null, state: QuoteState = QuoteState.LIVE, account: String = chain.name) =
        Asset("$account:${contract ?: "native"}", account, chain, chain.symbol, chain.title, BigDecimal(quantity), contract, 6, price?.let { Quote(BigDecimal(it), state, 1_000_000) })
    private fun state(vararg assets: Asset, opens: Map<String, String> = emptyMap(), at: Long = 1_000_000) = PortfolioState(assets.map { it.accountId }.distinct().map { id -> Account(id, id, assets.first { it.accountId == id }.chain, "", "", id, 1) },
        assets.groupBy { it.accountId }.mapValues { AccountSnapshot(it.value) }, dayOpens = opens.mapValues { DayOpen(BigDecimal(it.value), at) })

    @Test fun portfolioChangeUsesCurrentHoldingsAndTreatsUsdtAsTheUnit() {
        val s = state(asset(Chain.BTC, "1", "110"), asset(Chain.TRON, "100", "1", TRON_USDT), opens = mapOf("BTC" to "100"))
        assertEquals(DayChange(BigDecimal("10"), BigDecimal("5.00")), portfolioDayChange(s))
        assertNull(priceDayChange(s.assets[1], s.dayOpens)); assertEquals(BigDecimal("10.00"), priceDayChange(s.assets[0], s.dayOpens))
    }
    @Test fun missingOrOutdatedReferencesStayUnknownInsteadOfZero() {
        val btc = asset(Chain.BTC, "1", "110"); val eth = asset(Chain.ETH, "1", "50")
        assertNull(portfolioDayChange(state(btc, eth, opens = mapOf("BTC" to "100"))))
        assertNull(portfolioDayChange(state(btc, opens = mapOf("BTC" to "100"), at = 2_000_000)))
        assertNull(portfolioDayChange(state(asset(Chain.BTC, "1", "110", state = QuoteState.STALE), opens = mapOf("BTC" to "100"))))
        assertNull(portfolioDayChange(state(asset(Chain.BTC, "1", null), opens = mapOf("BTC" to "100"))))
        assertNull(portfolioDayChange(state(asset(Chain.BTC, "0", "110"), opens = mapOf("BTC" to "100"))))
        // A token without any market adds nothing to the total, so it does not block the change either.
        assertNotNull(portfolioDayChange(state(btc, asset(Chain.TRON, "5", "0", "Tunknown", QuoteState.MISSING), opens = mapOf("BTC" to "100"))))
    }
    @Test fun allocationCombinesTheSameCoinAndLeavesOutUnpricedAssets() {
        val slices = allocation(state(asset(Chain.TRON, "30", "1", TRON_USDT), asset(Chain.ETH, "30", "1", ETH_USDT), asset(Chain.BTC, "1", "40"), asset(Chain.TRON, "9", "0", "Tunknown", QuoteState.MISSING)))
        assertEquals(listOf("USDT" to BigDecimal("60.00"), "BTC" to BigDecimal("40.00")), slices.map { it.symbol to it.percent })
        assertTrue(allocation(PortfolioState()).isEmpty())
    }
    @Test fun watchedAccountsFollowTheTotalSetting() {
        val s = state(asset(Chain.BTC, "1", "110"), asset(Chain.ETH, "1", "110"), opens = mapOf("BTC" to "100", "ETH" to "110")).let { it.copy(accounts = it.accounts.map { a -> if (a.chain == Chain.ETH) a.copy(watchOnly = true) else a }) }
        assertEquals(BigDecimal("10.00"), portfolioDayChange(s)!!.percent); assertEquals(1, allocation(s).size)
        val counted = s.copy(preferences = Preferences(countWatched = true)); assertEquals(BigDecimal("4.76"), portfolioDayChange(counted)!!.percent); assertEquals(2, allocation(counted).size)
    }
    @Test fun referencesAreReadOnlyForTradablePairsInSmallBatches() = runBlocking {
        val asked = mutableListOf<List<String>>(); val names = (1..25).map { "C$it" }
        val http = object : Http() { override suspend fun get(url: String, headers: Map<String, String>): String {
            assertTrue(url.contains("/api/v3/ticker/24hr?type=MINI&symbols="))
            val pairs = JSONArray(URLDecoder.decode(url.substringAfter("symbols="), "UTF-8")).let { rows -> (0 until rows.length()).map(rows::getString) }; asked += pairs
            return JSONArray(pairs.map { JSONObject().put("symbol", it).put("openPrice", if (it == "C1USDT") "0.00" else "2.50") }).toString()
        } }
        val prices = BinancePrices(http, names.associate { it + "USDT" to SpotMarket(it != "C2", 1) }) { 99 }
        val opens = prices.dayOpens(names.toSet() + "USDT" + "NEW")
        assertEquals(listOf(20, 4), asked.map { it.size }); assertEquals(DayOpen(BigDecimal("2.50"), 99), opens["C3"])
        assertFalse("C1" in opens || "C2" in opens || "USDT" in opens || "NEW" in opens)
    }
    @Test fun percentagesAlwaysCarryTheirSign() {
        assertEquals(listOf("+1.20%", "−0.35%", "0.00%", "+1,234.50%"), listOf("1.2", "-0.35", "0", "1234.5").map { signedPercent(BigDecimal(it)) })
        assertEquals(listOf("<0.1%", "0.1%", "52.3%"), listOf("0.04", "0.10", "52.26").map { sharePercent(BigDecimal(it)) })
    }
}
