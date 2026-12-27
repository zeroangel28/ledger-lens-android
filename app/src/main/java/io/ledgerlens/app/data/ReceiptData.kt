package io.ledgerlens.app.data

import io.ledgerlens.app.crypto.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URLEncoder
import java.time.Instant

/** Read-only search for confirmed incoming transfers, using the providers that already see these addresses for balances. */
class ReceiptData(private val http: Http) {
    private val koios = "https://api.koios.rest/api/v1"
    private val bf = "https://cardano-mainnet.blockfrost.io/api/v0"
    private val cardanoTokens = java.util.concurrent.ConcurrentHashMap<String, TokenMeta>()
    private class Page(val rows: List<Receipt>, val more: Boolean)

    /** [tokens] holds names and decimals already known from balances, keyed by contract. */
    suspend fun fetch(a: Account, p: Preferences, old: ReceiptLog?, tokens: Map<String, TokenMeta>, now: Long = System.currentTimeMillis()): ReceiptLog {
        val page = when (a.chain) {
            Chain.BTC -> bitcoin(a, p)
            Chain.ETH -> ethereum(a, p, old)
            Chain.TRON -> tron(a, p)
            Chain.ADA -> cardano(a, p, old, tokens)
        }
        return mergeReceipts(ReceiptLog(page.rows, now, now, more = page.more), old)
    }

    /** Sums everything one transaction paid in the same asset. */
    private class Credits(private val a: Account) {
        private class Entry(val txid: String, val contract: String?, val symbol: String, val at: Long) { var amount: BigDecimal = BigDecimal.ZERO; val senders = mutableSetOf<String?>() }
        private val entries = linkedMapOf<Pair<String, String?>, Entry>()
        fun add(txid: String, contract: String?, symbol: String, amount: BigDecimal, at: Long, senders: Collection<String?>) {
            require(at > 0) { "Invalid receipt time" }
            if (amount.signum() <= 0) return
            // A verified contract shows its known symbol; other tokens choose their own text, so keep it short and on one line.
            val label = PriceMapping.symbol(a.chain, contract) ?: symbol.filterNot { it.isISOControl() }.trim().take(32).ifEmpty { "TOKEN" }
            val entry = entries.getOrPut(txid to contract) { Entry(txid, contract, label, at) }
            entry.amount += amount; entry.senders += senders
        }
        fun rows() = entries.values.map { Receipt(it.txid, a.id, a.chain, it.symbol, it.amount.stripTrailingZeros().toPlainString(), it.at, it.senders.singleOrNull(), it.contract) }
    }
    private fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    private fun JSONArray?.objects() = this?.let { rows -> (0 until rows.length()).map { rows.getJSONObject(it) } }.orEmpty()
    private fun txid(value: String) = value.also { require(it.matches(Regex("(0x)?[0-9a-fA-F]{64}"))) { "Invalid transaction ID" } }

    private suspend fun bitcoin(a: Account, p: Preferences): Page {
        var preferred = "https://mempool.space/api"; var nextRequestAt = System.nanoTime()
        suspend fun history(address: String): List<JSONObject> {
            // Same spacing as the balance scan.
            val remaining = nextRequestAt - System.nanoTime(); if (remaining > 0) delay((remaining + 999_999) / 1_000_000)
            nextRequestAt = System.nanoTime() + 150_000_000L
            var failure: Exception? = null
            for (base in listOf(preferred, "https://mempool.space/api", "https://blockstream.info/api").distinct()) try {
                return JSONArray(http.get("$base/address/$address/txs")).objects().also { preferred = base }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            throw failure ?: IllegalStateException("BTC providers unavailable")
        }
        val own = mutableSetOf<String>(); val found = linkedMapOf<String, JSONObject>(); var more = false
        suspend fun scan(address: String): Boolean {
            own += address
            val rows = history(address); val confirmed = rows.filter { it.getJSONObject("status").getBoolean("confirmed") }
            confirmed.forEach { found[txid(it.getString("txid"))] = it }
            // Providers return the newest 25 or 50 confirmed transactions of an address.
            if (confirmed.size >= 25) more = true
            return rows.isNotEmpty()
        }
        if (a.watchOnly) scan(a.address) else for (branch in 0..1) {
            var gap = 0; var index = 0
            while (continueReceiveDiscovery(gap, index, branch, a, p) && index < a.discoveryMax(p)) gap = if (scan(AddressCodec.btc(a.publicKey, branch, index++))) 0 else gap + 1
            if (continueReceiveDiscovery(gap, index, branch, a, p)) more = true
        }
        val credits = Credits(a)
        for ((id, tx) in found) {
            val senders = tx.getJSONArray("vin").objects().map { it.optJSONObject("prevout")?.text("scriptpubkey_address") }
            // Spending own coins makes the rest change, not income.
            if (senders.any { it in own }) continue
            val paid = tx.getJSONArray("vout").objects().filter { it.text("scriptpubkey_address") in own }.fold(BigDecimal.ZERO) { sum, out -> sum + rawAmount(out.get("value").toString(), 8) }
            credits.add(id, null, "BTC", paid, tx.getJSONObject("status").getLong("block_time") * 1000, senders)
        }
        return Page(credits.rows(), more)
    }

    private suspend fun ethereum(a: Account, p: Preferences, old: ReceiptLog?): Page {
        // Blockscout closed its keyless API and plain RPC nodes cannot list incoming ETH.
        check(p.alchemyKey.isNotBlank()) { RECEIPT_KEY_NEEDED }
        require(p.alchemyKey.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid Alchemy key" }
        suspend fun rpc(method: String, params: JSONArray): Any {
            val response = JSONObject(http.post("https://eth-mainnet.g.alchemy.com/v2/${p.alchemyKey}", JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", params).toString()))
            check(!response.has("error")) { "Alchemy rejected $method: ${response.optJSONObject("error")?.optString("message")}" }
            return response.get("result")
        }
        val query = JSONObject().put("toAddress", a.address).put("category", JSONArray(listOf("external", "internal", "erc20"))).put("order", "desc").put("maxCount", "0x64").put("excludeZeroValue", true).put("withMetadata", true)
        val result = rpc("alchemy_getAssetTransfers", JSONArray().put(query)) as JSONObject
        val succeeded = old?.rows.orEmpty().filter { it.contract == null }.associate { it.txid to true }.toMutableMap()
        val credits = Credits(a)
        for (row in result.getJSONArray("transfers").objects()) {
            check(row.getString("to").equals(a.address, true)) { "Ethereum provider returned the wrong address" }
            val sender = row.getString("from").lowercase(); if (sender == a.address.lowercase()) continue
            val id = txid(row.getString("hash")).lowercase(); val raw = row.getJSONObject("rawContract")
            val units = BigInteger((raw.text("value") ?: continue).removePrefix("0x").ifEmpty { "0" }, 16)
            val at = Instant.parse(row.getJSONObject("metadata").getString("blockTimestamp")).toEpochMilli()
            if (row.getString("category") == "erc20") {
                // Without decimals the amount cannot be shown; that only happens to tokens this app does not know.
                val decimals = (raw.text("decimal") ?: continue).removePrefix("0x").toIntOrNull(16)?.takeIf { it in 0..255 } ?: continue
                credits.add(id, raw.getString("address").lowercase(), row.text("asset") ?: "TOKEN", BigDecimal(units, decimals), at, listOf(sender))
            } else {
                // Token rows come from event logs, which a failed transaction never has. ETH rows need the receipt.
                val ok = succeeded[id] ?: (rpc("eth_getTransactionReceipt", JSONArray().put(id)) as? JSONObject ?: error("Ethereum receipt unavailable")).let { it.getString("status") == "0x1" }.also { succeeded[id] = it }
                if (ok) credits.add(id, null, "ETH", BigDecimal(units, 18), at, listOf(sender))
            }
        }
        return Page(credits.rows(), result.text("pageKey") != null)
    }

    private suspend fun tron(a: Account, p: Preferences): Page {
        val headers = p.tronGridKey.trim().let { if (it.isEmpty()) emptyMap() else mapOf("TRON-PRO-API-KEY" to it) }
        val own = base58Decode(a.address).hex(); var more = false
        suspend fun page(path: String): List<JSONObject> {
            val response = JSONObject(http.get("https://api.trongrid.io/v1/accounts/${a.address}/$path?only_to=true&only_confirmed=true&limit=100", headers))
            if (!response.optBoolean("success", true)) throw ApiException("api.trongrid.io", response.optInt("statusCode", 502))
            if (response.optJSONObject("meta")?.optJSONObject("links")?.text("next") != null) more = true
            return response.getJSONArray("data").objects()
        }
        val credits = Credits(a)
        for (row in page("transactions")) {
            if (row.optJSONArray("ret")?.optJSONObject(0)?.optString("contractRet") != "SUCCESS") continue
            val contract = row.optJSONObject("raw_data")?.optJSONArray("contract")?.optJSONObject(0) ?: continue
            if (contract.optString("type") != "TransferContract") continue
            val value = contract.getJSONObject("parameter").getJSONObject("value")
            if (!value.getString("to_address").equals(own, true) || value.getString("owner_address").equals(own, true)) continue
            credits.add(txid(row.getString("txID")), null, "TRX", rawAmount(value.get("amount").toString(), 6), row.getLong("block_timestamp"), listOf(base58Check(value.getString("owner_address").unhex())))
        }
        for (row in page("transactions/trc20")) {
            if (row.optString("type") != "Transfer" || row.optString("to") != a.address || row.optString("from") == a.address) continue
            val token = row.optJSONObject("token_info") ?: continue; val contract = token.text("address") ?: continue
            val decimals = token.optInt("decimals", -1).takeIf { it in 0..255 } ?: continue
            credits.add(txid(row.getString("transaction_id")), contract, token.optString("symbol"), rawAmount(row.getString("value"), decimals), row.getLong("block_timestamp"), listOf(row.getString("from")))
        }
        return Page(credits.rows(), more)
    }

    private suspend fun cardano(a: Account, p: Preferences, old: ReceiptLog?, tokens: Map<String, TokenMeta>): Page {
        val keyed = p.blockfrostKey.isNotBlank(); val headers = mapOf("project_id" to p.blockfrostKey); var more = false
        val own = linkedSetOf<String>()
        val used = if (a.watchOnly) { own += a.address; listOf(a.address) } else {
            for (branch in 0..1) for (i in 0 until a.discoveryMax(p)) own += AddressCodec.cardano(a.publicKey, branch, i)
            val linked = stakeAddresses(AddressCodec.stake(a.publicKey), keyed, headers)
            // Sharing the stake key does not prove ownership, so only addresses derived from this account count.
            if (linked.any { it !in own }) more = true
            linked.filter { it in own }.ifEmpty { (0..1).flatMap { branch -> (0 until maxOf(p.scanGap, if (branch == 0) a.receiveIndex + 1 else 0)).map { AddressCodec.cardano(a.publicKey, branch, it) } } }
        }
        val seen = mutableMapOf<String, Long>()
        if (keyed) for (address in used) {
            val rows = try { JSONArray(http.get("$bf/addresses/$address/transactions?order=desc&count=50", headers)).objects() } catch (e: ApiException) { if (e.status == 404) emptyList() else throw e }
            rows.forEach { seen[txid(it.getString("tx_hash"))] = it.getLong("block_time") * 1000 }
            if (rows.size == 50) more = true
        } else for (batch in used.chunked(40)) {
            val rows = JSONArray(http.post("$koios/address_txs?order=block_height.desc&limit=50", JSONObject().put("_addresses", JSONArray(batch)).toString())).objects()
            rows.forEach { seen[txid(it.getString("tx_hash"))] = it.getLong("block_time") * 1000 }
            if (rows.size == 50) more = true
        }
        val latest = seen.entries.sortedByDescending { it.value }; if (latest.size > 50) more = true
        val wanted = latest.take(50).map { it.key }.toSet(); val known = old?.rows.orEmpty().filter { it.txid in wanted }
        // Confirmed transactions never change, so stored ones are not downloaded again.
        val unknown = wanted - known.map { it.txid }.toSet(); val credits = Credits(a)
        suspend fun credit(id: String, senders: List<String?>, outputs: List<Pair<String, String>>, decimals: suspend (String) -> Int) {
            if (senders.any { it in own }) return
            for ((unit, amount) in outputs) {
                val contract = unit.takeIf { it != "lovelace" }
                val name = contract?.let { runCatching { it.drop(56).unhex().toString(Charsets.UTF_8) }.getOrNull() ?: it.take(12) } ?: "ADA"
                credits.add(id, contract, name, rawAmount(amount, if (contract == null) 6 else decimals(unit)), seen.getValue(id), senders)
            }
        }
        if (keyed) for (id in unknown) {
            val tx = JSONObject(http.get("$bf/txs/$id/utxos", headers)); check(tx.getString("hash") == id) { "Cardano provider returned the wrong transaction" }
            val inputs = tx.getJSONArray("inputs").objects().filter { !it.optBoolean("collateral") && !it.optBoolean("reference") }
            val outputs = tx.getJSONArray("outputs").objects().filter { !it.optBoolean("collateral") && it.getString("address") in own }
            credit(id, inputs.map { it.text("address") }, outputs.flatMap { out -> out.getJSONArray("amount").objects().map { it.getString("unit") to it.getString("quantity") } }) { unit ->
                if (unit.equals(NIGHT_UNIT, ignoreCase = true)) cardanoDecimals(unit, null) else (tokens[unit] ?: cardanoTokens[unit] ?: JSONObject(http.get("$bf/assets/$unit", headers)).optJSONObject("metadata").let { TokenMeta("", "", cardanoDecimals(unit, it?.optInt("decimals", 0))) }.also { cardanoTokens[unit] = it }).decimals
            }
        } else for (batch in unknown.chunked(10)) {
            val body = JSONObject().put("_tx_hashes", JSONArray(batch)).put("_inputs", true).put("_assets", true)
            val rows = JSONArray(http.post("$koios/tx_info", body.toString())).objects()
            check(rows.map { it.getString("tx_hash") }.toSet() == batch.toSet()) { "Cardano provider returned the wrong transactions" }
            for (tx in rows) {
                val scales = mutableMapOf<String, Int>()
                val outputs = tx.getJSONArray("outputs").objects().filter { it.getJSONObject("payment_addr").text("bech32") in own }.flatMap { out ->
                    listOf("lovelace" to out.getString("value")) + out.optJSONArray("asset_list").objects().map { token -> (token.getString("policy_id") + (token.text("asset_name") ?: "")).also { scales[it] = cardanoDecimals(it, token.optInt("decimals", 0)) } to token.getString("quantity") }
                }
                credit(tx.getString("tx_hash"), tx.getJSONArray("inputs").objects().map { it.optJSONObject("payment_addr")?.text("bech32") }, outputs) { scales.getValue(it) }
            }
        }
        return Page(known + credits.rows(), more)
    }
    private suspend fun stakeAddresses(stake: String, keyed: Boolean, headers: Map<String, String>): List<String> {
        val found = linkedSetOf<String>()
        if (!keyed) {
            val body = JSONObject().put("_stake_addresses", JSONArray().put(stake)).put("_first_only", false).put("_empty", true) // Emptied addresses received too.
            for (row in JSONArray(http.post("$koios/account_addresses", body.toString())).objects()) {
                check(row.getString("stake_address") == stake) { "Cardano provider returned the wrong stake account" }
                row.getJSONArray("addresses").let { rows -> for (i in 0 until rows.length()) found += rows.getString(i) }
            }
        } else try {
            var page = 1
            do {
                check(page <= 100) { "Cardano address pagination limit reached" }
                val rows = JSONArray(http.get("$bf/accounts/${URLEncoder.encode(stake, "UTF-8")}/addresses?count=100&page=${page++}", headers)).objects()
                rows.forEach { found += it.getString("address") }
            } while (rows.size == 100)
        } catch (e: ApiException) { if (e.status != 404) throw e } // An unregistered stake account can still receive.
        return found.toList()
    }
}
