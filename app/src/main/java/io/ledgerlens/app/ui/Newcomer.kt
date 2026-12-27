package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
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
@Composable internal fun EmptyAccounts(s: Strings) = Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(s["newAccounts"], style = MaterialTheme.typography.headlineSmall)
    Preparation(s)
    Text(s["newNoLedger"])
}
/** Shown before anything asks for the Ledger, so nobody finds out halfway that something is missing. */
@Composable internal fun Preparation(s: Strings) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(s["newPrepare"], style = MaterialTheme.typography.titleMedium)
    listOf("newPrepareLedger" to Icons.Outlined.Key, "newPrepareLink" to Icons.Outlined.Usb, "newPrepareApps" to Icons.Outlined.Apps).forEach { (text, icon) ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary); Text(s[text]) }
    }
    Text(s["newNoWords"], color = MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable internal fun DemoBanner(s: Strings, onExit: () -> Unit) = Column { Notice(s["demoNotice"], Icons.Outlined.Info); TextButton(onClick = onExit) { Text(s["exitDemo"]) } }
