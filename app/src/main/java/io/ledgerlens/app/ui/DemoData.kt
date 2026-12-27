package io.ledgerlens.app.ui

import io.ledgerlens.app.model.*
import java.math.BigDecimal

/** Lives on the screen only: it never reaches the ViewModel, so it cannot be saved, queried or announced. */
fun demoState(): PortfolioState {
    val now = 1790964000000L; val day = 86_400_000L
    val accounts = Chain.entries.map { Account("demo-${it.name}", "${it.title} 1", it, it.path(0), "DEMO", "DEMO · ${it.title}", now) }
    val amounts = listOf("0.125", "1.84", "2400", "850")
    val prices = listOf("62000", "2400", "0.15", "0.36")
    val snapshots = accounts.mapIndexed { i, a -> a.id to AccountSnapshot(listOf(Asset("${a.id}:native", a.id, a.chain, a.chain.symbol, a.chain.title, BigDecimal(amounts[i]), quote = Quote(BigDecimal(prices[i]), QuoteState.LIVE, now))), at = now) }.toMap()
    val opens = mapOf("BTC" to "61000", "ETH" to "2440", "TRX" to "0.148", "ADA" to "0.36").mapValues { DayOpen(BigDecimal(it.value), now) }
    fun received(chain: Chain, amount: String, at: Long) = Receipt("DEMO-${chain.name}", "demo-${chain.name}", chain, chain.symbol, amount, at, "DEMO")
    val rows = listOf(received(Chain.TRON, "400", now - day), received(Chain.BTC, "0.025", now - 9 * day), received(Chain.ADA, "150", now - 20 * day))
    // Without a log an account reads as "not checked yet". The logs carry no time, because nothing was ever queried.
    val receipts = accounts.associate { a -> a.id to ReceiptLog(rows.filter { it.accountId == a.id }) }
    val sent = TransferRecord("DEMO-ETH", "demo-ETH", Chain.ETH, "ETH", "DEMO", "0.15", TransferStatus.CONFIRMED, now - 4 * day)
    return PortfolioState(accounts, snapshots, updatedAt = now, dayOpens = opens, twdRate = Quote(BigDecimal("31.5"), QuoteState.LIVE, now), receipts = receipts, transfers = listOf(sent))
}
