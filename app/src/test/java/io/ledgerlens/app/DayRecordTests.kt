package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class DayRecordTests {
    private val taipei = ZoneId.of("Asia/Taipei")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(taipei).toInstant().toEpochMilli()
    private val noon = at("2027-01-02T12:00"); private val yesterday = at("2027-01-01T23:50"); private val today = LocalDate.parse("2027-01-02").toEpochDay()
    private fun account(id: String, chain: Chain, watch: Boolean = false) = Account(id, id, chain, "", "", "address-$id", 1, watchOnly = watch)
    private val eth = account("eth", Chain.ETH); private val tron = account("tron", Chain.TRON)
    private fun live(price: String) = Quote(BigDecimal(price), QuoteState.LIVE, noon)
    private fun coin(a: Account, quantity: String, price: String?) = nativePlaceholder(a).copy(quantity = BigDecimal(quantity), balanceKnown = true, quote = price?.let(::live))
    private fun token(a: Account, symbol: String, contract: String, quantity: String, quote: Quote?) = Asset("${a.id}:$contract", a.id, a.chain, symbol, symbol, BigDecimal(quantity), contract, 6, quote)
    private val junk = Quote(BigDecimal.ZERO, QuoteState.MISSING, noon)
    private fun wallet(ethAt: Long = noon, tronAt: Long = noon) = PortfolioState(listOf(eth, tron), mapOf(
        "eth" to AccountSnapshot(listOf(coin(eth, "2", "2500"), token(eth, "USDT", ETH_USDT, "100", live("1")), token(eth, "GIFT", "0xgift", "999", junk)), at = ethAt),
        "tron" to AccountSnapshot(listOf(coin(tron, "0", "0.3"), token(tron, "USDT", TRON_USDT, "50.5", live("1")), stakingAsset(tron, STAKING_FROZEN, BigDecimal(1000)).copy(quote = live("0.3"))), at = tronAt)))
    private fun amount(expected: String, actual: BigDecimal?) = assertEquals("$expected and $actual", 0, BigDecimal(expected).compareTo(actual!!))

    @Test fun aDayHoldsTheSameTotalAsTheHomePage() {
        val state = wallet(); val record = state.dayRecord(noon, taipei)!!
        assertEquals(today, record.day); assertFalse(record.partial); amount("5450.5", record.value); amount(state.total.toPlainString(), record.value)
        // One row per coin, whatever chain or staking it sits in. Tokens without a price and empty coins are left out.
        assertEquals(listOf("ETH", "TRX", "USDT"), record.holdings.map { it.symbol }); amount("150.5", record.holdings.last().quantity); amount("1000", record.holdings[1].quantity)
        assertNull("only while amounts are in TWD", record.rate)
        val rate = Quote(BigDecimal("32.9"), QuoteState.LIVE, noon); val twd = state.copy(preferences = Preferences(currency = "TWD"), twdRate = rate)
        amount("32.9", twd.dayRecord(noon, taipei)!!.rate); assertNull("an old rate is not the rate of this day", twd.copy(twdRate = rate.copy(state = QuoteState.STALE)).dayRecord(noon, taipei)!!.rate)
    }
    @Test fun oldBalancesAreNeverPassedOffAsToday() {
        assertNull(wallet(yesterday, yesterday).dayRecord(noon, taipei)); assertNull(wallet(0, 0).dayRecord(noon, taipei)); assertNull(PortfolioState().dayRecord(noon, taipei))
        assertTrue("one account is from yesterday", wallet(noon, yesterday).dayRecord(noon, taipei)!!.partial)
        // The day changes at midnight on the phone, not at midnight UTC.
        val late = at("2027-01-02T00:30"); assertEquals(today, wallet(late, late).dayRecord(late, taipei)!!.day); assertNull(wallet(yesterday, yesterday).dayRecord(late, taipei))
        // A watched address only matters when it counts toward the total.
        val w = account("w", Chain.BTC, true); val state = wallet().copy(accounts = listOf(eth, tron, w), snapshots = wallet().snapshots + ("w" to AccountSnapshot(listOf(coin(w, "1", "60000")), at = yesterday)))
        assertFalse(state.dayRecord(noon, taipei)!!.partial); amount("5450.5", state.dayRecord(noon, taipei)!!.value)
        assertTrue(state.copy(preferences = Preferences(countWatched = true)).dayRecord(noon, taipei)!!.partial)
    }
    @Test fun whatIsUnknownIsNotZero() {
        fun with(row: Asset) = wallet().let { it.copy(snapshots = it.snapshots + ("eth" to AccountSnapshot(listOf(row), at = noon))) }.dayRecord(noon, taipei)!!
        // Without any price there is no total yet, and 0 would be wrong.
        assertNull(PortfolioState(listOf(eth), mapOf("eth" to AccountSnapshot(listOf(coin(eth, "2", null)), at = noon))).dayRecord(noon, taipei)); assertEquals(0, PortfolioState(listOf(eth), mapOf("eth" to AccountSnapshot(listOf(coin(eth, "0", "2500")), at = noon))).dayRecord(noon, taipei)!!.value.signum())
        assertNull("one account is empty, the other was never read", PortfolioState(listOf(eth, tron), mapOf("eth" to AccountSnapshot(listOf(coin(eth, "0", "2500")), at = noon), "tron" to AccountSnapshot(listOf(nativePlaceholder(tron)), at = 0))).dayRecord(noon, taipei))
        val unpriced = with(coin(eth, "2", null)); assertTrue(unpriced.partial); unpriced.holdings.single { it.symbol == "ETH" }.let { amount("2", it.quantity); assertNull(it.value) }
        val unread = with(nativePlaceholder(eth)); assertTrue(unread.partial); assertTrue(unread.holdings.none { it.symbol == "ETH" })
        assertTrue(with(coin(eth, "2", "2500").copy(quote = live("2500").copy(state = QuoteState.STALE))).partial)
        // The second account has no price yet: the value has to fit the quantity next to it.
        val more = account("more", Chain.ETH); val two = wallet().let { it.copy(accounts = it.accounts + more, snapshots = it.snapshots + ("more" to AccountSnapshot(listOf(coin(more, "1", null)), at = noon))) }.dayRecord(noon, taipei)!!
        assertTrue(two.partial); two.holdings.first().let { amount("3", it.quantity); amount("7500", it.value) }
        // Left open overnight: the balances are new, the prices and the rate are those of yesterday.
        val overnight = with(coin(eth, "2", "2500").copy(quote = live("2500").copy(at = yesterday))); assertTrue(overnight.partial)
        assertNull(wallet().copy(preferences = Preferences(currency = "TWD"), twdRate = Quote(BigDecimal(33), QuoteState.LIVE, yesterday)).dayRecord(noon, taipei)!!.rate)
        // New balances are saved while their own job is still listed. They are from today, and that is what counts.
        for (stage in BalanceStage.entries) { assertFalse(wallet().copy(balanceWork = mapOf("eth" to stage)).dayRecord(noon, taipei)!!.partial); assertTrue(wallet(yesterday).copy(balanceWork = mapOf("eth" to stage)).dayRecord(noon, taipei)!!.partial) }
    }
    private fun record(day: Long, at: Long, eth: String, partial: Boolean = false, rate: String? = null) = DayRecord(day, at, listOf(DayHolding("ETH", BigDecimal(eth), BigDecimal(eth) * BigDecimal(2500))), partial, rate?.let(::BigDecimal))
    @Test fun theLastCompleteUpdateOfADayIsKept() {
        val first = record(today, noon, "2", rate = "32.9"); val days = listOf(record(today - 3, 1, "1"), first)
        assertNull("prices alone are written every ten minutes", days.keeping(record(today, noon + 30_000, "2.0")))
        val later = days.keeping(record(today, noon + RECORD_EVERY_MS, "2"))!!; assertEquals(2, later.size); assertEquals(noon + RECORD_EVERY_MS, later.last().at); amount("32.9", later.last().rate)
        amount("33", listOf(record(today, noon, "2")).keeping(record(today, noon + 1, "2", rate = "33"))!!.single().rate)
        amount("3", days.keeping(record(today, noon + 1, "3"))!!.last().holdings.single().quantity)
        assertNull("a failed update must not spoil the day", days.keeping(record(today, noon + 3 * RECORD_EVERY_MS, "9", partial = true)))
        val partial = listOf(record(today, noon, "2", partial = true)); assertFalse(partial.keeping(record(today, noon + 1, "2"))!!.single().partial)
        val blank = DayRecord(today, noon, listOf(DayHolding("ETH", BigDecimal(2), null)), true); assertNotNull("its price arrived", listOf(blank).keeping(record(today, noon + 1, "2", partial = true)))
        assertEquals(listOf(today - 3, today - 1, today), days.keeping(record(today - 1, 5, "1"))!!.map { it.day })
        assertEquals("the clock was set back", 5L, days.keeping(record(today, 5, "2"))!!.last().at)
    }
    @Test fun recordsSurviveSavingWithoutTurningUnknownIntoZero() {
        val days = listOf(record(today - 1, 5, "0.000000000000000001", partial = true), DayRecord(today, noon, listOf(DayHolding("NIGHT", BigDecimal("12.5"), null)), rate = BigDecimal("32.9")), DayRecord(today + 1, noon, emptyList()))
        val back = DayRecordStore.decode(JSONObject(DayRecordStore.encode(days.reversed()).toString()))
        assertEquals(days.map { it.day to it.partial }, back.map { it.day to it.partial }); amount("0.000000000000000001", back[0].holdings.single().quantity); assertNull(back[0].rate)
        assertNull(back[1].holdings.single().value); amount("32.9", back[1].rate); assertTrue(back[2].holdings.isEmpty()); assertEquals(0, back[2].value.signum())
    }
    @Test fun rangesCutDaysButNeverInventThem() {
        val date = LocalDate.ofEpochDay(today); val days = listOf(today - 400, today - 20, today - 3, today, today + 2).map { record(it, 1, "1") }
        assertEquals(listOf(today - 3, today), days.within(HistoryRange.WEEK, date).map { it.day }); assertEquals(3, days.within(HistoryRange.HALF_YEAR, date).size); assertEquals(4, days.within(HistoryRange.ALL, date).size)
    }
    @Test fun eachAccountIsReadOnceADayAndAFailureOnlyAgainAfterAnHour() {
        fun due(state: PortfolioState, now: Long = noon) = state.dueToday(now, taipei).map { it.id }
        assertEquals(listOf("eth", "tron"), due(wallet(yesterday, yesterday))); assertEquals(listOf("tron"), due(wallet(noon - 1, yesterday))); assertTrue(due(wallet()).isEmpty())
        val failed = wallet(yesterday, yesterday).let { it.copy(snapshots = it.snapshots + ("eth" to it.snapshots.getValue("eth").copy(lastAttemptAt = noon - 60_000, error = "timeout"))) }
        assertEquals(listOf("tron"), due(failed)); assertEquals(listOf("eth", "tron"), due(failed, noon + DAILY_RETRY_MS))
        // Read or failed shortly before midnight: a new day is a new chance.
        val late = at("2027-01-02T00:15"); assertEquals(listOf("eth", "tron"), due(wallet(yesterday, yesterday).let { it.copy(snapshots = it.snapshots.mapValues { (_, v) -> v.copy(lastAttemptAt = yesterday) }) }, late))
        assertTrue("has its own first query", due(wallet(0, noon)).isEmpty()); assertEquals(listOf("tron"), due(wallet(yesterday, yesterday).copy(balanceWork = mapOf("eth" to BalanceStage.TOKENS))))
        val w = account("w", Chain.BTC, true); val watched = PortfolioState(listOf(w), mapOf("w" to AccountSnapshot(listOf(coin(w, "1", "1")), at = yesterday)))
        assertTrue(due(watched).isEmpty()); assertEquals(listOf("w"), due(watched.copy(preferences = Preferences(countWatched = true))))
    }
    @Test fun sendingDoesNotWaitForAnUpdateNobodyAskedFor() = both { scope ->
        val state = kotlinx.coroutines.flow.MutableStateFlow(wallet(yesterday, yesterday)); val gate = Gate(); var reads = 0
        val sync = BalanceSync(scope, state, { a -> reads++; gate.passBlocking(); BalanceRead(AccountSnapshot(listOf(coin(a, "7", "1")), at = noon)) }, { _, r, _ -> r.snapshot }, { emptyMap() }, {}, { fail(it) }, minVisibleMs = 0)
        sync.start(listOf(eth, tron), automatic = true); until("reading") { reads == 2 }
        assertEquals(setOf("eth", "tron"), state.value.balanceWork.keys); assertFalse(state.value.sendLocked)
        // Asked for by the user in the meantime: now it has to finish first.
        sync.start(listOf(eth)); assertTrue(state.value.sendLocked); assertEquals(setOf("tron"), state.value.yielding)
        sync.cancel(setOf("eth", "tron")); assertFalse(state.value.sendLocked); gate.open(); settle()
        assertEquals("an ended update writes nothing", yesterday, state.value.snapshots.getValue("tron").at); amount("2", state.value.snapshots.getValue("eth").assets.first().quantity)
    }
}
