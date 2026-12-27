package io.ledgerlens.app

import io.ledgerlens.app.crypto.*
import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

/** Amounts that were wrong up to 0.11.1: emptied Cardano accounts, NIGHT without a scale, addresses counted twice, old TWD rates. */
class HoldingsTests {
    private class Fake(val answer: (url: String, body: String) -> String) : Http() {
        val asked = mutableListOf<String>()
        override suspend fun get(url: String, headers: Map<String, String>): String { asked += url; return answer(url, "") }
        override suspend fun post(url: String, body: String, headers: Map<String, String>): String { asked += "$url $body"; return answer(url, body) }
    }
    private val key = "aaaca5e7adc69a03ef1f5c017ed02879e8ca871df028461ed9bf19fb8fa15038b40c44dfd9be08591b62be7f9991c85f812d8196927f3c824d9fcb17d275089e"
    private val stake = AddressCodec.stake(key); private val home = AddressCodec.cardano(key, 0, 0)
    private val ada = Account("ada", "ADA", Chain.ADA, Chain.ADA.path(0), key, home, 1)
    private val foreign = "addr1q9u5vlrf4xkxv2qpwngf6cjhtw542ayty80v8dyr49rf5ewvxwdrt70qlcpeeagscasafhffqsxy36t90ldv06wqrk2qld6xc3"
    private val bob = "addr1vpu5vlrf4xkxv2qpwngf6cjhtw542ayty80v8dyr49rf5eg0yu80w"
    private val few = Preferences(scanMax = 3, scanGap = 2)
    private val btc = JSONArray(javaClass.getResource("/import-vectors.json")!!.readText()).getJSONObject(0).let { Account("btc", "BTC", Chain.BTC, Chain.BTC.path(0), it.getString("key"), it.getString("address"), 1) }
    private fun watched(id: String, address: String, chain: Chain = Chain.BTC) = Account(id, id, chain, "", "", address, 1, watchOnly = true)
    private fun rows(vararg row: Pair<String, Any?>) = JSONArray().put(JSONObject().also { o -> row.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }).toString()

    /** [holding] and [used] are what Koios lists without and with emptied addresses. Null means it never saw the account. */
    private fun koios(holding: List<String>?, used: List<String>? = holding, night: String? = null, decimals: Any? = 6, rewardsFail: Boolean = false, lovelace: String = "0") = Fake { url, body -> when {
        url.endsWith("account_addresses") -> (if (JSONObject(body).getBoolean("_empty")) used else holding)?.let { rows("stake_address" to stake, "addresses" to JSONArray(it)) } ?: "[]"
        url.endsWith("address_info") -> if (used == null) "[]" else rows("address" to home, "balance" to lovelace)
        url.endsWith("account_info") -> if (rewardsFail) throw ApiException("api.koios.rest", 500) else "[]"
        url.contains("address_assets") -> if (night == null) "[]" else rows("address" to home, "policy_id" to NIGHT_UNIT.take(56), "asset_name" to NIGHT_UNIT.drop(56), "decimals" to decimals, "quantity" to night)
        else -> error(url) } }
    private suspend fun read(http: Http, old: AccountSnapshot? = null, p: Preferences = few) = mergeSnapshot(ChainBalances(http).fetch(ada, p), old)
    private fun AccountSnapshot.night() = assets.single { it.contract == NIGHT_UNIT }
    private fun assertAmount(expected: String, actual: BigDecimal) = assertEquals("$expected and $actual", 0, BigDecimal(expected).compareTo(actual))

    @Test fun nothingStaysBehindWhenACardanoAccountIsEmptied() = runBlocking {
        val full = read(koios(listOf(home), night = "5000000", lovelace = "2000000")); assertAmount("5", full.night().quantity)
        val http = koios(null, listOf(home)); val empty = read(http, full)
        assertAmount("0", empty.night().quantity); assertTrue(empty.night().balanceKnown); assertAmount("0", empty.assets.first().quantity)
        // The provider knows the account, so this is a complete answer and not a partial estimate.
        assertTrue(empty.complete); assertFalse(empty.scanLimited); assertEquals(0, empty.highestUsedReceiveIndex)
        assertEquals("only used addresses are asked again", 1, http.asked.count { "address_info" in it }); assertFalse(http.asked.any { AddressCodec.cardano(key, 0, 1) in it })
        // An account with a balance is not asked a second time.
        assertEquals(1, koios(listOf(home)).also { read(it) }.asked.count { "account_addresses" in it })
    }
    @Test fun pastTheScanLimitAMissingTokenIsNeitherItsOldAmountNorZero() = runBlocking {
        val full = read(koios(listOf(home), night = "5000000")).let { it.copy(assets = it.assets.map { a -> a.copy(quote = Quote(BigDecimal.TEN, QuoteState.LIVE, 1)) } + stakingAsset(ada, STAKING_REWARD, BigDecimal(7))) }
        // An address outside the scan uses this stake key, or the provider never saw the account.
        for (http in listOf(koios(listOf(home, foreign)), koios(null, null))) {
            val now = read(http, full); assertTrue(now.scanLimited); assertFalse(now.complete); assertFalse(now.night().balanceKnown); assertEquals("nothing old in the total", 0, now.night().value.signum())
            // Rewards belong to the stake key and not to an address.
            now.assets.single { it.isStaking }.let { assertTrue(it.balanceKnown); assertAmount("0", it.quantity) }
            assertAmount("3", read(koios(listOf(home, foreign), night = "3000000"), now).night().also { assertTrue(it.balanceKnown) }.quantity)
        }
    }
    @Test fun blockfrostFollowsTheSameRulePastTheScanLimit() = runBlocking {
        val full = read(koios(listOf(home), night = "5000000"))
        for ((addresses, limited) in listOf(listOf(home, foreign) to true, listOf(home) to false)) {
            val http = Fake { url, _ -> when {
                "/accounts/" in url && url.contains("/addresses") -> addresses.map { JSONObject().put("address", it) }.let { JSONArray(it).toString() }
                "/accounts/" in url -> """{"withdrawable_amount":"0"}"""
                else -> JSONObject().put("amount", JSONArray()).toString() } }
            val now = read(http, full, few.copy(blockfrostKey = "k")); assertEquals(limited, now.scanLimited); assertEquals(!limited, now.night().balanceKnown); assertEquals(0, now.night().quantity.signum())
        }
    }
    @Test fun unreadRewardsKeepTheirLastAmountButTokensDoNot() = runBlocking {
        val reward = AccountSnapshot(listOf(stakingAsset(ada, STAKING_REWARD, BigDecimal("7"))) + read(koios(listOf(home), night = "5000000")).assets)
        val now = read(koios(listOf(home), rewardsFail = true), reward)
        assertAmount("7", now.assets.single { it.isStaking }.quantity); assertAmount("0", now.night().quantity); assertNotNull(now.warning); assertFalse(now.complete)
        assertAmount("0", read(koios(listOf(home)), reward).assets.single { it.isStaking }.quantity)
    }
    @Test fun unreadTokensKeepTheirLastAmount() = runBlocking {
        val full = read(koios(listOf(home), night = "5000000")); val working = koios(listOf(home))
        val broken = Fake { url, body -> if ("address_assets" in url) throw ApiException("api.koios.rest", 504) else working.answer(url, body) }
        val now = read(broken, full); assertAmount("5", now.night().quantity); assertFalse(now.complete)
    }
    @Test fun nightHasSixDecimalsWhateverTheProviderSays() = runBlocking {
        for (listed in listOf(6, null, 0, 8)) read(koios(listOf(home), night = "1000000", decimals = listed)).night().let { assertAmount("1", it.quantity); assertEquals(6, it.decimals); assertTrue("can be sent, listed as $listed", canTransfer(it)) }
        for (metadata in listOf(JSONObject.NULL, JSONObject(), JSONObject().put("decimals", 6), JSONObject().put("decimals", 0))) {
            val http = Fake { url, _ -> when {
                "/accounts/" in url && url.contains("/addresses") -> rows("address" to home)
                "/accounts/" in url -> """{"withdrawable_amount":"0"}"""
                "/addresses/" in url -> JSONObject().put("amount", JSONArray().put(JSONObject().put("unit", "lovelace").put("quantity", "2000000")).put(JSONObject().put("unit", NIGHT_UNIT).put("quantity", "1000000"))).toString()
                "/assets/" in url -> JSONObject().put("metadata", metadata).toString()
                else -> error(url) } }
            read(http, p = few.copy(blockfrostKey = "k")).night().let { assertAmount("1", it.quantity); assertTrue(canTransfer(it)) }
        }
        // Tokens nobody describes have no decimals on Cardano.
        assertEquals(0, cardanoDecimals("ab".repeat(30), null)); assertEquals(4, cardanoDecimals("ab".repeat(30), 4)); assertEquals(6, cardanoDecimals(NIGHT_UNIT.uppercase(), null))
    }
    @Test fun receivedNightHasSixDecimalsToo() = runBlocking {
        val id = "ab".repeat(32)
        for (listed in listOf(6, null, 0)) {
            val koios = Fake { url, _ -> when {
                "account_addresses" in url -> rows("stake_address" to stake, "addresses" to JSONArray(listOf(home)))
                "address_txs" in url -> rows("tx_hash" to id, "block_time" to 1_700_000_000)
                else -> rows("tx_hash" to id, "inputs" to JSONArray().put(JSONObject().put("payment_addr", JSONObject().put("bech32", bob))),
                    "outputs" to JSONArray().put(JSONObject().put("payment_addr", JSONObject().put("bech32", home)).put("value", "1200000").put("asset_list", JSONArray().put(JSONObject().put("policy_id", NIGHT_UNIT.take(56)).put("asset_name", NIGHT_UNIT.drop(56)).put("quantity", "2500000").put("decimals", listed ?: JSONObject.NULL))))) } }
            assertEquals("listed as $listed", "2.5", ReceiptData(koios).fetch(ada, few, null, emptyMap(), 5).rows.single { it.contract == NIGHT_UNIT }.amount)
        }
    }
    @Test fun aRememberedScaleDoesNotChangeReceivedNight() = runBlocking {
        val id = "cd".repeat(32); val http = Fake { url, _ -> when {
            "/accounts/" in url -> rows("address" to home)
            "/transactions" in url -> rows("tx_hash" to id, "block_time" to 1_700_000_000)
            "/utxos" in url -> JSONObject().put("hash", id).put("inputs", JSONArray().put(JSONObject().put("address", bob))).put("outputs", JSONArray().put(JSONObject().put("address", home).put("amount", JSONArray().put(JSONObject().put("unit", NIGHT_UNIT).put("quantity", "2500000"))))).toString()
            else -> error(url) } }
        assertEquals("2.5", ReceiptData(http).fetch(ada, few.copy(blockfrostKey = "k"), null, mapOf(NIGHT_UNIT to TokenMeta("NIGHT", "NIGHT", 0)), 5).rows.single().amount)
    }
    private fun history(address: String, sats: Long) = JSONObject().put("address", address).put("chain_stats", JSONObject().put("funded_txo_sum", sats).put("spent_txo_sum", 0).put("tx_count", if (sats > 0) 1 else 0))
        .put("mempool_stats", JSONObject().put("funded_txo_sum", 0).put("spent_txo_sum", 0).put("tx_count", 0)).toString()
    private fun bitcoin(vararg paid: String) = Fake { url, _ -> url.substringAfterLast('/').let { history(it, if (it in paid) 10_000_000 else 0) } }
    private fun PortfolioState.priced() = copy(snapshots = snapshots.mapValues { (_, s) -> s.copy(assets = s.assets.map { it.copy(quote = Quote(BigDecimal(100), QuoteState.LIVE, 1)) }) })
    private fun PortfolioState.updated(http: Http, vararg ids: String) = ids.fold(this) { s, id -> s.accounts.first { it.id == id }.let { a -> s.withBalances(a, runBlocking { ChainBalances(http).fetch(a, s.preferences) }) } }.priced()

    @Test fun anAddressOfAnImportedAccountIsCountedOnce() {
        val p = Preferences(scanMax = 30, scanGap = 5, countWatched = true)
        for (place in listOf(0 to 1, 0 to 4, 1 to 0, 1 to 3)) {
            val address = AddressCodec.btc(btc.publicKey, place.first, place.second); val http = bitcoin(address); val state = PortfolioState(listOf(watched("w", address), btc), preferences = p)
            // Whichever is read first, and also when both were stored by an older version.
            for (order in listOf(arrayOf("w", "btc"), arrayOf("btc", "w"))) {
                val now = state.updated(http, *order); assertAmount("10", now.total); assertEquals("btc", now.holder(now.accounts[0])?.id); assertEquals(listOf("btc"), now.countedAccounts.map { it.id })
                assertAmount("10", now.accountValue("w").total!!); assertEquals(now.accounts, EncryptedStore.decode(EncryptedStore.encode(now)).accounts)
                // Without the imported account the address counts again.
                assertAmount("10", now.copy(accounts = now.accounts.filter { it.id == "w" }).total)
            }
        }
    }
    @Test fun anAddressTheQueryDoesNotReachStaysVisible() {
        val p = Preferences(scanMax = 30, scanGap = 5, countWatched = true)
        for (place in listOf(0 to 9, 1 to 9)) {
            val address = AddressCodec.btc(btc.publicKey, place.first, place.second); val far = PortfolioState(listOf(watched("w", address), btc), preferences = p).updated(bitcoin(address), "w", "btc")
            assertAmount("10", far.total); assertNull(far.accounts[0].includedIn)
            // Once more of the wallet is used the query gets there, and then the address is part of the account.
            val bridge = AddressCodec.btc(btc.publicKey, place.first, 4); val near = far.updated(bitcoin(address, bridge), "btc"); assertAmount("20", near.total); assertEquals("btc", near.accounts[0].includedIn)
            assertNull("and back", near.updated(bitcoin(address), "btc").accounts[0].includedIn)
        }
        val others = listOf(watched("a", "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"), watched("b", AddressCodec.btc(btc.publicKey, 0, 1), Chain.ADA)); assertEquals(others, PortfolioState(others + btc, preferences = p).updated(bitcoin(), "btc").accounts.take(2))
        // A query that fails says nothing about addresses.
        val kept = PortfolioState(listOf(watched("w", btc.address).copy(includedIn = "btc"), btc)); assertEquals("btc", kept.withBalances(btc, AccountSnapshot(emptyList(), error = "offline", complete = false)).accounts[0].includedIn)
    }
    @Test fun cardanoAddressesAreCountedOnceUnlessTheTokensWereNotRead() {
        val change = AddressCodec.cardano(key, 1, 2); val state = PortfolioState(listOf(watched("w", change, Chain.ADA), watched("x", foreign, Chain.ADA), ada), preferences = few)
        fun read(http: Http) = state.withBalances(ada, runBlocking { ChainBalances(http).fetch(ada, few) }).accounts
        assertEquals(listOf("ada", null, null), read(koios(listOf(home))).map { it.includedIn })
        // Without the tokens nothing new is taken in, but an address outside the scan is always let go.
        val working = koios(listOf(home)); val noTokens = Fake { url, body -> if ("address_assets" in url) throw ApiException("api.koios.rest", 504) else working.answer(url, body) }
        assertEquals(state.accounts, read(noTokens))
        val marked = state.copy(accounts = state.accounts.map { if (it.watchOnly) it.copy(includedIn = "ada") else it }); val answer = runBlocking { ChainBalances(noTokens).fetch(ada, few) }
        assertEquals(listOf("ada", null, null), marked.withBalances(ada, answer).accounts.map { it.includedIn })
    }
    @Test fun aPaymentIsListedOnce() {
        fun paid(account: String, tx: String, contract: String? = null) = Receipt(tx, account, Chain.BTC, "BTC", "1", 1, contract = contract)
        val w = watched("w", "x").copy(includedIn = "btc"); val state = PortfolioState(listOf(w, btc), receipts = mapOf("w" to ReceiptLog(listOf(paid("w", "a"), paid("w", "old"), paid("w", "a", "token"))), "btc" to ReceiptLog(listOf(paid("btc", "a"), paid("btc", "b")))))
        assertEquals(listOf("w:old:native", "w:a:token", "btc:a:native", "btc:b:native"), state.receivedBy(state.accounts).map { it.id })
        assertEquals(5, state.copy(accounts = listOf(w.copy(includedIn = null), btc)).let { it.receivedBy(it.accounts) }.size)
    }
    @Test fun anOldRateIsNamedOnlyWhileItIsUsed() {
        val old = Quote(BigDecimal(32), QuoteState.STALE, 1); val twd = Preferences(currency = "TWD")
        assertTrue(PortfolioState(preferences = twd, twdRate = old).rateOld)
        assertFalse(PortfolioState(preferences = twd, twdRate = old.copy(state = QuoteState.LIVE)).rateOld)
        assertFalse(PortfolioState(preferences = twd).rateOld); assertFalse(PortfolioState(twdRate = old).rateOld)
        // A saved rate is old until it has been read again.
        assertTrue(EncryptedStore.decode(EncryptedStore.encode(PortfolioState(preferences = twd, twdRate = old.copy(state = QuoteState.LIVE)))).rateOld)
    }
}
