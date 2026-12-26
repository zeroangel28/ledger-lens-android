package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AddressTests {
    private val lower = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"; private val upper = lower.uppercase()
    private fun watched(id: String, address: String, chain: Chain = Chain.BTC) = Account(id, id, chain, "", "", address, 1, watchOnly = true)
    private fun empty(at: Long) = ReceiptLog(emptyList(), at, at)
    /** What the app has after reading a file written by an older version. */
    private fun reopened(state: PortfolioState) = EncryptedStore.decode(EncryptedStore.encode(state)).withNormalizedAddresses()
    private val ledger = JSONArray(javaClass.getResource("/import-vectors.json")!!.readText()).getJSONObject(0).let { Account("ledger", "BTC", Chain.BTC, Chain.BTC.path(0), it.getString("key"), it.getString("address"), 1) }

    @Test fun oneAddressIsTheSameInCapitals() {
        for (address in listOf(lower, "bc1p5d7rjq7g6rdk2yhzks9smlaqtedr4dekq08ge8ztwac72sfr9rusxg3297")) assertEquals(address, normalizeAddress(Chain.BTC, address.uppercase()))
        for ((first, second) in listOf(upper to lower, lower to upper, lower to lower)) {
            val state = PortfolioState(listOf(watched("w", normalizeAddress(Chain.BTC, first))))
            assertTrue("$first then $second", state.hasAddress(Chain.BTC, normalizeAddress(Chain.BTC, second)))
        }
        // A later receiving address of a Ledger account counts too.
        val used = ledger.copy(receiveIndex = 2); assertTrue(PortfolioState(listOf(used)).hasAddress(Chain.BTC, normalizeAddress(Chain.BTC, used.receivingAddress(1).address.uppercase())))
        assertFalse(PortfolioState(listOf(watched("w", lower))).hasAddress(Chain.BTC, ledger.address)); assertFalse(PortfolioState(listOf(watched("w", lower))).hasAddress(Chain.ADA, lower))
    }
    @Test fun caseSensitiveAddressesStayAsTheyAre() {
        val base58 = listOf(Chain.BTC to "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", Chain.BTC to "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", Chain.TRON to TRON_USDT, Chain.ADA to "Ae2tdPwUPEZFRbyhz3cpfC2CumGzNkFBN2L42rcUc2yjQpEkxDbkPodpMAi")
        for ((chain, address) in base58) assertEquals(address, normalizeAddress(chain, address))
        val state = PortfolioState(base58.mapIndexed { i, (chain, address) -> watched("$i", address, chain) }, receipts = mapOf("0" to empty(1))); assertEquals(state, state.withNormalizedAddresses())
    }
    @Test fun accountsStoredInCapitalsMatchAgainWithoutLosingAny() {
        val saved = PortfolioState(listOf(watched("up", upper), watched("low", lower), ledger), snapshots = mapOf("up" to AccountSnapshot(emptyList(), at = 7)), receipts = mapOf("up" to empty(9), "low" to empty(8)))
        val state = reopened(saved)
        assertEquals(listOf("up" to lower, "low" to lower, "ledger" to ledger.address), state.accounts.map { it.id to it.address }); assertEquals(7L, state.snapshots.getValue("up").at)
        // The old answer for "up" was "nothing received" whatever the chain says, so it must be asked again.
        assertEquals(setOf("low"), state.receipts.keys)
        assertTrue(reopened(PortfolioState(listOf(watched("up", upper)))).hasAddress(Chain.BTC, lower))
    }
    @Test fun importingFromLedgerReplacesACopyStoredInCapitals() {
        val state = reopened(PortfolioState(listOf(watched("copy", ledger.address.uppercase()), watched("other", upper), watched("ada", ledger.address, Chain.ADA))))
        assertEquals(setOf("copy"), state.watchedCopies(ledger)); assertEquals(emptySet<String>(), PortfolioState(listOf(ledger)).watchedCopies(ledger))
    }
    @Test fun paymentsAndBalancesOfAnAddressStoredInCapitalsAreFound() = runBlocking {
        fun out(address: String, value: Long) = JSONObject().put("scriptpubkey_address", address).put("value", value)
        fun tx(id: Char, from: String, to: String) = JSONObject().put("txid", id.toString().repeat(64)).put("status", JSONObject().put("confirmed", true).put("block_time", 1_700_000_000))
            .put("vin", JSONArray().put(JSONObject().put("prevout", out(from, 9)))).put("vout", JSONArray().put(out(to, 150_000_000)))
        val stats = JSONObject().put("funded_txo_sum", 150_000_000).put("spent_txo_sum", 0).put("tx_count", 1)
        val http = object : Http() { override suspend fun get(url: String, headers: Map<String, String>): String { assertTrue(url, url.contains(lower))
            return if (url.endsWith("/txs")) JSONArray().put(tx('1', "payer", lower)).put(tx('2', lower, "shop")).toString() else JSONObject().put("address", lower).put("chain_stats", stats).put("mempool_stats", stats).toString() } }
        val account = reopened(PortfolioState(listOf(watched("up", upper)))).accounts.single()
        assertEquals(listOf("1.5"), ReceiptData(http).fetch(account, Preferences(), null, emptyMap(), 5).rows.map { it.amount })
        assertEquals(0, ChainBalances(http).fetch(account, Preferences()).assets.single().quantity.compareTo(java.math.BigDecimal("1.5")))
    }
}
