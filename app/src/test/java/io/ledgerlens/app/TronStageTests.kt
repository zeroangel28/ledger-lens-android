package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal

/** The main balances come from the first answer; token names follow one by one. */
class TronStageTests {
    private val tron = Account("t", "TRON 1", Chain.TRON, Chain.TRON.path(0), "public", "TOwner", 1)
    private val p = Preferences()
    private fun word(n: Int) = n.toString(16).padStart(64, '0')
    private fun text(s: String) = word(32) + word(s.length) + s.toByteArray().joinToString("") { "%02x".format(it) }.padEnd(64, '0')
    /** [trc20] and [trc10] map token IDs to raw amounts, like TronGrid's account answer. */
    private inner class Grid(var trc20: Map<String, String> = emptyMap(), var trc10: Map<String, String> = emptyMap(), val extra: JSONObject.() -> Unit = {}) : Http() {
        val calls = mutableListOf<String>(); var fail: (String) -> Exception? = { null }
        override suspend fun get(url: String, headers: Map<String, String>): String {
            calls += "account"; fail("account")?.let { throw it }
            val row = JSONObject().put("balance", 2_500_000).put("trc20", JSONArray(trc20.map { (id, raw) -> JSONObject().put(id, raw) }))
                .put("assetV2", JSONArray(trc10.map { (id, raw) -> JSONObject().put("key", id).put("value", raw) })).apply(extra)
            return JSONObject().put("data", JSONArray().put(row)).toString()
        }
        override suspend fun post(url: String, body: String, headers: Map<String, String>): String {
            val request = JSONObject(body)
            val id = when { url.endsWith("getReward") -> "reward"; request.has("value") -> request.getString("value"); else -> request.getString("contract_address") }
            calls += id; fail(id)?.let { throw it }
            if (id == "reward") return """{"reward":700000}"""
            if (request.has("value")) return """{"name":"54657374","abbr":"54","precision":1}"""
            val result = when (request.getString("function_selector")) { "decimals()" -> word(2); "symbol()" -> text("S$id"); else -> text("Name $id") }
            return JSONObject().put("result", JSONObject().put("result", true)).put("constant_result", JSONArray().put(result)).toString()
        }
    }
    private fun tokens(n: Int) = (1..n).associate { "T$it" to "${it}00" }
    private val staked: JSONObject.() -> Unit = { put("frozenV2", JSONArray().put(JSONObject().put("amount", 2_000_000))).put("votes", JSONArray().put(JSONObject().put("vote_count", 1))) }
    private fun AccountSnapshot.amount(contract: String?) = assets.singleOrNull { it.contract == contract }?.quantity

    @Test fun mainBalancesNeedOnlyTheFirstAnswer() = runBlocking {
        val grid = Grid(tokens(12) + (TRON_USDT to "123456789") + ("TEmpty" to "0"), mapOf("1000" to "12"))
        val main = ChainBalances(grid).main(tron, p); val s = main.snapshot
        assertEquals(listOf("account"), grid.calls)
        assertEquals(listOf("TRX", "USDT"), s.assets.map { it.symbol }); assertEquals(BigDecimal("2.500000"), s.amount(null)); assertEquals(BigDecimal("123.456789"), s.amount(TRON_USDT))
        assertFalse(s.complete); assertEquals(TOKENS_UNREAD, s.minor); assertTrue(s.tokensUnread); assertNull(s.warning)
        assertEquals(tokens(12).keys + "trc10:1000", s.unread); assertEquals(s.unread, main.rest.keys); assertEquals("300", main.rest["T3"])
        val voting = Grid(tokens(1), extra = staked); val more = ChainBalances(voting).main(tron, p).snapshot
        assertEquals(listOf("account", "reward"), voting.calls)
        assertEquals(BigDecimal("2.000000"), more.amount(STAKING_FROZEN)); assertEquals(BigDecimal("0.700000"), more.amount(STAKING_REWARD))
        val plain = ChainBalances(Grid(mapOf(TRON_USDT to "1"))).main(tron, p); assertTrue(plain.snapshot.complete); assertTrue(plain.rest.isEmpty())
    }
    @Test fun namesArriveInBatchesOfTenAndEndLikeAFullQuery() = runBlocking {
        val grid = Grid(tokens(23) + (TRON_USDT to "5"), mapOf("1000" to "12", "1001" to "34")); val service = ChainBalances(grid)
        val main = service.main(tron, p); val batches = mutableListOf<AccountSnapshot>(); val last = service.names(tron, p, main) { batches += it }
        assertEquals(1 + 3 * 23 + 2, grid.calls.size)
        assertEquals(listOf(12, 22), batches.map { it.assets.size }); assertEquals(listOf(15, 5), batches.map { it.unread!!.size })
        for (batch in batches) { assertEquals(TOKENS_UNREAD, batch.minor); assertFalse(batch.complete); assertEquals(main.snapshot.at, batch.at) }
        assertTrue(last.complete); assertNull(last.minor); assertEquals(main.snapshot.at, last.at); assertEquals(27, last.assets.size)
        assertEquals(BigDecimal("3.00"), last.amount("T3")); assertEquals(BigDecimal("3.4"), last.amount("trc10:1001")); assertEquals("Name T3", last.assets.single { it.contract == "T3" }.name)
        assertEquals(ChainBalances(Grid(grid.trc20, grid.trc10)).fetch(tron, p).assets, last.assets)
    }
    @Test fun secondRefreshOfAnAccountWithManyTokensNeedsOneRequest() = runBlocking {
        val grid = Grid(tokens(300)); val service = ChainBalances(grid); service.fetch(tron, p); grid.calls.clear()
        val again = service.fetch(tron, p); assertEquals(listOf("account"), grid.calls); assertTrue(again.complete); assertEquals(301, again.assets.size)
    }
    @Test fun namesOnSavedRowsAreReusedAfterAnUpgrade() = runBlocking {
        val first = ChainBalances(Grid(tokens(300), mapOf("1000" to "12"))).fetch(tron, p)
        val saved = PortfolioState(listOf(tron), mapOf("t" to first)); assertTrue(saved.tokenMeta.isEmpty())
        val grid = Grid(tokens(300), mapOf("1000" to "12")); val again = ChainBalances(grid, saved.knownTokens()).fetch(tron, p)
        assertEquals(1, grid.calls.size); assertEquals(first.assets, again.assets)
        assertEquals("NEW", saved.copy(tokenMeta = mapOf("T1" to TokenMeta("NEW", "New", 2))).knownTokens().getValue("T1").symbol)
    }
    @Test fun nameQueriesStopWhenLimitedOrOfflineButSkipABrokenToken() = runBlocking {
        suspend fun read(fail: (String) -> Exception?): Pair<Grid, AccountSnapshot> { val grid = Grid(tokens(9)); grid.fail = fail; return grid to ChainBalances(grid).fetch(tron, p) }
        val (limited, a) = read { if (it == "T3") ApiException("api.trongrid.io", 429) else null }
        assertEquals("T3", limited.calls.last()); assertEquals(listOf(null, "T1", "T2"), a.assets.map { it.contract }); assertFalse(a.complete)
        assertEquals("api.trongrid.io: HTTP 429\n$TOKENS_UNREAD", a.minor); assertEquals(tokens(9).keys - "T1" - "T2", a.unread)
        val (offline, b) = read { if (it in listOf("T2", "T4", "T5", "T6")) IOException("offline") else null }
        assertEquals("T6", offline.calls.last()); assertEquals("offline\n$TOKENS_UNREAD", b.minor); assertEquals(BigDecimal("3.00"), b.amount("T3"))
        val (broken, c) = read { if (it == "T4") IllegalStateException("bad contract") else null }
        assertEquals("T9", broken.calls.last()); assertEquals("bad contract", c.minor); assertFalse(c.tokensUnread); assertFalse(c.complete); assertEquals(setOf("T4"), c.unread); assertEquals(9, c.assets.size)
        // A refused token list is not followed by name queries that would be refused too.
        val paged = Grid(trc10 = mapOf("1000" to "12"), extra = { remove("trc20") }); paged.fail = { if (paged.calls.size == 2) ApiException("api.trongrid.io", 401) else null }
        val d = ChainBalances(paged).fetch(tron, p); assertEquals(2, paged.calls.size); assertNotNull(d.warning); assertTrue(d.tokensUnread); assertNull(d.unread)
    }
    @Test fun tokensThatKeepFailingNeverBlockTheOthers() = runBlocking {
        val down = ApiException("api.trongrid.io", 500); var broken = (1..5).map { "T$it" }.toSet()
        val grid = Grid(tokens(20)); grid.fail = { if (it in broken) down else null }; val service = ChainBalances(grid)
        val first = service.fetch(tron, p); assertFalse(first.tokensUnread); assertEquals(down.message, first.minor); assertFalse(first.complete); assertEquals(broken, first.unread); assertEquals(16, first.assets.size)
        grid.trc20 = mapOf("T1" to "100", "NEW" to "100") + tokens(20); grid.calls.clear()
        val second = service.fetch(tron, p); assertEquals(listOf("account") + List(3) { "NEW" } + broken, grid.calls); assertFalse(second.tokensUnread); assertNotNull(second.amount("NEW"))
        broken = emptySet(); grid.calls.clear(); assertTrue(service.fetch(tron, p).complete); assertEquals(1 + 5 * 3, grid.calls.size)
        // Once read, a token is an ordinary one again.
        grid.calls.clear(); service.fetch(tron, p); assertEquals(listOf("account"), grid.calls)
    }
    @Test fun anOutageStopsAfterTenTokensAndTheNextRefreshGetsPastThem() = runBlocking {
        val broken = (1..12).map { "T$it" }.toSet(); val grid = Grid(tokens(30)); grid.fail = { if (it in broken) ApiException("api.trongrid.io", 500) else null }; val service = ChainBalances(grid)
        val first = service.fetch(tron, p); assertEquals("T10", grid.calls.last()); assertEquals("api.trongrid.io: HTTP 500\n$TOKENS_UNREAD", first.minor); assertEquals(1, first.assets.size)
        val second = service.fetch(tron, p); assertEquals(19, second.assets.size); assertEquals("api.trongrid.io: HTTP 500", second.minor); assertEquals(broken, second.unread)
        // Only known failures are left here, so stopping early hides nothing that was never tried.
        grid.calls.clear(); val third = service.fetch(tron, p); assertEquals(1 + 10, grid.calls.size); assertFalse(third.tokensUnread); assertFalse(third.complete)
        // Lost connections and server errors are counted apart, and any answer shows that the connection works.
        val mixed = Grid(tokens(9)); mixed.fail = { when (it) { "T1", "T2", "T4", "T5" -> IOException("offline"); "T3" -> ApiException("api.trongrid.io", 503); else -> null } }
        val s = ChainBalances(mixed).fetch(tron, p); assertEquals("T9", mixed.calls.last()); assertEquals("offline", s.minor); assertEquals(5, s.assets.size)
    }
    @Test fun spentHoldingsClearAtOnceWhileUnreadTokensStay() = runBlocking {
        val old = ChainBalances(Grid(tokens(2) + (TRON_USDT to "9000000"), extra = staked)).fetch(tron, p)
        val fresh = ChainBalances(Grid(mapOf("T1" to "700"))).main(tron, p).snapshot; assertFalse(fresh.complete)
        val merged = mergeSnapshot(fresh, old)
        for (gone in listOf(TRON_USDT, STAKING_REWARD, STAKING_FROZEN, "T2")) assertEquals(gone, 0, merged.amount(gone)!!.signum())
        assertEquals(BigDecimal("1.00"), merged.amount("T1"))
    }
    @Test fun failedListOrStakingQueryKeepsEveryOldRow() = runBlocking {
        val old = ChainBalances(Grid(tokens(2) + (TRON_USDT to "9000000"), extra = staked)).fetch(tron, p)
        val noList = Grid(extra = { remove("trc20") }); noList.fail = { if (noList.calls.size == 2) IOException("offline") else null }
        val noStaking = Grid(tokens(3), extra = staked); noStaking.fail = { if (it == "reward") IOException("offline") else null }
        for (grid in listOf(noList, noStaking)) {
            val fresh = ChainBalances(grid).main(tron, p).snapshot; assertNull(fresh.unread); assertNotNull(fresh.warning)
            val merged = mergeSnapshot(fresh, old); for (row in old.assets.drop(1)) assertEquals(row.quantity, merged.amount(row.contract))
        }
        val offline = Grid(); offline.fail = { IOException("offline") }
        val kept = refreshHoldingsSnapshot(tron, old, 99) { ChainBalances(offline).main(it, p).snapshot }
        assertEquals(old.assets, kept.assets); assertEquals(old.at, kept.at); assertEquals("offline", kept.error)
    }
    @Test fun valuesAreTheSameBeforeAndAfterNamesAreRead() = runBlocking {
        val grid = Grid(tokens(12) + (TRON_USDT to "50000000"), extra = staked); val service = ChainBalances(grid)
        val main = service.main(tron, p); val last = service.names(tron, p, main); val now = System.currentTimeMillis()
        fun priced(s: AccountSnapshot) = PortfolioState(listOf(tron), dayOpens = mapOf("TRX" to DayOpen(BigDecimal("0.25"), now))).let { it.withBalances(tron, s, now) }
            .let { s2 -> s2.withQuotes(PriceBatch(s2.assets.filter { PriceMapping.symbol(it) != null }.associate { it.id to Quote(if (it.contract == TRON_USDT) BigDecimal.ONE else BigDecimal("0.3"), QuoteState.LIVE, now) }), s2.assets.filter { PriceMapping.symbol(it) != null }, now) }
        val early = priced(main.snapshot); val full = priced(last)
        assertEquals(BigDecimal("51.560000"), early.total.setScale(6)); assertEquals(0, early.total.compareTo(full.total))
        assertNotNull(portfolioDayChange(early)); assertEquals(portfolioDayChange(early), portfolioDayChange(full)); assertEquals(allocation(early), allocation(full))
        fun history(s: PortfolioState) = valuePortfolioHistory(s.countedAssets, emptyMap(), now).map { it.value.stripTrailingZeros() }
        assertEquals(history(early), history(full)); assertEquals(monitoredPriceAssets(early.assets), monitoredPriceAssets(full.assets))
        // Unread names never hold a price, so an incomplete list must not call the total partial, whatever cut it short.
        val limited = priced(last.copy(complete = false, minor = "api.trongrid.io: HTTP 429\n$TOKENS_UNREAD")); val reopened = EncryptedStore.decode(EncryptedStore.encode(early))
        for (s in listOf(early, limited, reopened, full)) { assertTrue(s.valuationComplete); assertEquals(0, s.unknownBalances) }
        assertFalse(priced(main.snapshot.copy(warning = "x")).valuationComplete); assertEquals(1, PortfolioState(listOf(tron), mapOf("t" to AccountSnapshot(listOf(nativePlaceholder(tron)))), Preferences()).unknownBalances)
    }
    @Test fun aListCutShortIsStillKnownToBeIncompleteAfterRestart() = runBlocking {
        val main = ChainBalances(Grid(tokens(3))).main(tron, p).snapshot; val names = (1..600).associate { "T$it" to TokenMeta("S$it", "Name $it", 6) }
        val loaded = EncryptedStore.decode(EncryptedStore.encode(PortfolioState(listOf(tron), mapOf("t" to main), tokenMeta = names)))
        val s = loaded.snapshots.getValue("t"); assertTrue(s.tokensUnread); assertFalse(s.complete); assertNull(s.unread); assertEquals(main.assets, s.assets)
        assertEquals(names, loaded.tokenMeta); assertEquals(names, ChainBalances(Grid(), loaded.knownTokens()).tokenCache)
        val long = Grid(mapOf("T" + "x".repeat(200) to "1")); assertEquals(32, ChainBalances(long).also { it.fetch(tron, p) }.tokenCache.values.single().symbol.length)
    }
}
