package io.ledgerlens.app.data

import io.ledgerlens.app.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/** Probes each provider with public, non-wallet requests; no user address is disclosed. */
class SourceCheck(private val http: Http) {
    private class Probe(val label: String, val provider: String, val keyed: Boolean = false, val run: suspend () -> Unit)
    suspend fun run(p: Preferences): List<SourceResult> = coroutineScope {
        val chainId = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "eth_chainId").put("params", JSONArray()).toString()
        suspend fun mainnet(url: String) = check(JSONObject(http.post(url, chainId)).getString("result") == "0x1")
        val probes = listOf(
            Probe("Bitcoin", "mempool.space") { http.get("https://mempool.space/api/blocks/tip/height").trim().toLong() },
            Probe("Ethereum", if (p.alchemyKey.isBlank()) "PublicNode" else "Alchemy", p.alchemyKey.isNotBlank()) {
                mainnet(if (p.alchemyKey.isBlank()) "https://ethereum-rpc.publicnode.com" else "https://eth-mainnet.g.alchemy.com/v2/${p.alchemyKey}")
            },
            if (p.alchemyKey.isBlank()) Probe("ERC-20", "Blockscout") { JSONObject(http.get("https://eth.blockscout.com/api/v2/tokens/$ETH_USDT")).getString("symbol") }
            else Probe("ERC-20", "Alchemy", true) {
                val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "alchemy_getTokenMetadata").put("params", JSONArray().put(ETH_USDT))
                JSONObject(http.post("https://eth-mainnet.g.alchemy.com/v2/${p.alchemyKey}", body.toString())).getJSONObject("result")
            },
            Probe("TRON", "TronGrid", p.tronGridKey.isNotBlank()) {
                val headers = if (p.tronGridKey.isBlank()) emptyMap() else mapOf("TRON-PRO-API-KEY" to p.tronGridKey)
                JSONObject(http.post("https://api.trongrid.io/wallet/getnowblock", "{}", headers)).getString("blockID")
            },
            if (p.blockfrostKey.isBlank()) Probe("Cardano", "Koios") { JSONArray(http.get("https://api.koios.rest/api/v1/tip")).getJSONObject(0).getLong("abs_slot") }
            else Probe("Cardano", "Blockfrost", true) { JSONObject(http.get("https://cardano-mainnet.blockfrost.io/api/v0/blocks/latest", mapOf("project_id" to p.blockfrostKey))).getLong("slot") },
            Probe("USDT", "Binance") { JSONObject(http.get("https://data-api.binance.vision/api/v3/ticker/price?symbol=BTCUSDT")).getString("price").toBigDecimal() }
        ) + if (p.currency == "TWD") listOf(Probe("TWD", "MAX / BitoPro") { twdRate(http) }) else emptyList()
        probes.map { probe -> async {
            val status = try { probe.run(); SourceStatus.OK }
            catch (e: CancellationException) { throw e }
            catch (e: ApiException) { when {
                e.status == 429 -> SourceStatus.LIMITED
                e.status in listOf(400, 401, 403) && probe.keyed -> SourceStatus.BAD_KEY
                e.status in listOf(401, 403, 451) -> SourceStatus.BLOCKED
                else -> SourceStatus.UNREACHABLE
            } } catch (_: Exception) { SourceStatus.UNREACHABLE }
            SourceResult(probe.label, probe.provider, status)
        } }.awaitAll()
    }
}

/** USDT priced in New Taiwan dollars on Taiwanese exchanges; the portfolio is already valued in USDT. */
suspend fun twdRate(http: Http, now: Long = System.currentTimeMillis()): Quote {
    var failure: Exception? = null
    val sources = listOf<suspend () -> String>(
        { JSONObject(http.get("https://max-api.maicoin.com/api/v2/tickers/usdttwd")).getString("last") },
        { JSONObject(http.get("https://api.bitopro.com/v3/tickers/usdt_twd")).getJSONObject("data").getString("lastPrice") }
    )
    for (source in sources) try {
        val rate = BigDecimal(source())
        check(rate > BigDecimal(15) && rate < BigDecimal(60)) { "USDT/TWD rate out of range" }
        return Quote(rate, QuoteState.LIVE, now)
    } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
    throw failure!!
}
