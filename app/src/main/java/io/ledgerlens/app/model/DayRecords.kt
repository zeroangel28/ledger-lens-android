package io.ledgerlens.app.model

import io.ledgerlens.app.data.PriceMapping
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One coin over all counted accounts. [value] is null when its price was not known that day. */
data class DayHolding(val symbol: String, val quantity: BigDecimal, val value: BigDecimal?)
/**
 * What the wallet really held on one day, in the time zone of the phone. [partial] follows the label of the wallet total,
 * and is also set when an account was not read on that day. [rate] is NT$ for 1 USDT, kept only while amounts are shown in TWD.
 */
data class DayRecord(val day: Long, val at: Long, val holdings: List<DayHolding>, val partial: Boolean = false, val rate: BigDecimal? = null) {
    val value: BigDecimal get() = holdings.fold(BigDecimal.ZERO) { sum, h -> sum + (h.value ?: BigDecimal.ZERO) }
}
/** [unreadable] means the file exists but cannot be opened: it is left alone until the user deletes it. */
data class DayRecords(val days: List<DayRecord> = emptyList(), val unreadable: Boolean = false, val unsaved: Boolean = false)

/** While the app stays open, the record of the day follows the prices this often. Other amounts are written at once. */
const val RECORD_EVERY_MS = 600_000L
/** A query that failed today is tried again after this time, when the app is opened again. */
const val DAILY_RETRY_MS = 3_600_000L
fun localDay(at: Long, zone: ZoneId): Long = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toEpochDay()

/**
 * Null until a balance has been read on that day, and while nothing is known to have a value: a total of 0 would be wrong.
 * Amounts from earlier days are never passed off as new without [DayRecord.partial].
 */
fun PortfolioState.dayRecord(now: Long, zone: ZoneId = ZoneId.systemDefault()): DayRecord? {
    val today = localDay(now, zone); val counted = countedAccounts
    val read = counted.count { a -> snapshots[a.id]?.let { it.at > 0 && localDay(it.at, zone) == today } == true }
    if (read == 0) return null
    val held = countedAssets.filter { it.balanceKnown && it.quantity.signum() > 0 }.groupBy(PriceMapping::symbol)
    val holdings = held.mapNotNull { (symbol, rows) -> symbol?.let {
        // One coin has one price. An account that was just added may not carry it yet.
        val price = rows.mapNotNull { it.quote }.filter { it.state != QuoteState.MISSING }.maxByOrNull { it.at }?.price; val quantity = rows.fold(BigDecimal.ZERO) { sum, a -> sum + a.quantity }
        DayHolding(symbol, quantity, price?.let { (quantity * it).setScale(8, RoundingMode.HALF_UP) })
    } }.sortedWith(compareByDescending<DayHolding> { it.value ?: BigDecimal.ZERO }.thenBy { it.symbol })
    // An app that stayed open overnight still calls the last prices of yesterday live.
    val oldPrice = held.any { (symbol, rows) -> symbol != null && rows.any { it.quote?.at?.let { at -> localDay(at, zone) } != today } }
    val partial = read < counted.size || !valuationComplete || oldPrice
    if (partial && holdings.all { it.value == null }) return null
    return DayRecord(today, now, holdings, partial,
        twdRate?.takeIf { preferences.currency == "TWD" && it.state == QuoteState.LIVE && localDay(it.at, zone) == today }?.price)
}

/** Null when nothing has to be written. Within a day the latest record wins, but a partial one never replaces a complete one. */
fun List<DayRecord>.keeping(fresh: DayRecord): List<DayRecord>? {
    fun DayRecord.amounts() = holdings.associate { it.symbol to (it.quantity.stripTrailingZeros() to (it.value == null)) }
    val old = find { it.day == fresh.day } ?: return (this + fresh).sortedBy { it.day }
    val better = when {
        old.partial != fresh.partial -> old.partial
        else -> fresh.at - old.at >= RECORD_EVERY_MS || fresh.at < old.at || fresh.amounts() != old.amounts() || old.rate == null && fresh.rate != null
    }
    // The rate may be switched off or fail for a moment; the one of this day is still right.
    return if (better) map { if (it === old) fresh.copy(rate = fresh.rate ?: old.rate) else it } else null
}

/** Counted accounts whose balance is from an earlier day. Accounts that were never read have their own first query. */
fun PortfolioState.dueToday(now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Account> = countedAccounts.filter { a ->
    val snap = snapshots[a.id]
    a.id !in balanceWork && snap != null && snap.at > 0 && localDay(snap.at, zone) != localDay(now, zone) &&
        (localDay(snap.lastAttemptAt, zone) != localDay(now, zone) || now - snap.lastAttemptAt !in 0 until DAILY_RETRY_MS)
}

/** Recorded days from the start of [range]; days without a record are simply absent. */
fun List<DayRecord>.within(range: HistoryRange, today: LocalDate): List<DayRecord> = filter { it.day in range.start(today).toEpochDay()..today.toEpochDay() }
