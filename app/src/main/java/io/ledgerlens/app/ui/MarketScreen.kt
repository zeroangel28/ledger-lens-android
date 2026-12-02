package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.*
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

@Composable
fun MarketScreen(
    state: PortfolioState,
    strings: Strings,
    onRefresh: () -> Unit,
    onWatchlist: (Set<WatchCoin>) -> Unit,
    modifier: Modifier = Modifier,
    rateOnly: Boolean = false
) {
    var draft by remember { mutableStateOf<Set<WatchCoin>?>(null) }

    LazyColumn(modifier, contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings["adaNightRate"], style = MaterialTheme.typography.titleLarge)
                    val rate = adaNightRate(state.watchQuotes)
                    if (rate == null) {
                        Text(strings["adaNightUnavailable"])
                    } else {
                        Text("1 ADA ≈ ${rate.nightPerAda.displayPrice()} NIGHT", style = MaterialTheme.typography.titleMedium)
                        Text("1 NIGHT ≈ ${rate.adaPerNight.displayPrice()} ADA", style = MaterialTheme.typography.titleMedium)
                        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(rate.at)),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text(strings["adaNightBasis"], style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            OutlinedButton(onClick = onRefresh, enabled = !state.priceBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(strings[if (state.priceBusy) "updating" else "marketRefresh"])
            }
        }
        state.watchPriceError?.let { error ->
            item { Text(strings["priceError"] + "\n" + strings.explain(error), color = MaterialTheme.colorScheme.error) }
        }
        if (!rateOnly) item {
            Text(strings["watchlist"], style = MaterialTheme.typography.titleLarge)
            FilledTonalButton(onClick = { draft = state.watchlist }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(strings["editWatchlist"])
            }
            if (state.watchlist.isEmpty()) Text(strings["watchlistEmpty"], style = MaterialTheme.typography.bodyMedium)
        }
        items(WatchCoin.entries.filter { !rateOnly && it in state.watchlist }, key = { it.name }) { coin ->
            val quote = state.watchQuotes[coin]
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(coin.label, style = MaterialTheme.typography.titleMedium)
                    Text(quote?.let { "${it.price.displayPrice()} USDT" } ?: "—")
                    when (quote?.state) {
                        QuoteState.MISSING -> Text(strings["missing"], style = MaterialTheme.typography.bodySmall)
                        QuoteState.STALE -> Text(strings["stale"], style = MaterialTheme.typography.bodySmall)
                        else -> Unit
                    }
                }
            }
        }
    }
    draft?.let { selection ->
        AlertDialog(
            onDismissRequest = { draft = null },
            title = { Text(strings["watchlist"]) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (coin in WatchCoin.entries) {
                        val selected = coin in selection
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(selected, role = Role.Checkbox, onValueChange = { checked ->
                                    draft = if (checked) selection + coin else selection - coin
                                }),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Checkbox(checked = selected, onCheckedChange = null)
                            Text(coin.label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onWatchlist(selection); draft = null }) { Text(strings["watchlistDone"]) } },
            dismissButton = { TextButton(onClick = { draft = null }) { Text(strings["cancel"]) } }
        )
    }
}

private fun BigDecimal.displayPrice() = stripTrailingZeros().toPlainString()
