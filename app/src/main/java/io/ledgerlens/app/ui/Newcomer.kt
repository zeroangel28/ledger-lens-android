package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun EmptyPortfolio(s: Strings, onAdd: () -> Unit, onPreview: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(s["emptyTitle"], style = MaterialTheme.typography.headlineSmall); Text(s["emptyBody"], color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onAdd, modifier = primaryButton) { Text(s["addAccount"]) }
        TextButton(onClick = onPreview, modifier = primaryButton) { Text(s["demo"]) }
    }
}
/** The accounts page keeps its own "add" button below this. */
@Composable internal fun EmptyAccounts(s: Strings, onAdd: () -> Unit) = Text(s["accountEmpty"], Modifier.padding(vertical = 24.dp))
