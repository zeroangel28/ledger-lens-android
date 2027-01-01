package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.*
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

private fun usdt(value: BigDecimal) = groupDigits(historyMoney(value)) + " USDT"
private fun twd(record: DayRecord) = record.rate?.let { formatTwd(record.value, Quote(it, QuoteState.LIVE, record.at)) }

/** The estimate and the real record share one sheet. The estimate stays first: on the first day there is nothing recorded yet. */
@Composable internal fun HistorySheet(history: PortfolioHistory, records: DayRecords, preferences: Preferences, s: Strings, onHistory: () -> Unit, onDelete: () -> Unit, today: LocalDate = LocalDate.now(ZoneId.systemDefault())) {
    var recorded by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "historyEstimate", true to "recordTitle").forEach { (value, label) -> FilterChip(selected = recorded == value, onClick = { recorded = value }, modifier = Modifier.heightIn(min = 48.dp), label = { Text(s[label]) }) }
    }
    if (recorded) RecordCard(records, preferences, s, today, onDelete) else HistoryChartCard(history, preferences.privacy, s, onHistory)
}

@Composable private fun RecordCard(records: DayRecords, preferences: Preferences, s: Strings, today: LocalDate, onDelete: () -> Unit) {
    var range by rememberSaveable { mutableStateOf(HistoryRange.MONTH) }
    var selectedDay by rememberSaveable(range) { mutableStateOf<Long?>(null) }
    var table by rememberSaveable { mutableStateOf(false) }; var deleting by rememberSaveable { mutableStateOf(false) }
    val privacy = preferences.privacy; val twdShown = preferences.currency == "TWD"
    val rows = remember(records.days, range, today) { records.days.within(range, today) }
    val points = remember(rows) { rows.map { HistoryPoint(it.day, it.value, 0) } }
    val index = rows.indexOfFirst { it.day == selectedDay }.takeIf { it >= 0 } ?: rows.lastIndex
    Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant; val small = MaterialTheme.typography.bodySmall
            Text(s["recordHeading"], style = MaterialTheme.typography.titleLarge)
            Text(s["recordBasis"], style = small, color = quiet)
            if (records.unreadable) Notice(s["recordUnreadable"], Icons.Outlined.WarningAmber) else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryRange.entries.forEach { period -> FilterChip(selected = range == period, onClick = { range = period }, modifier = Modifier.heightIn(min = 48.dp), label = { Text(s[period.label]) }) }
                }
                if (records.unsaved) Notice(s["recordUnsaved"], Icons.Outlined.WarningAmber)
                if (privacy) Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Icon(Icons.Outlined.VisibilityOff, null); Text(s["historyPrivacy"]); Text("•••• USDT") }
                } else if (rows.isEmpty()) Text(s[if (records.days.isEmpty()) "recordEmpty" else "recordRangeEmpty"])
                else {
                    val record = rows[index]; val first = rows.first(); val last = rows.last()
                    Text(historyDate(record.day) + " · " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(record.at)), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium)
                    Column {
                        FitText(usdt(record.value), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
                        if (twdShown) FitText(twd(record)?.let { "≈ " + it + " · " + s["recordRate"] + " " + groupDigits(record.rate!!.stripTrailingZeros().toPlainString()) } ?: s["recordNoRate"], style = MaterialTheme.typography.bodyMedium, color = quiet)
                    }
                    if (record.partial) Notice(s["recordPartial"], Icons.Outlined.Info)
                    // Two partial amounts would make a difference that never happened.
                    if (rows.size > 1 && !first.partial && !last.partial) (last.value - first.value).let { FitText(s["recordChange"] + " · " + (if (it.signum() > 0) "+" else "") + groupDigits(historyMoney(it).replace('-', '−')) + " USDT", style = small) }
                    val maximum = points.maxOf { it.value }
                    FitText(usdt(maximum), style = MaterialTheme.typography.labelSmall, color = quiet)
                    DayChart(points, index, maximum, s, s["recordChartDescription"], zone = "", hollow = rows.filter { it.partial }.map { it.day }.toSet()) { selectedDay = rows[it].day }
                    if (record.holdings.isNotEmpty()) Column {
                        Text(s["recordHeld"], style = MaterialTheme.typography.labelLarge, color = quiet)
                        record.holdings.forEach { h -> ListRow(h.symbol, groupDigits(shortQuantity(h.quantity)) + " " + h.symbol, null, end = h.value?.let(::usdt) ?: s["recordNoPrice"]) }
                    }
                    TextButton(onClick = { table = true }, modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Outlined.TableChart, null); Spacer(Modifier.width(8.dp)); Text(s["historyTable"]) }
                }
            }
            Text(s["recordMethod"], style = small, color = quiet)
            if (records.unreadable || records.days.isNotEmpty()) TextButton(onClick = { deleting = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["recordDelete"], color = MaterialTheme.colorScheme.error) }
        }
    }
    if (table && !privacy) AlertDialog(onDismissRequest = { table = false }, title = { Text(s["historyTable"]) }, text = {
        LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(rows.asReversed(), key = { it.day }) { row -> Column {
                Text(historyDate(row.day) + if (row.partial) " · " + s["acctPartial"] else "", style = MaterialTheme.typography.labelMedium)
                FitText(usdt(row.value)); if (twdShown) twd(row)?.let { FitText("≈ $it", style = MaterialTheme.typography.bodySmall) }
            } }
        }
    }, confirmButton = { TextButton(onClick = { table = false }) { Text(s["close"]) } })
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text(s["recordDelete"]) }, text = { Text(s["recordDeleteBody"]) },
        confirmButton = { TextButton(onClick = { deleting = false; onDelete() }) { Text(s["recordDelete"], color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onClick = { deleting = false }) { Text(s["cancel"]) } })
}
