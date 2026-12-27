package io.ledgerlens.app.data

import io.ledgerlens.app.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.math.BigDecimal

/** Share a single request queue per chain so slow BTC discovery cannot block ETH. */
internal suspend fun refreshByChain(accounts: List<Account>, refresh: suspend (Account) -> Unit) = coroutineScope {
    for (group in accounts.groupBy { it.chain }.values) {
        launch {
            for (account in group) refresh(account)
        }
    }
}

/** Touches only what was [asked]: rows added while prices loaded were never part of that query. */
fun PortfolioState.withQuotes(batch: PriceBatch, asked: List<Asset>, now: Long = System.currentTimeMillis()): PortfolioState {
    val ids = asked.map { it.id }.toSet()
    return copy(updatedAt = if (batch.live) now else updatedAt, snapshots = snapshots.mapValues { (_, snapshot) ->
        snapshot.copy(assets = snapshot.assets.map { a -> if (a.id in ids) a.copy(quote = batch.quotes[a.id] ?: a.quote?.copy(state = QuoteState.STALE)) else a })
    })
}

/** Prices and hidden choices may change while a balance loads, so the latest ones win. A removed account stays removed. */
fun PortfolioState.withBalances(account: Account, fresh: AccountSnapshot, now: Long = System.currentTimeMillis()): PortfolioState {
    if (accounts.none { it.id == account.id }) return this
    val old = snapshots[account.id]; val quotes = old?.assets.orEmpty().associate { it.id to it.quote }
    val merged = mergeSnapshot(fresh, old)
    // In one step with the balance, so a watched address that is part of it is never counted next to it.
    val covered = fresh.covered.takeIf { !account.watchOnly }
    return copy(accounts = if (covered == null) accounts else accounts.map { w -> when {
        !w.watchOnly || w.chain != account.chain -> w
        // While the account's tokens could not be read, those of the watched address must not disappear from the total.
        w.address in covered -> if (fresh.complete || fresh.unread != null) w.copy(includedIn = account.id) else w
        else -> w.copy(includedIn = w.includedIn.takeIf { it != account.id })
    } }, snapshots = snapshots + (account.id to merged.copy(covered = null, assets = merged.assets.map { a ->
        a.copy(quote = quotes[a.id] ?: if (PriceMapping.symbol(a) == null) Quote(BigDecimal.ZERO, QuoteState.MISSING, now) else null)
    })))
}

/** Every explicit refresh attempts the provider, including Cardano and previous failures. */
suspend fun refreshHoldingsSnapshot(account: Account, old: AccountSnapshot?, attemptedAt: Long, fetch: suspend (Account) -> AccountSnapshot): AccountSnapshot = try {
    mergeSnapshot(fetch(account), old).copy(lastAttemptAt = attemptedAt)
} catch (e: CancellationException) { throw e }
catch (e: Exception) {
    (old ?: AccountSnapshot(listOf(nativePlaceholder(account)), at = 0)).copy(error = e.message ?: "Balance query failed", complete = false, lastAttemptAt = attemptedAt)
}
