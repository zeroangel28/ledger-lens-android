package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.PortfolioState
import io.ledgerlens.app.model.adaNightRate
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

@Composable
fun AdaNightCard(state: PortfolioState, strings: Strings) {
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

private fun BigDecimal.displayPrice() = stripTrailingZeros().toPlainString()
