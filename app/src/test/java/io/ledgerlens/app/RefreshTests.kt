package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal
import java.util.concurrent.CopyOnWriteArrayList

class RefreshTests {
    private val tron = Account("t", "TRON 1", Chain.TRON, "", "", "TOwner", 1, watchOnly = true)
    private val trx = nativePlaceholder(tron).copy(quantity = BigDecimal.TEN, balanceKnown = true)
    private val usdt = Asset("t:$TRON_USDT", "t", Chain.TRON, "USDT", "Tether USD", BigDecimal(5), TRON_USDT, 6)
    private val spam = Asset("t:TSpam", "t", Chain.TRON, "SPAM", "Spam", BigDecimal(7), "TSpam", 6)
    private fun live(price: String, at: Long = 1) = Quote(BigDecimal(price), QuoteState.LIVE, at)
    private fun state(vararg assets: Asset) = PortfolioState(listOf(tron), mapOf("t" to AccountSnapshot(assets.toList(), at = 1)), updatedAt = 1)
    private fun PortfolioState.asset(a: Asset) = assets.single { it.id == a.id }
    private class PriceHttp(val respond: (String) -> String) : Http() {
        override suspend fun get(url: String, headers: Map<String, String>) = respond(url)
    }
    private fun listing(pair: String) = """{"symbols":[{"symbol":"$pair","baseAsset":"${pair.removeSuffix("USDT")}","quoteAsset":"USDT","status":"TRADING","isSpotTradingAllowed":true}]}"""

    @Test fun rowsAddedWhilePricesLoadAreNotMarkedStale() {
        val asked = listOf(trx.copy(quote = live("0.3")))
        val missing = Quote(BigDecimal.ZERO, QuoteState.MISSING, 1)
        val grown = state(asked.single(), spam.copy(quote = missing), usdt.copy(quote = live("1")))
        val failed = grown.withQuotes(PriceBatch(emptyMap(), "offline"), asked, 9)
        assertEquals(QuoteState.STALE, failed.asset(trx).quote!!.state)
        assertEquals(missing, failed.asset(spam).quote); assertEquals(live("1"), failed.asset(usdt).quote)
        val priced = grown.withQuotes(PriceBatch(mapOf(trx.id to live("0.4", 5)), live = true), asked, 9)
        assertEquals(live("0.4", 5), priced.asset(trx).quote); assertEquals(missing, priced.asset(spam).quote)
    }
    @Test fun priceTimeMovesOnlyWhenTheNetworkAnswered() = runBlocking {
        val now = 100_000L; val assets = listOf(trx, usdt)
        val known = mapOf("TRXUSDT" to SpotMarket(true, now)); val delisted = mapOf("TRXUSDT" to SpotMarket(false, now))
        suspend fun ask(cache: Map<String, SpotMarket>, rows: List<Asset> = assets, respond: (String) -> String) = BinancePrices(PriceHttp(respond), cache) { now }.prices(rows)
        val offline = ask(known) { throw IOException("offline") }
        assertEquals(QuoteState.LIVE, offline.quotes.getValue(usdt.id).state); assertFalse(offline.live)
        assertEquals(1L, state(trx, usdt).withQuotes(offline, assets, 9).updatedAt)
        assertFalse(ask(delisted) { error("No request expected") }.live)
        val answered = ask(known) { """{"symbol":"TRXUSDT","price":"0.3"}""" }
        assertTrue(answered.live); assertEquals(9L, state(trx, usdt).withQuotes(answered, assets, 9).updatedAt)
        val btc = nativePlaceholder(tron.copy(id = "b", chain = Chain.BTC))
        val partial = ask(known, assets + btc) { url -> if (url.contains("BTCUSDT")) throw IOException("offline") else """{"symbol":"TRXUSDT","price":"0.3"}""" }
        assertTrue(partial.live); assertNotNull(partial.error)
        assertFalse(ask(emptyMap()) { url -> if (url.contains("exchangeInfo")) listing("TRXUSDT") else throw IOException("offline") }.live)
    }
    @Test fun newBalancesKeepChoicesAndPricesMadeWhileTheyLoaded() {
        val shown = state(trx.copy(quote = live("0.4", 5), hidden = true), usdt.copy(quote = live("1")))
        val fresh = AccountSnapshot(listOf(trx.copy(quantity = BigDecimal(11)), usdt, spam), at = 8)
        val updated = shown.withBalances(tron, fresh, 9)
        assertEquals(trx.copy(quantity = BigDecimal(11), quote = live("0.4", 5), hidden = true), updated.asset(trx))
        assertEquals(live("1"), updated.asset(usdt).quote); assertEquals(8L, updated.snapshots.getValue("t").at)
        // Nothing can price this token, so it must not wait for a quote that never comes.
        assertEquals(Quote(BigDecimal.ZERO, QuoteState.MISSING, 9), updated.asset(spam).quote)
        val removed = shown.copy(accounts = emptyList(), snapshots = emptyMap()); assertEquals(removed, removed.withBalances(tron, fresh, 9))
    }
    @Test fun queuedRequestsWaitWhenAnotherOneIsToldToPause() = runBlocking {
        val sent = CopyOnWriteArrayList<Pair<String, Long>>(); var pausedUntil = 0L
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val at = System.nanoTime(); sent += chain.request().url.encodedPath to at; val limited = sent.size == 1
            if (limited) pausedUntil = at + 1_000_000_000L
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (limited) 429 else 200).message("Fixture")
                .apply { if (limited) header("Retry-After", "1") }.body("{}".toResponseBody()).build()
        }.build()
        val http = Http(client)
        listOf("a", "b").map { async { http.get("https://api.trongrid.io/$it") } }.awaitAll()
        assertEquals(3, sent.size)
        for ((path, at) in sent.drop(1)) assertTrue("$path was sent during the pause", at >= pausedUntil - 20_000_000L)
    }
}
