package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal

class AfterSendingTests {
    private val id = "ab".repeat(32)
    private class Node(val reply: (String) -> String) : Http() {
        val urls = mutableListOf<String>()
        private fun answer(url: String): String { urls += url; return reply(url) }
        override suspend fun get(url: String, headers: Map<String, String>) = answer(url)
        override suspend fun post(url: String, body: String, headers: Map<String, String>) = answer(url)
        override suspend fun submit(url: String, body: ByteArray, contentType: String, headers: Map<String, String>) = answer(url)
    }
    private fun send(chain: Chain, reply: () -> String) = runBlocking {
        val txid = if (chain == Chain.ETH) "0x$id" else id
        try { TransactionData(Node { reply() }).broadcast(chain, "00", txid, Preferences()); Submission.ACCEPTED } catch (e: Exception) { submissionAfter(e) }
    }
    private fun failing(status: Int): () -> String = { throw ApiException("node", status) }

    @Test fun onlyAClearRefusalIsCalledARefusal() {
        for (chain in Chain.entries) {
            // The reason behind an HTTP error is not kept, and it may be that the node already has the transaction.
            for (status in listOf(400, 408, 429, 500, 503)) assertEquals("$chain $status", Submission.UNCERTAIN, send(chain, failing(status)))
            assertEquals("$chain", Submission.UNCERTAIN, send(chain) { throw IOException("timeout") })
            assertEquals("$chain", Submission.UNCERTAIN, send(chain) { "not an answer" })
        }
        for (message in listOf("insufficient funds for gas * price + value", "replacement transaction underpriced")) assertEquals(message, Submission.REFUSED, send(Chain.ETH) { """{"error":{"code":-32000,"message":"$message"}}""" })
        for (message in listOf("request timed out", "internal error", "nonce too low", "")) assertEquals(message, Submission.UNCERTAIN, send(Chain.ETH) { """{"error":{"code":-32603,"message":"$message"}}""" })
        for (answer in listOf("{}", """{"Error":"x"}""", """{"code":"SERVER_BUSY"}""", """{"result":false}""")) assertEquals(answer, Submission.UNCERTAIN, send(Chain.TRON) { answer })
        assertEquals(Submission.REFUSED, send(Chain.TRON) { """{"code":"CONTRACT_VALIDATE_ERROR","message":"x"}""" })
    }
    @Test fun aNodeThatAlreadyHasTheTransactionDidNotRefuseIt() {
        for (message in listOf("already known", "known transaction: 0xab")) assertEquals(message, Submission.UNCERTAIN, send(Chain.ETH) { """{"error":{"code":-32000,"message":"$message"}}""" })
        assertEquals(Submission.UNCERTAIN, send(Chain.TRON) { """{"code":"DUP_TRANSACTION_ERROR"}""" })
    }
    @Test fun acceptedTransactionsStayAccepted() {
        assertEquals(Submission.ACCEPTED, send(Chain.BTC) { id }); assertEquals(Submission.ACCEPTED, send(Chain.ADA) { "\"$id\"" })
        assertEquals(Submission.ACCEPTED, send(Chain.ETH) { """{"result":"0x$id"}""" }); assertEquals(Submission.ACCEPTED, send(Chain.TRON) { """{"result":true,"txid":"$id"}""" })
    }
    @Test fun tronIsConfirmedOnceItsBlockIsSettled() = runBlocking {
        val record = TransferRecord(id, "a", Chain.TRON, "TRX", "r", "1", TransferStatus.PENDING); var settled = false
        // The newest blocks already show the transaction, but balances do not include it yet.
        val node = Node { url -> if ("walletsolidity" !in url || settled) """{"id":"$id","blockNumber":7}""" else "{}" }
        assertEquals(TransferStatus.PENDING, TransactionData(node).status(record, null, Preferences()))
        settled = true; assertEquals(TransferStatus.CONFIRMED, TransactionData(node).status(record, null, Preferences()))
        assertTrue(node.urls.all { it == "https://api.trongrid.io/walletsolidity/gettransactioninfobyid" })
    }
    @Test fun aTronAddressWithoutTrxStillShowsItsUsdt() = runBlocking {
        val a = Account("t", "t", Chain.TRON, Chain.TRON.path(0), "public", "TAddress", 1)
        fun node(tokens: () -> String) = Node { url -> if ("trc20/balance" in url) tokens() else """{"data":[],"success":true}""" }
        val held = ChainBalances(node { """{"data":[{"$TRON_USDT":"25000000"}],"success":true}""" }).main(a, Preferences()).snapshot
        assertEquals(0, BigDecimal(25).compareTo(held.assets.single { it.contract == TRON_USDT }.quantity)); assertTrue(held.complete)
        assertEquals(0, held.assets.single { it.contract == null }.quantity.signum())
        val none = ChainBalances(node { """{"data":[],"success":true}""" }).main(a, Preferences()).snapshot
        assertEquals(1, none.assets.size); assertTrue(none.complete)
        // A broken answer must not clear a balance that was read before.
        try { ChainBalances(Node { url -> if ("trc20/balance" in url) """{"data":[],"success":true}""" else """{"data":[null],"success":true}""" }).main(a, Preferences()); fail("Broken answer accepted") } catch (_: org.json.JSONException) { }
        // Not knowing is not the same as having nothing.
        val unread = ChainBalances(node { throw ApiException("api.trongrid.io", 500) }).main(a, Preferences()).snapshot
        assertFalse(unread.complete); assertNotNull(unread.warning)
    }

    private val account = Account("a", "a", Chain.ETH, Chain.ETH.path(0), "public", "address", 1); private val other = account.copy(id = "b")
    private fun sent(txid: String, accountId: String = "a", status: TransferStatus = TransferStatus.CONFIRMED) = TransferRecord(txid, accountId, Chain.ETH, "ETH", "r", "1", status)
    private fun PortfolioState.done() = transfers.filter { it.balanceUpdateAttempted }.map { it.txid }
    @Test fun leavingBeforeTheBalanceIsReadDoesNotTickTheTransactionOff() = runBlocking {
        val state = MutableStateFlow(PortfolioState(listOf(account, other), transfers = listOf(sent("1"), sent("2"), sent("3", status = TransferStatus.PENDING))))
        val started = mutableListOf<String>(); val ends = mutableListOf<suspend () -> Unit>(); var saves = 0
        fun launch() = BalanceAfterTransfer(state, { saves++ }) { a, end -> started += a.id; ends += end }
        val first = launch(); first.check(); first.check()
        assertEquals("one read for both, once per start", listOf("a"), started); assertEquals(emptyList<String>(), state.value.done())
        // The app was closed during the read: the next start reads again.
        launch().check(); assertEquals(listOf("a", "a"), started)
        ends.last()(); assertEquals(listOf("1", "2"), state.value.done()); assertEquals(1, saves)
        launch().check(); assertEquals("nothing left", 2, started.size)
    }
    @Test fun aRunningReadIsNotTakenForTheNewOne() {
        val state = MutableStateFlow(PortfolioState(listOf(account), transfers = listOf(sent("1")), balanceWork = mapOf("a" to BalanceStage.MAIN))); val started = mutableListOf<String>()
        val after = BalanceAfterTransfer(state, {}) { a, _ -> started += a.id }
        // It may have asked for the balance before the transaction was confirmed.
        after.check(); assertEquals(emptyList<String>(), started)
        state.value = state.value.copy(balanceWork = emptyMap()); after.check(); assertEquals(listOf("a"), started)
    }
    @Test fun everyAccountWithAConfirmedTransactionIsRead() {
        val state = MutableStateFlow(PortfolioState(listOf(account, other), transfers = listOf(sent("1"), sent("2", "b")))); val started = mutableListOf<String>(); val ends = mutableListOf<suspend () -> Unit>()
        BalanceAfterTransfer(state, {}) { a, end -> started += a.id; ends += end }.check(); assertEquals(listOf("a", "b"), started)
        runBlocking { ends[1]() }; assertEquals("only its own", listOf("2"), state.value.done())
    }
    @Test fun aRemovedAccountIsLeftAlone() { val state = MutableStateFlow(PortfolioState(listOf(other), transfers = listOf(sent("1")))); BalanceAfterTransfer(state, {}) { _, _ -> fail("Account is gone") }.check() }
}
