package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.PortfolioState
import io.ledgerlens.app.model.WatchCoin
import io.ledgerlens.app.model.referenceRate
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ReferenceRateCard(state: PortfolioState, strings: Strings, title: String, base: WatchCoin, counter: WatchCoin) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            val rate = referenceRate(state.watchQuotes, base, counter)
            if (rate == null) {
                Text(strings["referenceRateUnavailable"])
            } else {
                Text("1 ${base.label} ≈ ${rate.quotePerBase.displayPrice()} ${counter.label}", style = MaterialTheme.typography.titleMedium)
                Text("1 ${counter.label} ≈ ${rate.basePerQuote.displayPrice()} ${base.label}", style = MaterialTheme.typography.titleMedium)
                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(rate.at)),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(strings["referenceRateBasis"], style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun BigDecimal.displayPrice() = stripTrailingZeros().toPlainString()
