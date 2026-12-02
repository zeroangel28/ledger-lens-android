package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class WatchlistTests {
    @Test fun quotesAndConversionDoNotRequireWalletAccounts() = runBlocking {
        val now = 123_000L
        var requests = 0
        val http = object : Http() {
            override suspend fun get(url: String, headers: Map<String, String>): String {
                requests++
                check(url.contains("/api/v3/ticker/price?symbols="))
                return """[{"symbol":"ADAUSDT","price":"0.30"},{"symbol":"NIGHTUSDT","price":"0.06"}]"""
            }
        }
        val watchlist = setOf(WatchCoin.ADA, WatchCoin.NIGHT, WatchCoin.USDT)
        val restored = EncryptedStore.decode(EncryptedStore.encode(PortfolioState(watchlist = watchlist)))
        assertEquals(watchlist, restored.watchlist)
        assertTrue(restored.accounts.isEmpty())
        assertTrue(restored.assets.isEmpty())
        val markets = listOf("ADAUSDT", "NIGHTUSDT").associateWith { SpotMarket(true, now) }
        val batch = BinancePrices(http, markets) { now }.prices(restored.assets, restored.watchlist)
        assertEquals(1, requests)
        assertTrue(batch.quotes.isEmpty())
        assertEquals(BigDecimal.ONE, batch.watchQuotes[WatchCoin.USDT]?.price)
        assertNull(batch.watchError)
        assertEquals(AdaNightRate(BigDecimal("5"), BigDecimal("0.2"), now), adaNightRate(batch.watchQuotes))
    }

    @Test fun ratioRejectsMissingAndStaleOrMismatchedQuotes() {
        val ada = Quote(BigDecimal.ONE, QuoteState.LIVE, 10)
        val night = Quote(BigDecimal.TEN, QuoteState.LIVE, 10)
        assertNull(adaNightRate(mapOf(WatchCoin.ADA to ada)))
        for (quote in listOf(night.copy(at = 9), night.copy(state = QuoteState.STALE),
            night.copy(price = BigDecimal.ZERO, state = QuoteState.MISSING))) {
            assertNull(adaNightRate(mapOf(WatchCoin.ADA to ada, WatchCoin.NIGHT to quote)))
        }
    }
}
