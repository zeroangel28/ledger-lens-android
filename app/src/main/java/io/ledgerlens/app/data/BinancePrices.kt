package io.ledgerlens.app.data

import io.ledgerlens.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLEncoder

internal const val ETH_PAXG_CONTRACT = "0x45804880de22913dafe09f4980848ece6ecbaf78"

/** Symbols are mapped from native chain identity or verified contracts, never token names. */
object PriceMapping {
    /** Verified 6/8/18-decimal ERC-20 contracts that can be read on-chain when the token index is down. */
    internal val ethFallback = listOf(Triple("0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", 6), Triple("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", 6),
        Triple("0x6b175474e89094c44da98b954eedeac495271d0f", "DAI", 18), Triple("0x2260fac5e5542a773aa44fbcfedf7c193bc2c599", "WBTC", 8), Triple("0x514910771af9ca656af840dff83e8264ecf986ca", "LINK", 18), Triple("0x7d1afa7b718fb893db30a3abc0cfc608aacfebb0", "MATIC", 18))
    private val contracts = mapOf(
        "ETH:$ETH_PAXG_CONTRACT" to "PAXG",
        "ETH:0xdac17f958d2ee523a2206206994597c13d831ec7" to "USDT",
        "ETH:0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" to "USDC",
        "ETH:0x6b175474e89094c44da98b954eedeac495271d0f" to "DAI",
        "ETH:0x2260fac5e5542a773aa44fbcfedf7c193bc2c599" to "WBTC",
        "ETH:0x514910771af9ca656af840dff83e8264ecf986ca" to "LINK",
        "ETH:0x7d1afa7b718fb893db30a3abc0cfc608aacfebb0" to "MATIC",
        "TRON:TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t" to "USDT",
        // Cardano native asset: the full policy ID + hex asset name, verified against
        // Midnight's NIGHT identity and cardano-foundation/cardano-token-registry.
        "ADA:0691b2fecca1ac4f53cb6dfb00b7013e561d1f34403b957cbb5af1fa4e49474854" to "NIGHT"
    )
    fun symbol(a: Asset): String? = if (a.isStaking) a.chain.symbol else symbol(a.chain, a.contract)
    fun symbol(chain: Chain, contract: String?): String? {
        if (contract == null) return chain.symbol
        // Ethereum and Cardano identities are hex; TRON's Base58 identity is case-sensitive.
        val identity = if (chain == Chain.ETH || chain == Chain.ADA) contract.lowercase() else contract
        return contracts["${chain.name}:$identity"]
    }
}
/** [live] is true when Binance answered for at least one symbol. The fixed USDT price and remembered listings do not count. */
data class PriceBatch(
    val quotes: Map<String, Quote>,
    val error: String? = null,
    val watchQuotes: Map<WatchCoin, Quote> = emptyMap(),
    val watchError: String? = null,
    val live: Boolean = false
)

class BinancePrices(private val http: Http, cached: Map<String, SpotMarket> = emptyMap(), private val clock: () -> Long = System::currentTimeMillis) {
    private val listings = cached.toMutableMap()
    private val mutex = Mutex()
    val cache: Map<String, SpotMarket> get() = listings.toMap()
    private suspend fun readSpot(path: String): String {
        var failure: Exception? = null
        for (base in listOf("https://data-api.binance.vision", "https://api.binance.com")) {
            try { return http.get(base + path) }
            catch (e: CancellationException) { throw e }
            catch (e: ApiException) {
                if (e.status in listOf(400, 401, 403, 418, 429, 451)) throw e
                failure = e
            } catch (e: Exception) { failure = e }
        }
        throw failure ?: IllegalStateException("Binance Spot unavailable")
    }
    suspend fun hourReference(pair: String, now: Long): HourReference {
        require(pair.matches(Regex("[A-Z0-9]{1,32}USDT")))
        val anchor = now / 60_000 * 60_000 - PRICE_ALERT_WINDOW_MS
        val rows = JSONArray(readSpot("/api/v3/klines?symbol=$pair&interval=1m&startTime=$anchor&endTime=${anchor + 59_999}&limit=1"))
        check(rows.length() == 1) { "One-hour Binance reference unavailable" }
        val row = rows.getJSONArray(0)
        check(row.getLong(0) == anchor && row.getLong(6) == anchor + 59_999) { "Unexpected Binance reference timestamp" }
        val price = BigDecimal(row.getString(1)); require(price.signum() > 0)
        return HourReference(price, anchor)
    }
    /** Complete UTC daily candles only; missing pre-listing days remain absent for zero valuation. */
    suspend fun dailyCloses(pair: String, startDay: Long, endDay: Long): Map<Long, BigDecimal> {
        require(pair.matches(Regex("[A-Z0-9]{1,32}USDT")) && endDay - startDay in 1..190)
        val rows = try {
            JSONArray(readSpot("/api/v3/klines?symbol=$pair&interval=1d&startTime=${startDay * HISTORY_DAY_MS}&endTime=${endDay * HISTORY_DAY_MS - 1}&limit=1000"))
        } catch (e: ApiException) {
            if (e.status == 400 && e.apiCode == -1121) return emptyMap() else throw e
        }
        require(rows.length() <= endDay - startDay)
        val result = mutableMapOf<Long, BigDecimal>()
        var previous = startDay - 1
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            val open = row.getLong(0); val day = open / HISTORY_DAY_MS
            val close = BigDecimal(row.getString(4))
            check(open == day * HISTORY_DAY_MS && day in startDay until endDay && day > previous && row.getLong(6) == open + HISTORY_DAY_MS - 1 && close.signum() > 0) { "Invalid Binance daily candle" }
            result[day] = close; previous = day
        }
        return result
    }
    /** Prices 24 hours ago for pairs already known to trade. A symbol without one stays absent instead of looking unchanged. */
    suspend fun dayOpens(symbols: Set<String>): Map<String, DayOpen> = mutex.withLock {
        val result = mutableMapOf<String, DayOpen>()
        // Up to 20 pairs per request keeps this endpoint in its cheapest weight class.
        for (batch in (symbols - "USDT").map { it + "USDT" }.filter { listings[it]?.tradable == true }.chunked(20)) {
            val rows = JSONArray(readSpot("/api/v3/ticker/24hr?type=MINI&symbols=" + URLEncoder.encode(JSONArray(batch).toString(), "UTF-8")))
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i); val pair = row.getString("symbol")
                check(pair in batch) { "Binance returned an unexpected price pair" }
                val open = BigDecimal(row.getString("openPrice"))
                if (open.signum() > 0) result[pair.removeSuffix("USDT")] = DayOpen(open, clock())
            }
        }
        result
    }
    suspend fun prices(assets: List<Asset>, watch: Set<WatchCoin> = emptySet()): PriceBatch = mutex.withLock {
        val now = clock()
        val bySymbol = mutableMapOf<String, Quote>()
        val errors = mutableMapOf<String, String>()
        fun report(pairs: List<String>, reason: String) {
            for (pair in pairs) errors[pair.removeSuffix("USDT")] = "$pair: $reason"
        }
        val walletSymbols = assets.mapNotNull(PriceMapping::symbol).toSet()
        val watchSymbols = watch.map { it.name }.toSet()
        val requested = (watchSymbols + walletSymbols) - "USDT"
        val live = mutableListOf<String>()
        var answered = false
        for (symbol in requested) {
            val pair = symbol + "USDT"
            try {
                val cached = listings[pair]
                val tradable = if (cached != null && now >= cached.checkedAt && now - cached.checkedAt < 86_400_000L) cached.tradable else {
                    val result = try {
                        val rows = JSONObject(readSpot("/api/v3/exchangeInfo?symbol=$pair&showPermissionSets=false")).getJSONArray("symbols")
                        check(rows.length() == 1) { "Binance returned incomplete exchange info" }
                        val row = rows.getJSONObject(0)
                        check(row.getString("symbol") == pair && row.getString("quoteAsset") == "USDT" && row.getString("baseAsset") == symbol)
                        row.getString("status") == "TRADING" && row.getBoolean("isSpotTradingAllowed")
                    } catch (e: ApiException) {
                        if (e.status == 400 && e.apiCode == -1121) false else throw e
                    }
                    listings[pair] = SpotMarket(result, now)
                    if (!result) answered = true
                    result
                }
                if (tradable) live += symbol else bySymbol[symbol] = Quote(BigDecimal.ZERO, QuoteState.MISSING, now)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(listOf(pair), e.message ?: "Market query failed") }
        }
        suspend fun fetch(symbols: List<String>) {
            if (symbols.isEmpty()) return
            val pairs = symbols.map { it + "USDT" }
            try {
                val query = if (pairs.size == 1) "symbol=${pairs.single()}" else "symbols=" + URLEncoder.encode(JSONArray(pairs).toString(), "UTF-8")
                val text = readSpot("/api/v3/ticker/price?$query")
                val rows = if (pairs.size == 1) JSONArray().put(JSONObject(text)) else JSONArray(text)
                val receivedAt = clock()
                val seen = mutableSetOf<String>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i); val pair = row.getString("symbol")
                    check(pair in pairs && seen.add(pair)) { "Binance returned an unexpected price pair" }
                    val price = BigDecimal(row.getString("price")); require(price.signum() > 0)
                    bySymbol[pair.removeSuffix("USDT")] = Quote(price, QuoteState.LIVE, receivedAt)
                    answered = true
                }
                report(pairs.filterNot { it in seen }, "Binance did not return a quote")
            } catch (e: CancellationException) { throw e }
            catch (e: ApiException) {
                if (e.status == 400 && e.apiCode == -1121 && symbols.size > 1) {
                    // A delisting invalidates a batch: isolate it once rather than discard valid quotes.
                    for (symbol in symbols) fetch(listOf(symbol))
                } else if (e.status == 400 && e.apiCode == -1121) {
                    val symbol = symbols.single()
                    listings[symbol + "USDT"] = SpotMarket(false, clock())
                    bySymbol[symbol] = Quote(BigDecimal.ZERO, QuoteState.MISSING, clock())
                    answered = true
                } else report(pairs, e.message ?: "Price query failed")
            } catch (e: Exception) { report(pairs, e.message ?: "Price query failed") }
        }
        // Bound URL sizes for portfolios with many verified assets.
        for (batch in live.chunked(50)) fetch(batch)
        val quotes = assets.mapNotNull { a ->
            val symbol = PriceMapping.symbol(a)
            val quote = when {
                symbol == "USDT" -> Quote(BigDecimal.ONE, QuoteState.LIVE, now)
                symbol == null -> Quote(BigDecimal.ZERO, QuoteState.MISSING, now)
                else -> bySymbol[symbol]
            }
            quote?.let { a.id to it }
        }.toMap()
        val watchQuotes = watch.mapNotNull { coin ->
            val quote = if (coin == WatchCoin.USDT) Quote(BigDecimal.ONE, QuoteState.LIVE, now) else bySymbol[coin.name]
            quote?.let { coin to it }
        }.toMap()
        fun errorsFor(symbols: Set<String>) =
            errors.filterKeys { it in symbols }.values.takeIf { it.isNotEmpty() }?.joinToString("\n")
        PriceBatch(quotes, errorsFor(walletSymbols), watchQuotes, errorsFor(watchSymbols), answered)
    }
}
