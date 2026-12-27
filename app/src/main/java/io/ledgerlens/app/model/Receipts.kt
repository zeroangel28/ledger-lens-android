package io.ledgerlens.app.model

import io.ledgerlens.app.data.PriceMapping

/** Confirmed incoming amount of one asset in one transaction. [sender] is null when there were several, or none (block reward). */
data class Receipt(val txid: String, val accountId: String, val chain: Chain, val symbol: String, val amount: String, val at: Long, val sender: String? = null, val contract: String? = null) {
    val id get() = "$accountId:$txid:${contract ?: "native"}"
    /** Anyone can send a token that calls itself USDT, so only known contracts count as verified. */
    val verified get() = PriceMapping.symbol(chain, contract) != null
}
/** [at] is the last success and [attemptedAt] the last try. [more] means older receipts exist that were not loaded. */
data class ReceiptLog(val rows: List<Receipt> = emptyList(), val at: Long = 0, val attemptedAt: Long = 0, val error: String? = null, val more: Boolean = false)

/** Received payments of [accounts]. A watched address inside an imported account has the same payments, so each is listed once. */
fun PortfolioState.receivedBy(accounts: List<Account>): List<Receipt> = accounts.flatMap { a ->
    val listed = holder(a)?.let { receipts[it.id] }?.rows.orEmpty().map { it.txid to it.contract }.toSet()
    receipts[a.id]?.rows.orEmpty().filter { (it.txid to it.contract) !in listed }
}

const val RECEIPT_LIMIT = 200
const val RECEIPT_KEY_NEEDED = "Ethereum receipts need an Alchemy key"
/** Address scans are slow, so opening the page only queries again after a while. Failures may retry sooner. */
fun receiptsDue(log: ReceiptLog?, now: Long): Boolean = log == null || log.error == RECEIPT_KEY_NEEDED || now - log.attemptedAt !in 0 until if (log.error != null) 60_000L else 600_000L

/** Without a key there is no source for Ethereum receipts. */
fun receiptsAvailable(chain: Chain, p: Preferences) = chain != Chain.ETH || p.alchemyKey.isNotBlank()
data class ActivityRefresh(val receipts: Boolean, val transfers: Boolean)
/** What the refresh button can still start for the rows on screen. Running queries and Ethereum without a key offer nothing to start. */
fun activityRefresh(state: PortfolioState, kind: String, chain: String?): ActivityRefresh {
    fun shown(c: Chain) = chain == null || c.name == chain
    return ActivityRefresh(
        receipts = kind != "sent" && state.accounts.any { shown(it.chain) && it.id !in state.receiptWork && receiptsAvailable(it.chain, state.preferences) },
        transfers = kind != "received" && !state.transferWork && state.transfers.any { shown(it.chain) && it.status in unresolved })
}

/** A complete listing replaces the log. A partial one keeps older rows that the provider no longer returned. */
fun mergeReceipts(fresh: ReceiptLog, old: ReceiptLog?): ReceiptLog {
    val rows = if (fresh.more) fresh.rows + old?.rows.orEmpty() else fresh.rows
    return fresh.copy(rows = rows.distinctBy { it.id }.sortedByDescending { it.at }.take(RECEIPT_LIMIT), more = fresh.more || rows.size > RECEIPT_LIMIT)
}
