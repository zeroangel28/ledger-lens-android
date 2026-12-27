package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

/** An account is unlocked only when paying twice is ruled out, or when the user takes the decision. */
class UnlockTests {
    private val id = "ab".repeat(32); private val eth = "0x$id"
    private val minute = 60_000L; private val day = 24 * 60 * minute; private val now = System.currentTimeMillis()
    /** Answers by address and request, in the way the public services do. */
    private class Net(val reply: (String, String) -> String?) : Http() {
        val asked = mutableListOf<String>()
        private fun answer(url: String, body: String): String { asked += "$url $body"; return reply(url, body) ?: throw ApiException(url, 404) }
        override suspend fun get(url: String, headers: Map<String, String>) = answer(url, "")
        override suspend fun post(url: String, body: String, headers: Map<String, String>) = answer(url, body)
    }
    private fun record(chain: Chain, age: Long, status: TransferStatus = TransferStatus.UNKNOWN, nonce: Long? = null, validUntil: Long? = null) =
        TransferRecord(if (chain == Chain.ETH) eth else id, "a", chain, chain.symbol, "r", "1", status, now - age, nonce = nonce, validUntil = validUntil)
    private fun Net.status(r: TransferRecord, p: Preferences = Preferences()) = runBlocking { TransactionData(this@status).status(r, "0xsender", p) }

    // TRON
    private fun tron(settledTime: Long, settled: Boolean = false, newest: Boolean = false) = Net { url, _ -> when {
        "getnowblock" in url -> """{"block_header":{"raw_data":{"timestamp":$settledTime}}}"""
        if ("walletsolidity" in url) settled else newest -> """{"id":"$id","blockNumber":7}"""
        else -> "{}"
    } }
    @Test fun tronIsOverOnlyWhenSettledBlocksArePastItsValidity() {
        val end = now - 20 * minute; val r = record(Chain.TRON, 30 * minute, TransferStatus.PENDING, validUntil = end)
        assertEquals(TransferStatus.PENDING, tron(end - 1).status(r)); assertEquals(TransferStatus.PENDING, tron(end + 5 * minute).status(r))
        assertEquals(TransferStatus.EXPIRED, tron(end + 5 * minute + 1).status(r))
        assertEquals("seen in the newest blocks", TransferStatus.PENDING, tron(now, newest = true).status(r))
        assertEquals(TransferStatus.CONFIRMED, tron(now, settled = true).status(r))
        // The time of the phone alone decides nothing.
        assertEquals(TransferStatus.PENDING, tron(end - 1).status(r.copy(createdAt = now - 30 * day)))
    }
    @Test fun youngTransactionsCostNoExtraQuery() {
        for (net in listOf(tron(now + day))) { assertEquals(TransferStatus.PENDING, net.status(record(Chain.TRON, minute, TransferStatus.PENDING, validUntil = 1))); assertEquals(1, net.asked.size) }
        val e = ethereum(9); assertEquals(TransferStatus.PENDING, e.status(record(Chain.ETH, minute, TransferStatus.PENDING, nonce = 5))); assertEquals(1, e.asked.size)
    }
    @Test fun recordsWithoutAnEndWaitADay() {
        for (chain in listOf(Chain.TRON, Chain.ADA)) {
            fun net(time: Long) = if (chain == Chain.TRON) tron(time) else cardano(time)
            val r = record(chain, 30 * day); assertEquals("$chain", TransferStatus.UNKNOWN, net(r.createdAt + day).status(r)); assertEquals("$chain", TransferStatus.EXPIRED, net(r.createdAt + day + 31 * minute).status(r))
        }
    }

    // Cardano
    private fun cardano(tip: Long, confirmations: Int? = null) = Net { url, _ -> when {
        url.endsWith("/tip") -> """[{"abs_slot":1,"block_time":${tip / 1000}}]"""
        url.endsWith("/tx_status") -> """[{"tx_hash":"$id","num_confirmations":$confirmations}]"""
        url.endsWith("/blocks/latest") -> """{"slot":1,"time":${tip / 1000}}"""
        else -> if (confirmations == null) null else """{"hash":"$id"}"""
    } }
    @Test fun cardanoIsOverHalfAnHourAfterItsValidity() {
        val end = (now / 1000 - 3600) * 1000; val r = record(Chain.ADA, 90 * minute, TransferStatus.PENDING, validUntil = end)
        for (p in listOf(Preferences(), Preferences(blockfrostKey = "k"))) {
            assertEquals(TransferStatus.PENDING, cardano(end + 30 * minute).status(r, p)); assertEquals(TransferStatus.EXPIRED, cardano(end + 31 * minute).status(r, p))
            assertEquals(TransferStatus.CONFIRMED, cardano(end + 31 * minute, 3).status(r, p))
        }
    }

    /** The app may sleep between two answers: the transaction went through after the first one. */
    @Test fun nothingIsOverWithoutLookingAgain() {
        for (chain in listOf(Chain.TRON, Chain.ADA)) {
            var timeAsked = false; val end = now - 60 * minute
            val net = Net { url, _ -> when {
                "getnowblock" in url -> { timeAsked = true; """{"block_header":{"raw_data":{"timestamp":$now}}}""" }
                url.endsWith("/tip") -> { timeAsked = true; """[{"block_time":${now / 1000}}]""" }
                url.endsWith("/tx_status") -> """[{"tx_hash":"$id","num_confirmations":${if (timeAsked) 90 else null}}]"""
                else -> if (timeAsked) """{"id":"$id","blockNumber":7}""" else "{}"
            } }
            assertEquals("$chain", TransferStatus.CONFIRMED, net.status(record(chain, 90 * minute, validUntil = end)))
        }
    }

    // Ethereum
    private fun ethereum(next: Int, transaction: String = "null", receipt: String = "null", logs: String = "[]") = Net { _, body -> val q = JSONObject(body); """{"result":""" + when (q.getString("method")) {
        "eth_getTransactionReceipt" -> receipt
        "eth_getTransactionByHash" -> transaction
        "eth_getTransactionCount" -> { assertEquals("""["0xsender","pending"]""", q.getJSONArray("params").toString()); "\"0x%x\"".format(next) }
        "eth_getLogs" -> { assertEquals("0xblock", q.getJSONArray("params").getJSONObject(0).getString("blockHash")); logs }
        else -> error("unexpected")
    } + "}" }
    @Test fun ethereumUnlocksOnlyWhileItsNumberIsFree() {
        val r = record(Chain.ETH, 20 * minute, TransferStatus.PENDING, nonce = 5)
        assertEquals("the next one takes the same number", TransferStatus.RELEASED, ethereum(5).status(r))
        assertEquals("still waiting", TransferStatus.PENDING, ethereum(5, """{"hash":"$eth","blockHash":null}""").status(r))
        assertEquals("the number is used, perhaps by this one", TransferStatus.UNKNOWN, ethereum(6).status(r))
        assertEquals("an earlier number is missing", TransferStatus.UNKNOWN, ethereum(4).status(r))
        assertEquals(TransferStatus.CONFIRMED, ethereum(6, receipt = """{"transactionHash":"$eth","status":"0x1"}""").status(r))
        assertEquals("without a number only the user decides", TransferStatus.UNKNOWN, ethereum(5).status(r.copy(nonce = null)))
        assertEquals(TransferStatus.RELEASED, ethereum(6).status(r.copy(nonce = null, status = TransferStatus.RELEASED)))
    }
    /** The default service answers "no receipt" for every transaction that is a few days old. */
    @Test fun anOldTransactionThatWentThroughIsRecognised() {
        fun mined(gas: Int) = """{"hash":"$eth","blockHash":"0xblock","gas":"0x${gas.toString(16)}"}"""
        val mined = mined(25_200); fun log(tx: String) = """{"transactionHash":"$tx"}"""
        val r = record(Chain.ETH, 30 * day, nonce = 5); assertEquals(TransferStatus.CONFIRMED, ethereum(6, mined).status(r))
        assertEquals("a contract may have turned it down", TransferStatus.UNKNOWN, ethereum(6, mined(40_000)).status(r)); assertEquals("the user has decided", TransferStatus.RELEASED, ethereum(6, mined(40_000)).status(r.copy(status = TransferStatus.RELEASED, nonce = null)))
        assertEquals("unlocked by the app, which was wrong", TransferStatus.UNKNOWN, ethereum(6, mined(40_000)).status(r.copy(status = TransferStatus.RELEASED)))
        val token = r.copy(symbol = "USDT")
        assertEquals(TransferStatus.CONFIRMED, ethereum(6, mined, logs = "[${log("0xother")},${log(eth)}]").status(token))
        assertEquals("in the block, but nothing was moved", TransferStatus.FAILED, ethereum(6, mined, logs = "[${log("0xother")}]").status(token))
        assertEquals("an empty log proves nothing", TransferStatus.UNKNOWN, ethereum(6, mined).status(token))
    }

    // Bitcoin
    private fun bitcoin(first: String?, second: String?) = Net { url, _ -> (if ("mempool.space" in url) first else second)?.let { """{"txid":"$id","status":{"confirmed":$it}}""" } }
    @Test fun bitcoinIsMissingOnlyWhenBothServicesDoNotKnowIt() {
        val r = record(Chain.BTC, 2 * day, TransferStatus.PENDING)
        assertEquals(TransferStatus.UNKNOWN, bitcoin(null, null).status(r)); assertEquals(TransferStatus.PENDING, bitcoin(null, "false").status(r))
        assertEquals(TransferStatus.PENDING, bitcoin("false", null).status(r)); assertEquals(TransferStatus.CONFIRMED, bitcoin(null, "true").status(r))
        assertEquals("just sent", TransferStatus.PENDING, bitcoin(null, null).status(r.copy(createdAt = now)))
        assertEquals(TransferStatus.RELEASED, bitcoin(null, null).status(r.copy(status = TransferStatus.RELEASED)))
        val half = Net { url, _ -> if ("mempool.space" in url) null else throw ApiException(url, 500) }
        try { half.status(r); fail("One service is not enough") } catch (_: ApiException) { }
    }
    @Test fun theUserUnlocksOnlyWhatTheAppCannotDecide() {
        val r = record(Chain.BTC, day); assertTrue(r.canUnlock(now)); assertFalse(r.canUnlock(now - 1))
        for (status in TransferStatus.entries - TransferStatus.UNKNOWN) assertFalse("$status", r.copy(status = status).canUnlock(now))
        assertTrue(record(Chain.ETH, day).canUnlock(now)); assertTrue(record(Chain.ETH, day, nonce = 0).canUnlock(now)); assertFalse(record(Chain.ETH, day - 1).canUnlock(now))
        assertFalse(record(Chain.TRON, 9 * day).canUnlock(now)); assertFalse(record(Chain.ADA, 9 * day).canUnlock(now))
    }

    // Unlocking and sending again
    private class Book(vararg records: TransferRecord, val clock: Long, val answer: (TransferRecord) -> TransferStatus) {
        val state = MutableStateFlow(PortfolioState(transfers = records.toList())); val messages = mutableListOf<String>(); val asked = mutableListOf<String>(); var saves = 0
        val sync = TransferSync(state, { asked += it.txid; answer(it) }, { saves++ }, { messages += it }, 0) { clock }
        fun statuses() = state.value.transfers.map { it.status }
        fun blocked(nonce: Long?, given: Set<String> = emptySet()) = runBlocking { try { sync.beforeSending("a", nonce, given); false } catch (_: IllegalStateException) { true } }
    }
    @Test fun unlockingLooksOnceMore() = runBlocking {
        for ((found, after) in listOf(TransferStatus.UNKNOWN to TransferStatus.RELEASED, TransferStatus.PENDING to TransferStatus.PENDING, TransferStatus.CONFIRMED to TransferStatus.CONFIRMED)) {
            val book = Book(record(Chain.BTC, 2 * day), clock = now) { found }; book.sync.unlock(id)
            assertEquals(listOf(after), book.statuses()); assertEquals(if (found == TransferStatus.UNKNOWN) 0 else 1, book.messages.size); assertEquals(1, book.saves); assertFalse(book.state.value.transferWork)
        }
        val offline = Book(record(Chain.BTC, 2 * day), clock = now) { throw java.io.IOException("offline") }; offline.sync.unlock(id)
        assertEquals("no answer, no unlocking", listOf(TransferStatus.UNKNOWN), offline.statuses()); assertEquals(listOf("offline"), offline.messages)
        val early = Book(record(Chain.BTC, day - 1), clock = now) { TransferStatus.UNKNOWN }; early.sync.unlock(id); assertEquals(listOf(TransferStatus.UNKNOWN), early.statuses()); assertTrue(early.asked.isEmpty())
    }
    @Test fun sendingStopsWhenTheEarlierTransactionTurnsUp() {
        val r = record(Chain.BTC, 2 * day, TransferStatus.RELEASED)
        for ((found, stops) in listOf(TransferStatus.RELEASED to false, TransferStatus.PENDING to true, TransferStatus.CONFIRMED to true)) { val book = Book(r, clock = now) { found }; assertEquals("$found", stops, book.blocked(null)); assertEquals(listOf(found), book.statuses()) }
        val offline = Book(r, clock = now) { throw java.io.IOException("offline") }
        try { runBlocking { offline.sync.beforeSending("a", null, emptySet()) }; fail("Sent without looking") } catch (_: java.io.IOException) { }
        val none = Book(r.copy(accountId = "b"), clock = now) { TransferStatus.PENDING }; assertFalse("other accounts are not held up", none.blocked(null)); assertTrue(none.asked.isEmpty())
    }
    /** The user pays again because the first payment looked lost. If it is found meanwhile, this page must not go on. */
    @Test fun sendingStopsWhenTheEarlierOneWentThroughSinceThePageWasOpened() {
        for ((status, stops) in listOf(TransferStatus.CONFIRMED to true, TransferStatus.PENDING to true, TransferStatus.FAILED to true, TransferStatus.EXPIRED to false)) {
            val r = record(Chain.BTC, 2 * day, status); val book = Book(r, clock = now) { it.status }
            assertEquals("$status", stops, book.blocked(null, setOf(id))); assertFalse("a new page starts afresh", book.blocked(null)); assertTrue(book.asked.isEmpty())
        }
    }
    @Test fun aRunningRoundIsHeardBeforeUnlockingAndSending() = runBlocking {
        for (sending in listOf(true, false)) {
            val start = record(Chain.BTC, 2 * day, if (sending) TransferStatus.RELEASED else TransferStatus.UNKNOWN); val answer = CompletableDeferred<TransferStatus>(); var asked = 0
            val state = MutableStateFlow(PortfolioState(transfers = listOf(start))); val sync = TransferSync(state, { if (asked++ == 0) answer.await() else it.status }, {}, {}, 0) { now }
            val round = launch(start = CoroutineStart.UNDISPATCHED) { sync.check(false) }; var stopped = false
            val next = launch(start = CoroutineStart.UNDISPATCHED) { if (sending) try { sync.beforeSending("a", null, setOf(id)) } catch (_: IllegalStateException) { stopped = true } else sync.unlock(id) }
            answer.complete(TransferStatus.CONFIRMED); round.join(); next.join()
            assertEquals(TransferStatus.CONFIRMED, state.value.transfers.single().status); assertEquals(sending, stopped)
        }
    }
    @Test fun aNumberTheUserUnlockedIsNotHeldAgainstTheNextOne() = runBlocking {
        val book = Book(record(Chain.ETH, 2 * day, nonce = 5), clock = now) { it.status }; book.sync.unlock(eth)
        assertEquals(listOf(TransferStatus.RELEASED), book.statuses()); assertNull(book.state.value.transfers.single().nonce); assertFalse(book.blocked(4)); assertFalse(book.blocked(7))
    }
    @Test fun everyUnlockedTransactionIsLookedUpInTurn() = runBlocking {
        val book = Book(*Array(21) { record(Chain.BTC, 2 * day, TransferStatus.RELEASED).copy(txid = "$it") }, clock = now) { it.status }
        book.sync.check(false); book.sync.check(false); assertEquals((0..20).map { "$it" }, book.asked)
    }
    @Test fun theNextEthereumTransactionTakesTheSameNumber() {
        val r = record(Chain.ETH, day, TransferStatus.RELEASED, nonce = 5)
        assertFalse(Book(r, clock = now) { it.status }.blocked(5))
        for (other in listOf(4L, 6L, null)) { val book = Book(r, clock = now) { it.status }; assertTrue("$other", book.blocked(other)); assertEquals(listOf(TransferStatus.UNKNOWN), book.statuses()) }
        assertTrue("used outside this app", Book(r, clock = now) { TransferStatus.UNKNOWN }.blocked(6))
    }
    @Test fun aNumberIsDecidedByWhicheverGoesThrough() = runBlocking {
        val first = record(Chain.ETH, day, TransferStatus.RELEASED, nonce = 5); val second = first.copy(txid = "0xsecond", status = TransferStatus.PENDING)
        val waiting = Book(second, first, clock = now) { if (it.txid == "0xsecond") it.status else TransferStatus.UNKNOWN }; waiting.sync.check(false)
        assertEquals("the second one uses the number", listOf(TransferStatus.PENDING, TransferStatus.RELEASED), waiting.statuses())
        // Neither service nor number tell which one it was, until the first one is looked up.
        val unsure = Book(second, first, clock = now) { if (it.txid == "0xsecond") TransferStatus.UNKNOWN else TransferStatus.CONFIRMED }; unsure.sync.check(false); assertEquals(listOf(TransferStatus.UNKNOWN, TransferStatus.CONFIRMED), unsure.statuses())
        unsure.sync.check(true); assertEquals(listOf(TransferStatus.EXPIRED, TransferStatus.CONFIRMED), unsure.statuses())
        val done = Book(second.copy(status = TransferStatus.CONFIRMED), first, clock = now) { it.status }; done.sync.check(false)
        assertEquals(listOf(TransferStatus.CONFIRMED, TransferStatus.EXPIRED), done.statuses()); assertTrue(done.asked.isEmpty()); assertFalse(done.blocked(6))
        // The earlier one won after all: the second one can never go through, and the earlier one is looked up again.
        val won = Book(second, first, clock = now) { if (it.txid == "0xsecond") TransferStatus.EXPIRED else TransferStatus.CONFIRMED }; won.sync.check(false)
        assertEquals(listOf(TransferStatus.EXPIRED, TransferStatus.CONFIRMED), won.statuses())
    }
    @Test fun aSlowAnswerDoesNotUndoANewerOne() = runBlocking {
        lateinit var book: Book
        book = Book(record(Chain.BTC, 2 * day, TransferStatus.RELEASED), clock = now) { book.state.value = book.state.value.copy(transfers = book.state.value.transfers.map { it.copy(status = TransferStatus.PENDING) }); TransferStatus.RELEASED }
        book.sync.check(false); assertEquals(listOf(TransferStatus.PENDING), book.statuses())
    }
    @Test fun theDraftKnowsItsNumberAndItsEnd() {
        fun draft(chain: Chain, json: String) = TransferDraft("x", "a", chain, chain.symbol, "r", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, json, 0)
        assertEquals(0L, draft(Chain.ETH, """{"txData":{"nonce":"0"}}""").nonce); assertNull(draft(Chain.BTC, "{}").nonce); assertNull(draft(Chain.BTC, "{}").validUntil)
        assertEquals(1_798_394_385_000, draft(Chain.TRON, """{"transaction":{"raw_data":{"expiration":1798394385000}}}""").validUntil)
        // Slot and time of the same block, read from the network.
        assertEquals(1_798_394_448_000, draft(Chain.ADA, """{"ledgerRequest":{"tx":{"ttl":"206828157"}}}""").validUntil)
    }
}
