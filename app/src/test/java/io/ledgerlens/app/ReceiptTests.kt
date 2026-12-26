package io.ledgerlens.app

import io.ledgerlens.app.crypto.*
import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReceiptTests {
    private class FakeHttp(val respond: (String, String?) -> String) : Http() {
        val calls = mutableListOf<String>()
        override suspend fun get(url: String, headers: Map<String, String>): String { calls += url; return respond(url, null) }
        override suspend fun post(url: String, body: String, headers: Map<String, String>): String { calls += url; return respond(url, body) }
    }
    private fun watched(chain: Chain, address: String) = Account(chain.name, "Test", chain, "", "", address, 1, watchOnly = true)
    private fun id(c: Char) = c.toString().repeat(64)
    private fun fetch(http: Http, a: Account, p: Preferences = Preferences(), old: ReceiptLog? = null) = runBlocking { ReceiptData(http).fetch(a, p, old, emptyMap(), 5_000) }

    private fun btcTx(id: String, from: List<Pair<String, Long>>, to: List<Pair<String, Long>>, confirmed: Boolean = true) = JSONObject().put("txid", id)
        .put("status", JSONObject().put("confirmed", confirmed).apply { if (confirmed) put("block_time", 1_700_000_000) })
        .put("vin", JSONArray(from.map { JSONObject().put("prevout", JSONObject().put("scriptpubkey_address", it.first).put("value", it.second)) }))
        .put("vout", JSONArray(to.map { JSONObject().put("scriptpubkey_address", it.first).put("value", it.second) }))

    @Test fun bitcoinCountsOnlyConfirmedPaymentsFromOthers() {
        val rows = JSONArray().put(btcTx(id('1'), listOf("payer" to 9), listOf("mine" to 150_000_000, "payer" to 5, "mine" to 1)))
            .put(btcTx(id('2'), listOf("mine" to 9), listOf("shop" to 5, "mine" to 4)))
            .put(btcTx(id('3'), listOf("payer" to 9), listOf("mine" to 7), confirmed = false))
            .put(btcTx(id('4'), listOf("a" to 9, "b" to 9), listOf("mine" to 100)))
            .put(JSONObject(btcTx(id('5'), emptyList(), listOf("mine" to 50)).toString()).put("vin", JSONArray().put(JSONObject().put("is_coinbase", true).put("prevout", JSONObject.NULL))))
        val log = fetch(FakeHttp { url, _ -> assertTrue(url.endsWith("/address/mine/txs")); rows.toString() }, watched(Chain.BTC, "mine"))
        assertEquals(listOf(id('1'), id('4'), id('5')), log.rows.map { it.txid })
        assertEquals(listOf("1.50000001", "0.000001", "0.0000005"), log.rows.map { it.amount })
        assertEquals(listOf("payer", null, null), log.rows.map { it.sender })
        assertEquals(1_700_000_000_000, log.rows.first().at)
        assertFalse(log.more); assertNull(log.error)
    }
    @Test fun bitcoinFallsBackToTheSecondProviderAndReportsWhenBothFail() {
        val http = FakeHttp { url, _ -> if (url.contains("mempool.space")) throw ApiException("mempool.space", 503) else "[]" }
        assertTrue(fetch(http, watched(Chain.BTC, "mine")).rows.isEmpty())
        assertEquals(2, http.calls.size)
        assertThrows(ApiException::class.java) { fetch(FakeHttp { _, _ -> throw ApiException("blockstream.info", 429) }, watched(Chain.BTC, "mine")) }
    }
    @Test fun ethereumWithoutKeyExplainsItselfAndSendsNoAddress() {
        val http = FakeHttp { _, _ -> error("No request expected") }
        val e = assertThrows(IllegalStateException::class.java) { fetch(http, watched(Chain.ETH, "0x" + "a".repeat(40))) }
        assertEquals(RECEIPT_KEY_NEEDED, e.message); assertTrue(http.calls.isEmpty())
    }
    @Test fun ethereumSkipsFailedTransactionsAndMarksFakeTokens() {
        val own = "0x" + "a".repeat(40); val payer = "0x" + "b".repeat(40); val fake = "0x" + "c".repeat(40)
        fun row(tx: Char, category: String, from: String, value: String, contract: String? = null, symbol: String = "ETH", decimal: String? = "0x12") = JSONObject().put("hash", "0x" + id(tx)).put("category", category).put("from", from).put("to", own).put("asset", symbol)
            .put("rawContract", JSONObject().put("value", value).put("address", contract ?: JSONObject.NULL).put("decimal", decimal ?: JSONObject.NULL)).put("metadata", JSONObject().put("blockTimestamp", "2026-01-02T03:04:05.000Z"))
        val transfers = JSONArray().put(row('1', "external", payer, "0xde0b6b3a7640000")).put(row('2', "external", payer, "0xde0b6b3a7640000")).put(row('3', "erc20", payer, "0xf4240", ETH_USDT, "FAKE NAME", "0x6"))
            .put(row('4', "erc20", payer, "0xf4240", fake, "USDT\n", "0x6")).put(row('5', "external", own, "0x1")).put(row('6', "erc20", payer, "0x1", fake, "ODD", null))
        val http = FakeHttp { _, body -> val rpc = JSONObject(body!!)
            when (rpc.getString("method")) {
                "alchemy_getAssetTransfers" -> { assertEquals(own, rpc.getJSONArray("params").getJSONObject(0).getString("toAddress")); JSONObject().put("result", JSONObject().put("transfers", transfers).put("pageKey", "")).toString() }
                else -> JSONObject().put("result", JSONObject().put("status", if (rpc.getJSONArray("params").getString(0).endsWith("1")) "0x1" else "0x0")).toString()
            } }
        val rows = fetch(http, watched(Chain.ETH, own), Preferences(alchemyKey = "key")).rows
        assertEquals(listOf("ETH", "USDT", "USDT"), rows.map { it.symbol })
        assertEquals(listOf(true, true, false), rows.map { it.verified })
        assertEquals(listOf("1", "1", "1"), rows.map { it.amount })
        // A stored receipt already proved that its transaction succeeded.
        http.calls.clear(); fetch(http, watched(Chain.ETH, own), Preferences(alchemyKey = "key"), ReceiptLog(rows)); assertEquals(2, http.calls.size)
    }
    @Test fun tronReadsNativeAndTokenPaymentsButNotApprovalsOrFailures() {
        val own = base58Check(byteArrayOf(0x41) + ByteArray(20) { 1 }); val payer = base58Check(byteArrayOf(0x41) + ByteArray(20) { 2 })
        fun native(tx: Char, from: String, amount: Long, ret: String = "SUCCESS", type: String = "TransferContract") = JSONObject().put("txID", id(tx)).put("block_timestamp", 1000L).put("ret", JSONArray().put(JSONObject().put("contractRet", ret)))
            .put("raw_data", JSONObject().put("contract", JSONArray().put(JSONObject().put("type", type).put("parameter", JSONObject().put("value", JSONObject().put("amount", amount).put("owner_address", base58Decode(from).hex()).put("to_address", base58Decode(own).hex()))))))
        fun token(tx: Char, type: String, value: String, contract: String) = JSONObject().put("transaction_id", id(tx)).put("block_timestamp", 2000L).put("type", type).put("from", payer).put("to", own).put("value", value).put("token_info", JSONObject().put("address", contract).put("decimals", 6).put("symbol", "USDT"))
        val http = FakeHttp { url, _ -> assertTrue(url.contains("only_to=true&only_confirmed=true"))
            val rows = if (url.contains("trc20")) JSONArray().put(token('5', "Transfer", "2500000", TRON_USDT)).put(token('6', "Approval", "9", TRON_USDT)).put(token('7', "Transfer", "0", TRON_USDT)).put(token('8', "Transfer", "1000000", payer))
                else JSONArray().put(native('1', payer, 1_500_000)).put(native('2', payer, 9, ret = "REVERT")).put(native('3', own, 9)).put(native('4', payer, 9, type = "TriggerSmartContract"))
            JSONObject().put("success", true).put("data", rows).put("meta", JSONObject().put("links", JSONObject().put("next", "more"))).toString() }
        val log = fetch(http, watched(Chain.TRON, own))
        assertEquals(listOf("2.5 USDT true", "1 USDT false", "1.5 TRX true"), log.rows.map { "${it.amount} ${it.symbol} ${it.verified}" })
        assertEquals(setOf(payer), log.rows.map { it.sender }.toSet()); assertTrue(log.more)
        assertThrows(ApiException::class.java) { fetch(FakeHttp { _, _ -> """{"success":false,"statusCode":429}""" }, watched(Chain.TRON, own)) }
    }
    @Test fun cardanoSkipsOwnSpendingAndDownloadsStoredTransactionsOnlyOnce() {
        fun side(address: String, ada: String, tokens: JSONArray = JSONArray()) = JSONObject().put("payment_addr", JSONObject().put("bech32", address)).put("value", ada).put("asset_list", tokens)
        val night = JSONArray().put(JSONObject().put("policy_id", NIGHT_UNIT.take(56)).put("asset_name", NIGHT_UNIT.drop(56)).put("decimals", 6).put("quantity", "7000000"))
        val txs = mapOf(id('1') to JSONObject().put("tx_hash", id('1')).put("inputs", JSONArray().put(side("payer", "9"))).put("outputs", JSONArray().put(side("mine", "1200000", night)).put(side("payer", "3"))),
            id('2') to JSONObject().put("tx_hash", id('2')).put("inputs", JSONArray().put(side("mine", "9"))).put("outputs", JSONArray().put(side("mine", "5"))))
        val http = FakeHttp { url, body -> if (url.contains("address_txs")) JSONArray(txs.keys.map { JSONObject().put("tx_hash", it).put("block_time", 1_700_000_000) }).toString()
            else { val asked = JSONObject(body!!).getJSONArray("_tx_hashes"); JSONArray((0 until asked.length()).map { txs.getValue(asked.getString(it)) }).toString() } }
        val log = fetch(http, watched(Chain.ADA, "mine"))
        assertEquals(listOf("1.2 ADA", "7 NIGHT"), log.rows.map { it.amount + " " + it.symbol }); assertTrue(log.rows.all { it.verified && it.sender == "payer" })
        val bodies = mutableListOf<String>()
        val again = fetch(FakeHttp { url, body -> if (url.contains("tx_info")) bodies += body!!; http.respond(url, body) }, watched(Chain.ADA, "mine"), old = log)
        assertEquals(log.rows, again.rows); assertEquals(1, bodies.size); assertFalse(bodies.single().contains(id('1')))
    }
    @Test fun blockfrostIgnoresCollateralAndReferenceInputs() {
        fun side(address: String, unit: String, quantity: String, flag: String? = null) = JSONObject().put("address", address).put("amount", JSONArray().put(JSONObject().put("unit", unit).put("quantity", quantity))).apply { if (flag != null) put(flag, true) }
        val unit = "a".repeat(56) + "544f4b"
        val tx = JSONObject().put("hash", id('1')).put("inputs", JSONArray().put(side("payer", "lovelace", "9")).put(side("mine", "lovelace", "9", "reference")).put(side("mine", "lovelace", "9", "collateral")))
            .put("outputs", JSONArray().put(side("mine", "lovelace", "2000000")).put(side("mine", unit, "150")).put(side("mine", "lovelace", "8000000", "collateral")))
        val http = FakeHttp { url, _ -> when { url.contains("/transactions?") -> JSONArray().put(JSONObject().put("tx_hash", id('1')).put("block_time", 1_700_000_000)).toString(); url.endsWith("/utxos") -> tx.toString(); url.endsWith("/assets/$unit") -> """{"metadata":{"decimals":2}}"""; else -> error(url) } }
        val rows = fetch(http, watched(Chain.ADA, "mine"), Preferences(blockfrostKey = "k")).rows
        assertEquals(listOf("2 ADA true", "1.5 TOK false"), rows.map { "${it.amount} ${it.symbol} ${it.verified}" })
    }
    @Test fun partialListingsKeepOlderRowsAndCompleteOnesReplaceThem() {
        fun row(tx: Char, at: Long) = Receipt(id(tx), "a", Chain.BTC, "BTC", "1", at)
        val old = ReceiptLog(listOf(row('2', 20), row('1', 10)))
        assertEquals(listOf(30L, 20L, 10L), mergeReceipts(ReceiptLog(listOf(row('3', 30), row('2', 20)), more = true), old).rows.map { it.at })
        assertEquals(listOf(30L), mergeReceipts(ReceiptLog(listOf(row('3', 30))), old).rows.map { it.at })
        val many = mergeReceipts(ReceiptLog((1..RECEIPT_LIMIT + 5).map { row('1', it.toLong()).copy(txid = "$it") }), null)
        assertEquals(RECEIPT_LIMIT, many.rows.size); assertTrue(many.more); assertEquals(RECEIPT_LIMIT + 5L, many.rows.first().at)
    }
    @Test fun openingThePageReusesRecentResults() {
        assertTrue(receiptsDue(null, 0)); assertFalse(receiptsDue(ReceiptLog(attemptedAt = 1000), 500_000)); assertTrue(receiptsDue(ReceiptLog(attemptedAt = 1000), 700_000))
        assertTrue(receiptsDue(ReceiptLog(attemptedAt = 1000, error = "x"), 70_000)); assertTrue(receiptsDue(ReceiptLog(attemptedAt = 1000, error = RECEIPT_KEY_NEEDED), 1001)); assertTrue(receiptsDue(ReceiptLog(attemptedAt = 9000), 1000))
    }
    @Test fun receiptsAndColorChoiceSurviveStorageAndOldFilesStillOpen() {
        val receipt = Receipt(id('1'), "a", Chain.TRON, "USDT", "2.5", 7, "payer", TRON_USDT)
        val state = PortfolioState(preferences = Preferences(redUp = false), receipts = mapOf("a" to ReceiptLog(listOf(receipt, receipt.copy(sender = null, contract = null)), 5, 6, "failed", true)))
        val json = JSONObject(EncryptedStore.encode(state).toString())
        assertEquals(state.receipts, EncryptedStore.decode(json).receipts); assertFalse(EncryptedStore.decode(json).preferences.redUp)
        json.getJSONObject("receipts").getJSONObject("a").getJSONArray("rows").getJSONObject(0).put("chain", "DOGE")
        assertTrue(EncryptedStore.decode(json).receipts.isEmpty())
        json.remove("receipts"); json.getJSONObject("preferences").remove("redUp")
        val old = EncryptedStore.decode(json); assertTrue(old.receipts.isEmpty()); assertTrue(old.preferences.redUp)
    }
}
