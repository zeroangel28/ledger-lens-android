package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class FailureTests {
    private val languages = listOf("zh-TW", "zh-CN", "en").map(::Strings)
    private val known = mapOf("Unable to resolve host \"mempool.space\": No address associated with hostname" to "networkDown", "BTCUSDT: timeout" to "networkDown", "BTCUSDT: Unable to resolve host \"api.binance.com\"" to "binanceUnavailable",
        "data-api.binance.vision: HTTP 451" to "binanceUnavailable", "api.trongrid.io: HTTP 429 (retry after 30s)" to "tronBusy", "TRON staking: api.trongrid.io: HTTP 429" to "tronBusy", "api.trongrid.io: HTTP 401" to "tronLimited", "api.trongrid.io: HTTP 403" to "tronLimited",
        "eth.blockscout.com: HTTP 403" to "blockscoutDown", "Account balance update in progress" to "accountBusy", "Ledger status 6985" to "problemREJECTED", "mempool.space: HTTP 503" to "failRefused", "api.trongrid.io: HTTP 500" to "failRefused",
        "PAXG balance RPC unavailable" to "failUnknown", "No value for result" to "failUnknown")

    @Test fun plainWordsKeepTheAdviceAndDropTheProvidersText() {
        for (s in languages) {
            for ((error, key) in known) { assertEquals(error, s[key], s.plain(error)); assertFalse(error, s.plain(error).contains(error)) }
            assertEquals(s["networkDown"] + "\n" + s["tronBusy"], s.plain("timeout\nConnection reset\napi.trongrid.io: HTTP 429\nRead timed out"))
            assertEquals(s["networkDown"], s.plain("Read timed out\n$TOKENS_UNREAD")); assertEquals("", s.plain(TOKENS_UNREAD))
        }
        assertEquals("One. Two.", languages[2].sentences("One.", null, "Two.")); assertEquals("一。二。", languages[0].sentences("一。", "二。"))
    }
    @Test fun failureTextsExistInEveryLanguageAndNeverSoundLikeZero() {
        val keys = listOf("syncError", "partialSync", "priceError", "failUnknown", "failRefused", "failNoBalance", "failSomeKept", "failPartKept", "failPriceToo", "failPriceKept", "failPriceNone", "failDetails", "tokenBroken", "tokenUnnamed")
        for (key in keys) for (s in languages) { val text = s[key]; assertNotEquals(key, text); assertTrue(text, text.isNotBlank() && text.none(Char::isDigit)) }
        for (key in listOf("failNoBalance", "failPriceNone", "failUnknown", "syncError", "priceError")) for (word in listOf("保留", "沿用", "kept", "retained")) for (s in languages) assertFalse(s[key], s[key].contains(word))
    }

    private val tron = Account("t", "TRON 1", Chain.TRON, Chain.TRON.path(0), "public", "TOwner", 1)
    private fun word(n: Int) = n.toString(16).padStart(64, '0')
    /** Tokens called B… answer nothing when asked for their decimals, like the contracts found on real accounts. */
    private fun service(vararg ids: String, fail: (String) -> Exception? = { null }) = ChainBalances(object : Http() {
        override suspend fun get(url: String, headers: Map<String, String>) =
            JSONObject().put("data", JSONArray().put(JSONObject().put("balance", 1).put("trc20", JSONArray(ids.map { JSONObject().put(it, "100") })))).toString()
        override suspend fun post(url: String, body: String, headers: Map<String, String>): String {
            val request = JSONObject(body); val id = request.getString("contract_address"); fail(id)?.let { throw it }
            val result = if (request.getString("function_selector") == "decimals()") (if (id.startsWith("B")) "" else word(2)) else word(32) + word(1) + "54".padEnd(64, '0')
            return JSONObject().put("result", JSONObject().put("result", true)).put("constant_result", JSONArray().put(result)).toString()
        }
    })
    private fun minor(vararg ids: String, fail: (String) -> Exception? = { null }) = runBlocking { service(*ids, fail = fail).fetch(tron, Preferences()).minor?.lines().orEmpty() }
    @Test fun aBrokenContractAndALostConnectionNeverHideEachOther() {
        val lost: (String) -> Exception? = { if (it.startsWith("L")) IOException("Read timed out") else null }
        assertEquals(emptyList<String>(), minor("T1", "T2")); val broken = minor("B1", "T1", "B2"); assertEquals(1, broken.size); assertTrue(broken.toString(), isBrokenContract(broken.single()))
        assertEquals(listOf("Read timed out"), minor("L1", "T1", fail = lost)); assertFalse(isBrokenContract("Read timed out"))
        for (order in listOf(arrayOf("B1", "T1", "L1"), arrayOf("L1", "T1", "B1"))) { val both = minor(*order, fail = lost); assertEquals(2, both.size); assertEquals(1, both.count(::isBrokenContract)); assertTrue("Read timed out" in both) }
        for (reason in listOf("api.trongrid.io: HTTP 500", "timeout", "No value for result", TOKENS_UNREAD)) assertFalse(reason, isBrokenContract(reason))
    }
    @Test fun aNewAccountIsBeingReadUntilItsFirstQueryEnds() = runBlocking {
        val fresh = PortfolioState(listOf(tron), mapOf("t" to AccountSnapshot(listOf(nativePlaceholder(tron)), at = 0, complete = false))); assertTrue(fresh.readingBalance("t"))
        val failed = refreshHoldingsSnapshot(tron, fresh.snapshots["t"], 99) { throw IOException("timeout") }; assertFalse(fresh.copy(snapshots = mapOf("t" to failed)).readingBalance("t"))
        assertFalse(EncryptedStore.decode(EncryptedStore.encode(fresh.copy(snapshots = mapOf("t" to failed)))).readingBalance("t")); assertTrue(EncryptedStore.decode(EncryptedStore.encode(fresh)).readingBalance("t"))
        val done = refreshHoldingsSnapshot(tron, fresh.snapshots["t"], 99) { AccountSnapshot(listOf(nativePlaceholder(it).copy(balanceKnown = true))) }; val read = fresh.copy(snapshots = mapOf("t" to done))
        assertFalse(read.readingBalance("t")); assertTrue(read.copy(balanceWork = mapOf("t" to BalanceStage.MAIN)).readingBalance("t")); assertFalse(read.copy(balanceWork = mapOf("t" to BalanceStage.TOKENS)).readingBalance("t"))
    }
    @Test fun namesThatCannotBeSeenAreReplacedByTheContract() {
        val contract = "TXYZabcdefghijklmnopqrstuvwxyz1234"
        for (blank in listOf("", " ", "\u00A0\u3000", "\n\t\u0000", "\u200B\u200D\uFEFF\u2060", "\u00AD\u202E", "\u3164\u2800", "\uFE0F")) {
            for (s in languages) assertEquals(s["tokenUnnamed"], tokenLabel(blank, s)); assertEquals("TXYZab…1234", unnamedContract(blank, contract)); assertNull(unnamedContract(blank, null))
        }
        for (name in listOf("USDT", "幣", "🚀", "A\u200B", ".")) { assertEquals(name, tokenLabel(name, languages[0])); assertNull(unnamedContract(name, contract)) }
        assertEquals("trc10:1000001", unnamedContract("", "trc10:1000001"))
    }
}
