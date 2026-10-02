package io.ledgerlens.app.data

import io.ledgerlens.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/** Symbols are mapped from native chain identity or verified contracts, never token names. */
object PriceMapping {
    private val contracts = mapOf(
        "ETH:0xdac17f958d2ee523a2206206994597c13d831ec7" to "USDT",
        "ETH:0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" to "USDC",
        "ETH:0x6b175474e89094c44da98b954eedeac495271d0f" to "DAI",
        "ETH:0x2260fac5e5542a773aa44fbcfedf7c193bc2c599" to "WBTC",
        "ETH:0x514910771af9ca656af840dff83e8264ecf986ca" to "LINK",
        "ETH:0x7d1afa7b718fb893db30a3abc0cfc608aacfebb0" to "MATIC",
        "TRON:TXLAQ63Xg1NAzckPwKHvzw7CSEmLMEqcdj" to "USDT"
    )
    fun symbol(a: Asset): String? = if (a.contract == null) a.chain.symbol else contracts["${a.chain.name}:${if (a.chain == Chain.ETH) a.contract.lowercase() else a.contract}"]
}
class BinancePrices(private val http: Http) {
    private var tradable = emptySet<String>(); private var exchangeAt = 0L
    private val cache = mutableMapOf<String, Quote>()
    suspend fun prices(assets: List<Asset>): Map<String, Quote> {
        val now = System.currentTimeMillis()
        if (now - exchangeAt > 3600000 || tradable.isEmpty()) {
            val data = JSONObject(http.get("https://data-api.binance.vision/api/v3/exchangeInfo"))
            val symbols = data.getJSONArray("symbols")
            tradable = (0 until symbols.length()).map { symbols.getJSONObject(it) }.filter { it.getString("status") == "TRADING" && it.optBoolean("isSpotTradingAllowed", false) }.map { it.getString("symbol") }.toSet()
            exchangeAt = now
        }
        val requested = assets.mapNotNull { PriceMapping.symbol(it) }.filter { it != "USDT" }.map { it + "USDT" }.filter { it in tradable }.distinct()
        if (requested.isNotEmpty()) {
            val query = java.net.URLEncoder.encode(JSONArray(requested).toString(), "UTF-8")
            val data = JSONArray(http.get("https://data-api.binance.vision/api/v3/ticker/price?symbols=$query"))
            for (i in 0 until data.length()) { val row = data.getJSONObject(i); val p = BigDecimal(row.getString("price")); require(p.signum() >= 0); cache[row.getString("symbol")] = Quote(p, QuoteState.LIVE, now) }
            // Treat partial successful responses as an error, not a silent zero.
            check(requested.all { cache[it]?.at == now }) { "Binance returned incomplete prices" }
        }
        return assets.associate { a ->
            val symbol = PriceMapping.symbol(a)
            a.id to when {
                symbol == "USDT" -> Quote(BigDecimal.ONE, QuoteState.LIVE, now)
                symbol == null || symbol + "USDT" !in tradable -> Quote(BigDecimal.ZERO, QuoteState.MISSING, now)
                else -> cache.getValue(symbol + "USDT")
            }
        }
    }
}
