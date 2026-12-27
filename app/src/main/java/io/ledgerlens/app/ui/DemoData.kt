package io.ledgerlens.app.ui

import io.ledgerlens.app.model.*
import java.math.BigDecimal

fun demoState(): PortfolioState {
    val now = 1790964000000L
    val accounts = Chain.entries.map { Account("demo-${it.name}", "${it.title} 1", it, it.path(0), "DEMO", "DEMO · ${it.title}", now) }
    val amounts = listOf("0.125", "1.84", "2400", "850")
    val prices = listOf("62000", "2400", "0.15", "0.36")
    val snapshots = accounts.mapIndexed { i, a -> a.id to AccountSnapshot(listOf(Asset("${a.id}:native", a.id, a.chain, a.chain.symbol, a.chain.title, BigDecimal(amounts[i]), quote = Quote(BigDecimal(prices[i]), QuoteState.LIVE, now))), at = now) }.toMap()
    val opens = mapOf("BTC" to "61000", "ETH" to "2440", "TRX" to "0.148", "ADA" to "0.36").mapValues { DayOpen(BigDecimal(it.value), now) }
    return PortfolioState(accounts, snapshots, updatedAt = now, dayOpens = opens)
}
