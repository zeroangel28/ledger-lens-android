package io.ledgerlens.app.data

import io.ledgerlens.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException

/** Symbols are mapped from native chain identity or verified contracts, never token names. */
object PriceMapping {
    private val contracts = mapOf(
        "ETH:0xdac17f958d2ee523a2206206994597c13d831ec7" to "USDT",
        "ETH:0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" to "USDC",
        "ETH:0x6b175474e89094c44da98b954eedeac495271d0f" to "DAI",
        "ETH:0x2260fac5e5542a773aa44fbcfedf7c193bc2c599" to "WBTC",
        "ETH:0x514910771af9ca656af840dff83e8264ecf986ca" to "LINK",
        "ETH:0x7d1afa7b718fb893db30a3abc0cfc608aacfebb0" to "MATIC",
        "TRON:TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t" to "USDT"
    )
    fun symbol(a: Asset): String? = if (a.contract == null) a.chain.symbol else contracts["${a.chain.name}:${if (a.chain == Chain.ETH) a.contract.lowercase() else a.contract}"]
}
data class PriceBatch(val quotes: Map<String, Quote>, val error: String? = null)

class BinancePrices(private val http: Http) {
    private val listings = mutableMapOf<String, Pair<Boolean, Long>>()
    private suspend fun readSpot(path: String): String {
        var failure: Exception? = null
        for (base in listOf("https://data-api.binance.vision", "https://api.binance.com")) {
            try { return http.get(base + path) }
            catch (e: CancellationException) { throw e }
            catch (e: ApiException) {
                // Respect access restrictions and rate limits rather than moving traffic to another host.
                if (e.status in listOf(400, 401, 403, 418, 429, 451)) throw e
                failure = e
            } catch (e: Exception) { failure = e }
        }
        throw failure ?: IllegalStateException("Binance Spot unavailable")
    }
    suspend fun prices(assets: List<Asset>): PriceBatch {
        val now = System.currentTimeMillis()
        val bySymbol = mutableMapOf<String, Quote>()
        val errors = mutableListOf<String>()
        val requested = assets.mapNotNull { PriceMapping.symbol(it) }.filter { it != "USDT" }.distinct()
        for (symbol in requested) {
            val pair = symbol + "USDT"
            try {
                val listing = listings[pair]
                val tradable = if (listing != null && now - listing.second < 3600000) listing.first else {
                    val result = try {
                        val rows = JSONObject(readSpot("/api/v3/exchangeInfo?symbol=$pair&showPermissionSets=false")).getJSONArray("symbols")
                        check(rows.length() == 1) { "Binance returned incomplete exchange info" }
                        val row = rows.getJSONObject(0)
                        check(row.getString("symbol") == pair && row.getString("quoteAsset") == "USDT" && row.getString("baseAsset") == symbol)
                        row.getString("status") == "TRADING" && row.getBoolean("isSpotTradingAllowed")
                    } catch (e: ApiException) {
                        if (e.status == 400 && e.apiCode == -1121) false else throw e
                    }
                    listings[pair] = result to now
                    result
                }
                bySymbol[symbol] = if (!tradable) Quote(BigDecimal.ZERO, QuoteState.MISSING, now) else {
                    val row = JSONObject(readSpot("/api/v3/ticker/price?symbol=$pair"))
                    check(row.getString("symbol") == pair) { "Binance returned the wrong price pair" }
                    val price = BigDecimal(row.getString("price")); require(price.signum() > 0)
                    Quote(price, QuoteState.LIVE, System.currentTimeMillis())
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { errors += "$pair: ${e.message ?: "Price query failed"}" }
        }
        val quotes = assets.mapNotNull { a ->
            val symbol = PriceMapping.symbol(a)
            val quote = when {
                symbol == "USDT" -> Quote(BigDecimal.ONE, QuoteState.LIVE, now)
                symbol == null -> Quote(BigDecimal.ZERO, QuoteState.MISSING, now)
                else -> bySymbol[symbol]
            }
            quote?.let { a.id to it }
        }.toMap()
        return PriceBatch(quotes, errors.distinct().takeIf { it.isNotEmpty() }?.joinToString("\n"))
    }
}
