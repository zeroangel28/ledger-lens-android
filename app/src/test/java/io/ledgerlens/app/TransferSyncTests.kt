package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TransferSyncTests {
    private fun sent(id: String, status: TransferStatus = TransferStatus.PENDING, chain: Chain = Chain.TRON, error: String? = null) = TransferRecord(id, "a", chain, chain.symbol, "to", "1", status, 1, error = error)
    private class Rig(records: List<TransferRecord>, minVisibleMs: Long = 0) {
        val state = MutableStateFlow(PortfolioState(transfers = records)); val asked = mutableListOf<String>(); val messages = mutableListOf<String>(); var saves = 0; var now = 1_000_000L
        var status: suspend (TransferRecord) -> TransferStatus = { TransferStatus.CONFIRMED }; var save: () -> Unit = { saves++ }
        val sync = TransferSync(state, { asked += it.txid; status(it) }, { save() }, { messages += it }, minVisibleMs) { now }
        fun record(id: String) = state.value.transfers.single { it.txid == id }
    }

    @Test fun aManualQueryShowsAtOnceAndAnAutomaticOneNever() = both { scope ->
        val r = Rig(listOf(sent("1"))); val gate = Gate(); var visible = true; r.status = { visible = r.state.value.transferWork; gate.pass(); TransferStatus.PENDING }
        scope.launch { r.sync.check(false) }; until("automatic") { gate.reached }; assertFalse(visible); assertFalse(r.state.value.transferWork); gate.open(); settle(); assertEquals(1, r.saves)
        val again = Gate(); r.status = { visible = r.state.value.transferWork; again.pass(); TransferStatus.CONFIRMED }
        scope.launch { r.sync.check(true) }; until("manual") { again.reached }; assertTrue(visible)
        scope.launch { r.sync.check(true) }; settle(); again.open(); until("end") { !r.state.value.transferWork }; settle()
        assertEquals(listOf("1", "1"), r.asked); assertEquals(TransferStatus.CONFIRMED, r.record("1").status)
    }
    @Test fun pressingDuringAnAutomaticRoundWaitsAndSkipsWhatIsAlreadyNew() = both { scope ->
        val r = Rig(listOf(sent("1"), sent("2"), sent("3"))); val gate = Gate(); r.status = { if (it.txid == "1") gate.pass(); TransferStatus.PENDING }
        scope.launch { r.sync.check(false) }; until("automatic") { gate.reached }
        scope.launch { r.sync.check(true) }; until("shown") { r.state.value.transferWork }; assertEquals(listOf("1"), r.asked)
        gate.open(); until("end") { !r.state.value.transferWork }
        // The first query was already running when the button was pressed, so its answer may be older than the press.
        assertEquals(listOf("1", "2", "3", "1"), r.asked)
    }
    @Test fun aFailedQueryKeepsTheTransactionAndExplainsItself() = both { scope ->
        val records = listOf(sent("1", TransferStatus.SUBMITTING), sent("2"), sent("3", TransferStatus.UNKNOWN, error = "broadcast timed out")); val r = Rig(records)
        r.status = { throw IOException("offline") }; r.sync.check(false); assertEquals(records.map { it.copy(error = "offline") }, r.state.value.transfers); assertTrue(r.state.value.transferErrors.isEmpty())
        r.sync.check(true); assertEquals(records.map { it.copy(error = "offline") }, r.state.value.transfers); assertEquals(records.associate { it.txid to "offline" }, r.state.value.transferErrors); assertFalse(r.state.value.transferWork)
        r.now += 60_000; r.status = { if (it.txid == "1") TransferStatus.PENDING else throw IOException("still offline") }; r.sync.check(false)
        assertEquals(mapOf("2" to "offline", "3" to "offline"), r.state.value.transferErrors); assertEquals(TransferStatus.PENDING, r.record("1").status); assertNull(r.record("1").error)
        r.status = { it.status }; r.sync.check(true); assertTrue(r.state.value.transferErrors.isEmpty()); assertEquals(TransferStatus.UNKNOWN, r.record("3").status); assertNull(r.record("2").error)
        // A failure of the round that was already running counts too, because the user is watching by then.
        val gate = Gate(); val late = Rig(listOf(sent("1"))); late.status = { gate.pass(); throw IOException("offline") }; val auto = scope.launch { late.sync.check(false) }; until("automatic") { gate.reached }
        scope.launch { late.sync.check(true) }; until("shown") { late.state.value.transferWork }; gate.open(); auto.join(); until("end") { !late.state.value.transferWork }; assertEquals(mapOf("1" to "offline"), late.state.value.transferErrors)
    }
    @Test fun automaticRoundsKeepTheirIntervalAndLimit() = runBlocking {
        val r = Rig(listOf(sent("t"), sent("a", chain = Chain.ADA), sent("done", TransferStatus.CONFIRMED), sent("bad", TransferStatus.FAILED))); r.status = { it.status }
        suspend fun after(ms: Long): List<String> { r.now += ms; r.asked.clear(); r.sync.check(false); return r.asked.toList() }
        assertEquals(listOf("t", "a"), after(0)); assertEquals(emptyList<String>(), after(29_999)); assertEquals(listOf("t"), after(1)); assertEquals("the longest wait first", listOf("a", "t"), after(30_000))
        r.asked.clear(); r.sync.check(true); assertEquals(setOf("t", "a"), r.asked.toSet())
        val many = Rig((1..25).map { sent("$it") }); many.status = { it.status }; many.sync.check(false); assertEquals(20, many.asked.size); many.asked.clear(); many.sync.check(true); assertEquals(20, many.asked.size)
        // Two automatic rounds never overlap.
        val slow = Rig(listOf(sent("1"))); val gate = Gate(); slow.status = { gate.pass(); it.status }; val first = launch { slow.sync.check(false) }; until("round") { gate.reached }; slow.now += 60_000; slow.sync.check(false); assertEquals(1, slow.asked.size); gate.open(); first.join()
    }
    @Test fun aStatusThatFailsAtOnceIsStillVisibleAndSavedFirst() = runBlocking {
        val r = Rig(listOf(sent("1")), minVisibleMs = 300); r.status = { throw IOException("offline") }; val started = System.nanoTime(); val job = launch { r.sync.check(true) }
        soon { r.saves == 1 }; assertTrue(r.state.value.transferWork); assertEquals(mapOf("1" to "offline"), r.state.value.transferErrors)
        r.now += 60_000; r.sync.check(false); assertEquals(2, r.asked.size) // waiting to be seen does not block the next round
        job.join(); assertTrue(System.nanoTime() - started >= 299_000_000); assertFalse(r.state.value.transferWork)
        val left = launch { r.sync.check(true) }; soon { r.state.value.transferWork }; left.cancel(); left.join(); assertFalse(r.state.value.transferWork)
        r.save = { throw IOException("disk full") }; r.sync.check(true); assertEquals(listOf("disk full"), r.messages); assertFalse(r.state.value.transferWork)
    }

    @Test fun refreshButtonOffersOnlyWhatTheSelectedRowsCanStart() {
        val tron = Account("t", "T", Chain.TRON, "", "", "a", 1); val btc = tron.copy(id = "b", chain = Chain.BTC); val eth = tron.copy(id = "e", chain = Chain.ETH)
        val receipts = mapOf("idle" to PortfolioState(listOf(tron, eth)), "running" to PortfolioState(listOf(tron), receiptWork = setOf("t")), "none" to PortfolioState(), "keyless" to PortfolioState(listOf(eth)))
        val open = listOf(sent("1", TransferStatus.UNKNOWN)); val transfers = mapOf<String, (PortfolioState) -> PortfolioState>("open" to { it.copy(transfers = open) },
            "settled" to { it.copy(transfers = listOf(sent("1", TransferStatus.CONFIRMED), sent("2", TransferStatus.FAILED))) }, "running" to { it.copy(transfers = open, transferWork = true) })
        for (kind in listOf("all", "received", "sent")) for ((r, base) in receipts) for ((t, with) in transfers)
            assertEquals("$kind $r $t", ActivityRefresh(kind != "sent" && r == "idle", kind != "received" && t == "open"), activityRefresh(with(base), kind, null))
        for (status in unresolved) assertTrue(activityRefresh(PortfolioState(transfers = listOf(sent("1", status))), "sent", null).transfers)
        val mixed = PortfolioState(listOf(tron, btc, eth), receiptWork = setOf("t"), transfers = open)
        assertEquals(ActivityRefresh(true, true), activityRefresh(mixed, "all", null)); assertEquals(ActivityRefresh(false, true), activityRefresh(mixed, "all", "TRON"))
        assertEquals(ActivityRefresh(true, false), activityRefresh(mixed, "all", "BTC")); assertEquals(ActivityRefresh(false, false), activityRefresh(mixed, "all", "ETH"))
        assertEquals(ActivityRefresh(true, false), activityRefresh(mixed.copy(preferences = Preferences(alchemyKey = "key")), "all", "ETH"))
    }
}
