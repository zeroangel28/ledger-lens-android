package io.ledgerlens.app.data

import io.ledgerlens.app.crypto.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger

/** [rest] holds raw amounts of tokens whose names need their own queries. [gap] is the first row that could not be read at all. */
class BalanceRead(val snapshot: AccountSnapshot, val rest: Map<String, String> = emptyMap(), internal val gap: String? = null)
data class BtcReceiveCandidate(val index: Int, val highestUsed: Int)
class ChainBalances(private val http: Http, cachedTokens: Map<String, TokenMeta> = emptyMap()) {

    private val tronMetadata = object : LinkedHashMap<String, TokenMeta>(32, 0.75f, true) {
        init { putAll(cachedTokens) }
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TokenMeta>?) = size > 2000
    }

    /** Tokens whose names could not be read since the app started. They are tried last, so they cannot keep others from being read. */
    private val nameless = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Symbols and decimals never change, so they are kept across restarts. */
    val tokenCache: Map<String, TokenMeta> get() = synchronized(tronMetadata) { tronMetadata.toMap() }

    private suspend fun tronMetadata(id: String, fetch: suspend () -> TokenMeta): TokenMeta {
        synchronized(tronMetadata) { tronMetadata[id] }?.let { return it }
        val fresh = fetch().let { it.copy(symbol = it.symbol.take(32), name = it.name.take(128)) }
        require(fresh.decimals in 0..255)
        synchronized(tronMetadata) { tronMetadata[id] = fresh }
        return fresh
    }
    private fun BigInteger.checkedInt(): Int {
        require(this >= BigInteger.valueOf(Int.MIN_VALUE.toLong()) && this <= BigInteger.valueOf(Int.MAX_VALUE.toLong())) { "Integer overflow in token metadata" }
        return toInt()
    }
    suspend fun fetch(a: Account, p: Preferences): AccountSnapshot = main(a, p).let { if (it.rest.isEmpty()) it.snapshot else names(a, p, it) }
    /** What the first answers already contain. Only TRON can leave a rest; the other chains finish here. */
    suspend fun main(a: Account, p: Preferences): BalanceRead = when(a.chain) {
        Chain.BTC -> BalanceRead(btc(a, p))
        Chain.ETH -> BalanceRead(eth(a, p))
        Chain.TRON -> tron(a, p)
        Chain.ADA -> BalanceRead(ada(a, p))
    }
    private fun native(a: Account, balance: BigDecimal) = Asset("${a.id}:native", a.id, a.chain, a.chain.symbol, a.chain.title, balance, decimals = a.chain.decimals)
    private fun token(a: Account, id: String, symbol: String, name: String, quantity: BigDecimal, decimals: Int) = Asset("${a.id}:$id", a.id, a.chain, symbol.take(32), name.take(128), quantity, id, decimals)
    suspend fun nextBitcoinReceiveIndex(a: Account, p: Preferences, first: Int, highestKnownUsed: Int = -1): BtcReceiveCandidate {
        require(a.chain == Chain.BTC && first >= 1)
        suspend fun wasUsed(index: Int): Boolean {
            val address = a.receivingAddress(index).address
            var failure: Exception? = null
            var used: Boolean? = null
            for (base in listOf("https://mempool.space/api", "https://blockstream.info/api")) {
                try {
                    val info = JSONObject(http.get("$base/address/$address"))
                    check(info.getString("address") == address) { "BTC provider returned the wrong address" }
                    val confirmed = info.getJSONObject("chain_stats").getLong("tx_count")
                    val pending = info.getJSONObject("mempool_stats").getLong("tx_count")
                    require(confirmed >= 0 && pending >= 0)
                    used = confirmed > 0 || pending > 0
                    break
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
            if (used == null) throw failure ?: IllegalStateException("BTC address history unavailable")
            return used
        }
        var highestUsed = highestKnownUsed
        // Limit consecutive unused addresses so standard gap-limited wallet recovery can find funds.
        for (index in a.receiveIndex downTo maxOf(0, highestKnownUsed + 1)) {
            if (wasUsed(index)) { highestUsed = maxOf(highestUsed, index); break }
            delay(150)
        }
        for (index in first..minOf(MAX_RECEIVE_INDEX, a.discoveryMax(p) - 1)) {
            if (!wasUsed(index)) {
                check(index - highestUsed <= p.scanGap) { "Unused receiving address gap reached" }
                return BtcReceiveCandidate(index, highestUsed)
            }
            highestUsed = index
            delay(150)
        }
        error("Receiving address scan limit reached")
    }
    private suspend fun btc(a: Account, p: Preferences): AccountSnapshot {
        var sum = BigDecimal.ZERO; var capped = false; var highestUsed = -1
        fun confirmedAmount(data: JSONObject) = data.getJSONObject("chain_stats").let { rawAmount((it.getLong("funded_txo_sum") - it.getLong("spent_txo_sum")).toString(), 8) }
        var preferred = "https://mempool.space/api"
        suspend fun addressInfo(address: String): JSONObject {
            var failure: Exception? = null
            for (base in listOf(preferred, "https://mempool.space/api", "https://blockstream.info/api").distinct()) {
                try {
                    val data = JSONObject(http.get("$base/address/$address"))
                    check(data.getString("address") == address) { "BTC provider returned the wrong address" }
                    data.getJSONObject("chain_stats"); data.getJSONObject("mempool_stats")
                    preferred = base
                    return data
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
            throw failure ?: IllegalStateException("BTC providers unavailable")
        }
        if (a.watchOnly) return AccountSnapshot(listOf(native(a, confirmedAmount(addressInfo(a.address)))))
        var nextRequestAt = System.nanoTime(); val covered = mutableSetOf<String>()
        for (branch in 0..1) {
            var gap = 0; var i = 0
            while (continueReceiveDiscovery(gap, i, branch, a, p) && i < a.discoveryMax(p)) {
                val address = AddressCodec.btc(a.publicKey, branch, i++); covered += address
                // Space request starts, counting time already spent waiting on the network.
                val remaining = nextRequestAt - System.nanoTime()
                if (remaining > 0) delay((remaining + 999_999) / 1_000_000)
                nextRequestAt = System.nanoTime() + 150_000_000L
                val data = addressInfo(address)
                val confirmed = data.getJSONObject("chain_stats"); val pending = data.getJSONObject("mempool_stats")
                val used = confirmed.getLong("tx_count") + pending.getLong("tx_count") > 0
                if (branch == 0 && used) highestUsed = i - 1
                gap = if (used) 0 else gap + 1
                // Show confirmed holdings. Pending outgoing/incoming are not silently folded in.
                sum += confirmedAmount(data)
            }
            if (continueReceiveDiscovery(gap, i, branch, a, p)) capped = true
        }
        return AccountSnapshot(listOf(native(a, sum)), scanLimited = capped, highestUsedReceiveIndex = highestUsed, covered = covered)
    }
    private suspend fun eth(a: Account, p: Preferences): AccountSnapshot = coroutineScope {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "eth_getBalance").put("params", JSONArray(listOf(a.address, "latest")))
        val rpcUrl = if (p.alchemyKey.isBlank()) "https://ethereum-rpc.publicnode.com" else {
            require(p.alchemyKey.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid Alchemy key" }
            "https://eth-mainnet.g.alchemy.com/v2/${p.alchemyKey}"
        }
        val nativeBalance = async {
            val data = JSONObject(http.post(rpcUrl, body.toString()))
            check(!data.has("error")) { "Ethereum balance RPC failed" }
            val result = data.getString("result")
            require(result.matches(Regex("0x[0-9a-fA-F]+"))) { "Invalid Ethereum balance response" }
            native(a, BigDecimal(BigInteger(result.substring(2), 16), 18))
        }
        // A token index can report an old positive balance after another deposit.
        val paxgBalance = async {
            try {
                ethPaxg(a, rpcUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val assets = mutableListOf<Asset>()
        var minor: String? = null
        val warnings = mutableListOf<String>()
        try {
            discoverEthTokens(a, p, rpcUrl, assets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val indexError = e.message ?: "Ethereum token query failed"; var priced = true
            // The index is down: read verified contracts directly so common tokens never disappear.
            for ((contract, symbol, decimals) in PriceMapping.ethFallback) {
                if (assets.any { it.contract == contract }) continue
                try {
                    val balance = ethTokenBalance(a, rpcUrl, contract)
                    // An explicit zero replaces a previously cached holding that has been spent.
                    assets += token(a, contract, symbol, symbol, BigDecimal(balance, decimals), decimals)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { priced = false }
            }
            if (priced) minor = indexError else warnings += indexError
        }

        assets.add(0, nativeBalance.await())
        val paxg = paxgBalance.await()
        if (paxg == null) {
            warnings += "PAXG balance RPC unavailable"
        } else {
            assets.removeAll { it.contract == ETH_PAXG_CONTRACT }
            // An explicit zero must override a prior balance even during partial discovery.
            if (paxg.quantity.signum() > 0 || warnings.isNotEmpty() || minor != null) assets += paxg
        }
        AccountSnapshot(
            assets,
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("\n"),
            minor = minor,
            complete = warnings.isEmpty() && minor == null
        )
    }

    private suspend fun ethPaxg(a: Account, rpcUrl: String) = token(a, ETH_PAXG_CONTRACT, "PAXG", "PAX Gold", BigDecimal(ethTokenBalance(a, rpcUrl, ETH_PAXG_CONTRACT), 18), 18)
    private suspend fun ethTokenBalance(a: Account, rpcUrl: String, contract: String): BigInteger {
        require(a.address.matches(Regex("0x[0-9a-fA-F]{40}")))
        val call = JSONObject()
            .put("to", contract)
            .put("data", "0x70a08231" + a.address.substring(2).lowercase().padStart(64, '0'))
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1)
            .put("method", "eth_call").put("params", JSONArray().put(call).put("latest"))
        val result = JSONObject(http.post(rpcUrl, body.toString())).getString("result")
        require(result.matches(Regex("0x[0-9a-fA-F]{64}"))) { "Invalid token balance response" }
        return BigInteger(result.substring(2), 16)
    }

    private suspend fun discoverEthTokens(a: Account, p: Preferences, rpcUrl: String, assets: MutableList<Asset>) {
        if (p.alchemyKey.isNotBlank()) {
            require(p.alchemyKey.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid Alchemy key" }
            var pageKey: String? = null; var page = 0
            do {
                check(++page <= 100) { "Alchemy token pagination limit reached" }
                val options = JSONObject().apply { if (pageKey != null) put("pageKey", pageKey) }
                val request = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "alchemy_getTokenBalances").put("params", JSONArray().put(a.address).put("erc20").put(options))
                val response = JSONObject(http.post(rpcUrl, request.toString())).getJSONObject("result")
                val tokens = response.getJSONArray("tokenBalances")
                for (i in 0 until tokens.length()) {
                    val entry = tokens.getJSONObject(i); check(entry.isNull("error")) { "Token balance query failed" }
                    val balance = BigInteger(entry.getString("tokenBalance").removePrefix("0x"), 16)
                    val contract = entry.getString("contractAddress").lowercase()
                    if (contract == ETH_PAXG_CONTRACT) {
                        assets += token(a, contract, "PAXG", "PAX Gold", BigDecimal(balance, 18), 18)
                        continue
                    }
                    val metaRequest = JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "alchemy_getTokenMetadata").put("params", JSONArray().put(contract))
                    val meta = JSONObject(http.post(rpcUrl, metaRequest.toString())).getJSONObject("result")
                    val decimals = meta.getInt("decimals")
                    assets += token(a, contract, meta.optString("symbol", "TOKEN"), meta.optString("name", "Token"), rawAmount(balance.toString(), decimals), decimals)
                }
                pageKey = response.optString("pageKey").takeIf { it.isNotBlank() }
            } while (pageKey != null)
            return
        }
        var url: String? = "https://eth.blockscout.com/api/v2/addresses/${a.address}/tokens?type=ERC-20"
        var pages = 0
        while (url != null) {
            check(++pages <= 100) { "Token pagination limit reached" }
            val response = JSONObject(http.get(url)); val tokens = response.getJSONArray("items")
            for (i in 0 until tokens.length()) {
                val row = tokens.getJSONObject(i); val t = row.getJSONObject("token")
                if (t.optString("type") != "ERC-20") continue
                val decimals = t.optString("decimals").toIntOrNull() ?: error("Token decimals unavailable")
                assets += token(a, t.getString("address_hash").lowercase(), t.optString("symbol", "TOKEN"), t.optString("name", "Token"), rawAmount(row.getString("value"), decimals), decimals)
            }
            val next = response.optJSONObject("next_page_params")
            url = if (next == null) null else {
                val query = next.keys().asSequence().map { java.net.URLEncoder.encode(it, "UTF-8") + "=" + java.net.URLEncoder.encode(next.get(it).toString(), "UTF-8") }.joinToString("&")
                "https://eth.blockscout.com/api/v2/addresses/${a.address}/tokens?type=ERC-20&$query"
            }
        }
    }

    private fun tronHeaders(p: Preferences) = p.tronGridKey.trim().let { if (it.isEmpty()) emptyMap() else mapOf("TRON-PRO-API-KEY" to it) }
    private suspend fun tron(a: Account, p: Preferences): BalanceRead {
        val headers = tronHeaders(p)
        val endpoint = "https://api.trongrid.io/v1/accounts/${a.address}"
        val response = readTronIndex("$endpoint?only_confirmed=true", headers)
        val rows = response.getJSONArray("data")
        check(rows.length() <= 1) { "Unexpected TronGrid account response" }
        // An address without any TRX yet is not listed as an account, but it can already hold tokens.
        val row = if (rows.length() == 0) JSONObject() else rows.getJSONObject(0)
        val assets = mutableListOf(native(a, rawAmount(row.optString("balance", "0"), 6)))
        val warnings = mutableListOf<String>()
        val pending = linkedMapOf<String, String>()
        if (rows.length() == 1) try { assets += tronStaking(a, row, headers) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { warnings += "TRON staking: " + (e.message ?: "query failed") }
        val usdt = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"

        fun readBalances(list: JSONArray) {
            for (i in 0 until list.length()) {
                val balances = list.getJSONObject(i)
                for (contract in balances.keys()) {
                    try {
                        pending[contract] = tronRawBalance(balances, contract)
                    } catch (e: Exception) {
                        warnings += e.message ?: "TRC-20 balance unavailable"
                    }
                }
            }
        }

        var refusal: String? = null
        try {
            val inline = row.optJSONArray("trc20")
            if (inline != null) {
                readBalances(inline)
            } else {
                var cursor: String? = null
                var pages = 0
                do {
                    check(++pages <= 100) { "TRON token pagination limit reached" }
                    val suffix = cursor?.let { "&fingerprint=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
                    val tokens = readTronIndex("$endpoint/trc20/balance?limit=200$suffix", headers)
                    readBalances(tokens.getJSONArray("data"))
                    val meta = tokens.optJSONObject("meta")
                    cursor = if (meta?.optJSONObject("links")?.optString("next").isNullOrEmpty()) null
                        else meta!!.getString("fingerprint")
                } while (cursor != null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: "TRC-20 balance query failed"
            warnings += reason
            if (e.isTronRequestLimited()) refusal = reason
        }

        pending.remove(usdt)?.let { raw ->
            try {
                assets += token(a, usdt, "USDT", "Tether USD", rawAmount(raw, 6), 6)
            } catch (e: Exception) {
                warnings += e.message ?: "Invalid TRC-20 USDT balance"
            }
        }
        // Tokens other than USDT have no price here, so missing names never change the total.
        val rest = linkedMapOf<String, String>(); var gap: String? = null
        fun list(id: String, raw: String) {
            val meta = synchronized(tronMetadata) { tronMetadata[id] }
            if (meta != null) assets += token(a, id, meta.symbol, meta.name, rawAmount(raw, meta.decimals), meta.decimals)
            // An empty balance is not worth a query; merging clears the row it may have had.
            else if (BigInteger(raw).signum() != 0) rest[id] = raw
        }
        for ((contract, raw) in pending) list(contract, raw)
        val trc10 = row.optJSONArray("assetV2") ?: JSONArray()
        for (i in 0 until trc10.length()) {
            try {
                val entry = trc10.getJSONObject(i)
                list("trc10:" + entry.getString("key"), tronRawBalance(entry, "value"))
            } catch (e: Exception) {
                if (gap == null) gap = e.message ?: "TRC-10 query failed"
            }
        }

        return BalanceRead(AccountSnapshot(
            assets.distinctBy { it.id },
            warning = warnings.distinct().take(3).takeIf { it.isNotEmpty() }?.joinToString("\n"),
            minor = if (rest.isEmpty()) gap else listOfNotNull(refusal, TOKENS_UNREAD).joinToString("\n"),
            complete = warnings.isEmpty() && gap == null && rest.isEmpty(),
            unread = rest.keys.toSet().takeIf { warnings.isEmpty() && gap == null }
        ), if (refusal == null) rest else emptyMap(), gap)
    }

    /** One token at a time, because TronGrid cannot describe several at once. [onBatch] gets the list so far after every ten. */
    suspend fun names(a: Account, p: Preferences, main: BalanceRead, onBatch: suspend (AccountSnapshot) -> Unit = {}): AccountSnapshot {
        val headers = tronHeaders(p); val assets = main.snapshot.assets.toMutableList(); val unread = main.rest.keys.toMutableSet()
        val order = main.rest.entries.partition { it.key !in nameless }.let { (untried, failed) -> untried + failed }
        // A lost connection is worth another try and a broken contract is not, so neither may hide the other.
        var broken = main.gap; var lost: String? = null; var offline = 0; var refused = 0
        fun gap() = listOfNotNull(broken, lost).joinToString("\n").ifEmpty { null }
        fun soFar(minor: String?) = main.snapshot.copy(assets = assets.toList(), minor = minor, complete = minor == null && main.snapshot.warning == null,
            unread = unread.toSet().takeIf { main.snapshot.unread != null })
        for ((index, entry) in order.withIndex()) {
            val (id, raw) = entry
            try {
                val meta = tronMetadata(id) { if (id.startsWith("trc10:")) trc10Meta(id.removePrefix("trc10:"), headers) else trc20Meta(a.address, id, headers) }
                assets += token(a, id, meta.symbol, meta.name, rawAmount(raw, meta.decimals), meta.decimals)
                unread -= id; nameless -= id; offline = 0; refused = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.message ?: "TRON token query failed"
                if (e is IOException) lost = lost ?: reason else broken = broken ?: reason
                // Without a connection every remaining token would wait for its own timeout.
                if (e is IOException && e !is ApiException) { if (++offline == 3) return soFar("$reason\n$TOKENS_UNREAD") }
                else {
                    if (e.isTronRequestLimited()) return soFar("$reason\n$TOKENS_UNREAD")
                    offline = 0; nameless += id
                    // Ten server errors in a row are an outage, not ten broken tokens. Tokens that already failed before are no news.
                    if (e is ApiException && ++refused == 10) return soFar(if (order.drop(index + 1).any { it.key !in nameless }) "$reason\n$TOKENS_UNREAD" else gap())
                }
            }
            if ((index + 1) % 10 == 0 && index + 1 < order.size) onBatch(soFar(TOKENS_UNREAD))
        }
        return soFar(gap())
    }
    private suspend fun trc20Meta(owner: String, contract: String, headers: Map<String, String>): TokenMeta {
        val decimals = BigInteger(tronConstant(owner, contract, "decimals()", headers), 16).checkedInt()
        val symbol = abiString(tronConstant(owner, contract, "symbol()", headers))
        val name = abiString(tronConstant(owner, contract, "name()", headers))
        return TokenMeta(symbol, name, decimals)
    }
    private suspend fun trc10Meta(id: String, headers: Map<String, String>): TokenMeta {
        val result = JSONObject(http.post("https://api.trongrid.io/wallet/getassetissuebyid", JSONObject().put("value", id).toString(), headers))
        check(result.has("name") || result.has("abbr")) { "TRC-10 metadata unavailable" }
        fun decoded(field: String) = runCatching { result.getString(field).unhex().toString(Charsets.UTF_8) }.getOrDefault(id)
        return TokenMeta(decoded("abbr"), decoded("name"), result.optInt("precision", 0))
    }

    /** Staked, unstaking and unclaimed TRX. Stake 1.0 leftovers and TRX whose resources are delegated still belong to the owner. */
    private suspend fun tronStaking(a: Account, row: JSONObject, headers: Map<String, String>): List<Asset> {
        fun JSONArray?.sum(field: String) = this?.let { rows -> (0 until rows.length()).fold(BigInteger.ZERO) { total, i -> total + BigInteger(rows.getJSONObject(i).optString(field, "0")) } } ?: BigInteger.ZERO
        fun JSONObject?.amount(field: String) = BigInteger(this?.optString(field, "0") ?: "0")
        val resource = row.optJSONObject("account_resource")
        val frozen = row.optJSONArray("frozenV2").sum("amount") + row.optJSONArray("frozen").sum("frozen_balance") +
            resource?.optJSONObject("frozen_balance_for_energy").amount("frozen_balance") +
            row.amount("delegated_frozenV2_balance_for_bandwidth") + resource.amount("delegated_frozenV2_balance_for_energy") +
            row.amount("delegated_frozen_balance_for_bandwidth") + resource.amount("delegated_frozen_balance_for_energy")
        val unfreezing = row.optJSONArray("unfrozenV2").sum("unfreeze_amount")
        val result = mutableListOf<Asset>()
        if (frozen.signum() > 0) result += stakingAsset(a, STAKING_FROZEN, rawAmount(frozen.toString(), 6))
        if (unfreezing.signum() > 0) result += stakingAsset(a, STAKING_UNFREEZING, rawAmount(unfreezing.toString(), 6))
        // Only voters earn rewards, so other accounts spend no extra request.
        if ((row.optJSONArray("votes")?.length() ?: 0) > 0) {
            val reward = JSONObject(http.post("https://api.trongrid.io/wallet/getReward", JSONObject().put("address", a.address).put("visible", true).toString(), headers))
            val amount = BigInteger(reward.get("reward").toString())
            if (amount.signum() > 0) result += stakingAsset(a, STAKING_REWARD, rawAmount(amount.toString(), 6))
        }
        return result
    }

    private fun tronRawBalance(row: JSONObject, field: String): String {
        val raw = row.get(field).toString()
        require(raw.matches(Regex("[0-9]+"))) { "Invalid TRON token balance" }
        return raw
    }

    private suspend fun readTronIndex(url: String, headers: Map<String, String>): JSONObject {
        val response = JSONObject(http.get(url, headers))
        if (!response.optBoolean("success", true)) throw ApiException("api.trongrid.io", response.optInt("statusCode", 502))
        return response
    }

    private fun Exception.isTronRequestLimited() = this is ApiException && status in listOf(401, 403, 429)

    private suspend fun tronConstant(owner: String, contract: String, selector: String, headers: Map<String, String>): String {
        val body = JSONObject().put("owner_address", owner).put("contract_address", contract).put("function_selector", selector).put("visible", true)
        val response = JSONObject(http.post("https://api.trongrid.io/wallet/triggerconstantcontract", body.toString(), headers))
        check(response.getJSONObject("result").getBoolean("result")) { "TRON token metadata call failed" }
        return response.getJSONArray("constant_result").getString(0)
    }
    private fun abiString(hex: String): String {
        val bytes = hex.unhex()
        if (bytes.size == 32) return bytes.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
        require(bytes.size >= 64)
        val offset = BigInteger(1, bytes.copyOfRange(0, 32)).checkedInt()
        require(offset >= 32 && offset <= bytes.size - 32)
        val size = BigInteger(1, bytes.copyOfRange(offset, offset + 32)).checkedInt()
        require(size >= 0 && size <= bytes.size - offset - 32)
        return bytes.copyOfRange(offset + 32, offset + 32 + size).toString(Charsets.UTF_8)
    }
    private suspend fun adaKoios(a: Account, p: Preferences): AccountSnapshot {
        val base = "https://api.koios.rest/api/v1"
        if (a.watchOnly) return koiosHoldings(a, base, listOf(a.address), false, -1, null, null)
        val stake = AddressCodec.stake(a.publicKey)
        suspend fun linked(empty: Boolean): Set<String> {
            val discovery = JSONObject().put("_stake_addresses", JSONArray().put(stake)).put("_first_only", false).put("_empty", empty)
            val rows = JSONArray(http.post("$base/account_addresses", discovery.toString()))
            val found = mutableSetOf<String>()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                check(row.getString("stake_address") == stake) { "Cardano provider returned the wrong stake account" }
                val addresses = row.getJSONArray("addresses")
                for (j in 0 until addresses.length()) found += addresses.getString(j)
            }
            return found
        }
        val holding = linked(empty = false)
        // Nothing listed is either an account that was emptied, which still has its used addresses, or one the provider never saw.
        val found = holding.ifEmpty { linked(empty = true) }
        val derived = mutableSetOf<String>(); var highestUsed = -1
        // Never trust an address solely because it reuses this account's stake credential.
        for (branch in 0..1) for (i in 0 until a.discoveryMax(p)) {
            val address = AddressCodec.cardano(a.publicKey, branch, i); derived += address
            if (branch == 0 && address in found) highestUsed = i
        }
        val directScan = found.isEmpty()
        val owned = if (directScan) derived.toList() else found.filter { it in derived }
        return koiosHoldings(a, base, owned, directScan || holding.any { it !in derived }, highestUsed, stake, derived)
    }
    /** Every token page of the addresses was read, so only the rewards can be missing. */
    private fun unreadRewards(warning: String?) = if (warning == null) emptySet() else setOf(STAKING_REWARD)
    private suspend fun koiosHoldings(a: Account, base: String, owned: List<String>, limited: Boolean, highestUsed: Int, stake: String?, covered: Set<String>?): AccountSnapshot {
        var amount = BigDecimal.ZERO
        for (batch in owned.chunked(40)) {
            val body = JSONObject().put("_addresses", JSONArray(batch))
            val info = JSONArray(http.post("$base/address_info", body.toString()))
            val seen = mutableSetOf<String>()
            for (i in 0 until info.length()) {
                val row = info.getJSONObject(i); val address = row.getString("address")
                check(address in batch && seen.add(address)) { "Invalid Cardano address response" }
                amount += rawAmount(row.getString("balance"), 6)
            }
        }
        val assets = mutableListOf(native(a, amount))
        var rewardWarning: String? = null
        try {
            // Delegated ADA stays in the wallet balance; only unwithdrawn rewards are held elsewhere.
            if (stake != null) {
                val info = JSONArray(http.post("$base/account_info", JSONObject().put("_stake_addresses", JSONArray().put(stake)).toString()))
                if (info.length() > 0) {
                    val account = info.getJSONObject(0); check(account.getString("stake_address") == stake) { "Cardano provider returned the wrong stake account" }
                    rawAmount(account.optString("rewards_available", "0"), 6).let { if (it.signum() > 0) assets += stakingAsset(a, STAKING_REWARD, it) }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { rewardWarning = "Cardano rewards: " + (e.message ?: "query failed") }
        try {
            val totals = mutableMapOf<String, BigDecimal>()
            val scales = mutableMapOf<String, Int>()
            for (batch in owned.chunked(40)) {
                val body = JSONObject().put("_addresses", JSONArray(batch))
                var offset = 0
                do {
                    val info = JSONArray(http.post("$base/address_assets?limit=1000&offset=$offset", body.toString()))
                    for (i in 0 until info.length()) {
                        val row = info.getJSONObject(i)
                        check(row.getString("address") in batch) { "Invalid Cardano asset address" }
                        val unit = row.getString("policy_id") + row.getString("asset_name")
                        require(unit.matches(Regex("[0-9a-fA-F]{56,120}")) && unit.length % 2 == 0)
                        val decimals = cardanoDecimals(unit, if (row.isNull("decimals")) null else row.getInt("decimals"))
                        check(scales[unit] == null || scales[unit] == decimals) { "Inconsistent Cardano token decimals" }
                        scales[unit] = decimals
                        totals[unit] = (totals[unit] ?: BigDecimal.ZERO) + rawAmount(row.getString("quantity"), decimals)
                    }
                    offset += info.length()
                    check(offset <= 100_000) { "Cardano token pagination limit reached" }
                } while (info.length() == 1000)
            }
            for ((unit, quantity) in totals) {
                val name = runCatching { unit.drop(56).unhex().toString(Charsets.UTF_8) }.getOrDefault(unit.take(12)).ifBlank { unit.take(12) }
                assets += token(a, unit, name, name, quantity, scales.getValue(unit))
            }
            return AccountSnapshot(assets, scanLimited = limited, warning = rewardWarning, complete = !limited && rewardWarning == null, highestUsedReceiveIndex = highestUsed, unread = unreadRewards(rewardWarning), covered = covered)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { return AccountSnapshot(assets, warning = e.message ?: "Cardano token query failed", scanLimited = limited, complete = false, highestUsedReceiveIndex = highestUsed, covered = covered) }
    }
    private suspend fun ada(a: Account, p: Preferences): AccountSnapshot {
        if (p.blockfrostKey.isBlank()) return adaKoios(a, p)
        val headers = mapOf("project_id" to p.blockfrostKey)
        if (a.watchOnly) return blockfrostHoldings(a, headers, listOf(a.address), false, -1, null, null)
        val stake = AddressCodec.stake(a.publicKey)
        // Stake-linked discovery followed by payment-key validation avoids accepting mangled addresses.
        val derived = mutableSetOf<String>(); val receivingIndices = mutableMapOf<String, Int>()
        for (branch in 0..1) for (i in 0 until a.discoveryMax(p)) {
            val address = AddressCodec.cardano(a.publicKey, branch, i); derived += address
            if (branch == 0) receivingIndices[address] = i
        }
        val found = mutableListOf<String>(); var page = 1; var directScan = false
        try {
            while (true) {
                check(page <= 100) { "Cardano address pagination limit reached" }
                val rows = JSONArray(http.get("https://cardano-mainnet.blockfrost.io/api/v0/accounts/$stake/addresses?count=100&page=${page++}", headers))
                for (i in 0 until rows.length()) found += rows.getJSONObject(i).getString("address")
                if (rows.length() < 100) break
            }
        } catch (e: Exception) {
            // An unregistered stake account may still hold ADA. Only a 404 uses direct scanning.
            if (e.message?.endsWith("HTTP 404") != true) throw e
            directScan = true
            for (branch in 0..1) for (i in 0 until maxOf(p.scanGap, if (branch == 0) a.receiveIndex + 1 else 0)) found += AddressCodec.cardano(a.publicKey, branch, i)
        }
        val owned = found.distinct().filter { it in derived }; val capped = found.any { it !in derived }
        val highestUsed = if (directScan) -1 else found.mapNotNull { receivingIndices[it] }.maxOrNull() ?: -1
        return blockfrostHoldings(a, headers, owned, capped, highestUsed, stake, if (directScan) owned.toSet() else derived)
    }
    private suspend fun blockfrostHoldings(a: Account, headers: Map<String, String>, owned: List<String>, capped: Boolean, highestUsed: Int, stake: String?, covered: Set<String>?): AccountSnapshot {
        var ada = BigDecimal.ZERO; val tokens = mutableMapOf<String, BigDecimal>()
        for (address in owned) {
            val info = try { JSONObject(http.get("https://cardano-mainnet.blockfrost.io/api/v0/addresses/$address", headers)) } catch (e: Exception) { if (e.message?.endsWith("HTTP 404") == true) continue else throw e }
            val amounts = info.getJSONArray("amount")
            for (i in 0 until amounts.length()) { val amount = amounts.getJSONObject(i); val unit = amount.getString("unit"); val q = BigDecimal(amount.getString("quantity")); if (unit == "lovelace") ada += q.movePointLeft(6) else tokens[unit] = (tokens[unit] ?: BigDecimal.ZERO) + q }
        }
        val assets = mutableListOf(native(a, ada)); var warning: String? = null
        if (stake != null) try {
            val account = JSONObject(http.get("https://cardano-mainnet.blockfrost.io/api/v0/accounts/$stake", headers))
            rawAmount(account.optString("withdrawable_amount", "0"), 6).let { if (it.signum() > 0) assets += stakingAsset(a, STAKING_REWARD, it) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if ((e as? ApiException)?.status != 404) warning = "Cardano rewards: " + (e.message ?: "query failed") }
        for ((unit, quantity) in tokens) {
            val info = JSONObject(http.get("https://cardano-mainnet.blockfrost.io/api/v0/assets/$unit", headers))
            val metadata = info.optJSONObject("metadata")
            val decimals = cardanoDecimals(unit, metadata?.optInt("decimals", 0))
            val fallback = runCatching { unit.drop(56).unhex().toString(Charsets.UTF_8) }.getOrDefault(unit.take(12))
            assets += token(a, unit, metadata?.optString("ticker")?.takeIf { it.isNotBlank() } ?: fallback, metadata?.optString("name")?.takeIf { it.isNotBlank() } ?: fallback, quantity.movePointLeft(decimals), decimals)
        }
        return AccountSnapshot(assets, scanLimited = capped, warning = warning, complete = !capped && warning == null, highestUsedReceiveIndex = highestUsed, unread = unreadRewards(warning), covered = covered)
    }
}
