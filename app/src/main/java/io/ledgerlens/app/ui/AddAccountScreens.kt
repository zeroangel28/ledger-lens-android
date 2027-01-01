package io.ledgerlens.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.ledger.NearbyLedger
import io.ledgerlens.app.model.*

/** Callbacks for features added after the first screens; defaults keep previews and tests short. */
data class FeatureActions(
    val openWizard: () -> Unit = {}, val closeWizard: () -> Unit = {}, val toggleChain: (Chain) -> Unit = {}, val startWizard: (Int) -> Unit = {},
    val readChain: () -> Unit = {}, val skipChain: () -> Unit = {}, val watch: (Chain, String, String, () -> Unit) -> Unit = { _, _, _, _ -> },
    val rename: (String, String) -> Unit = { _, _ -> }, val checkSources: () -> Unit = {},
    val receipts: (Boolean) -> Unit = {}, val unlock: (String) -> Unit = {},
    val saveContact: (Chain, String, String, () -> Unit) -> Unit = { _, _, _, _ -> }, val renameContact: (String, String) -> Unit = { _, _ -> }, val deleteContact: (String) -> Unit = {}, val deleteRecords: () -> Unit = {}
)

private val big = Modifier.fillMaxWidth().heightIn(min = 52.dp)
@Composable private fun Choice(title: String, hint: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
    }
    HorizontalDivider()
}

@Composable fun AddAccountScreen(s: Strings, busy: Boolean, onClose: () -> Unit, onLedger: () -> Unit, onWatch: (Chain, String, String, () -> Unit) -> Unit) {
    var page by rememberSaveable { mutableStateOf("choose") }
    TransferWindow(s[when (page) { "watch" -> "addWatch"; "fresh" -> "addFresh"; else -> "addAccount" }], s, false, { if (page == "choose") onClose() else page = "choose" }) {
        when (page) {
            "choose" -> Column {
                Preparation(s)
                HorizontalDivider(Modifier.padding(top = 20.dp))
                Choice(s["addLedger"], s["addLedgerHint"], Icons.Outlined.Usb, !busy, onLedger)
                Choice(s["addWatch"], s["addWatchHint"], Icons.Outlined.Visibility) { page = "watch" }
                Choice(s["addFresh"], s["addFreshHint"], Icons.Outlined.Info) { page = "fresh" }
            }
            "fresh" -> {
                for (i in 1..5) Text("$i. " + s["freshStep$i"])
                Notice(s["freshWarning"], Icons.Outlined.Shield)
                Button(onClick = onLedger, enabled = !busy, modifier = big) { Text(s["freshDone"]) }
            }
            else -> WatchForm(s, busy) { chain, address, name -> onWatch(chain, address, name, onClose) }
        }
    }
}
@Composable private fun WatchForm(s: Strings, busy: Boolean, onAdd: (Chain, String, String) -> Unit) {
    var chain by rememberSaveable { mutableStateOf(Chain.ETH) }; var address by rememberSaveable { mutableStateOf("") }; var name by rememberSaveable { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chain.entries.forEach { c -> FilterChip(selected = chain == c, onClick = { chain = c }, enabled = !busy, label = { Text(c.title) }) } }
    OutlinedTextField(address, { address = it.trim().take(200) }, label = { Text(s["watchAddress"]) }, enabled = !busy, minLines = 2, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(name, { name = it.take(60) }, label = { Text(s["accountName"]) }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
    if (chain == Chain.BTC || chain == Chain.ADA) Notice(s["watchPartial"], Icons.Outlined.Info)
    Text(s["watchTotals"], color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { onAdd(chain, address, name) }, enabled = !busy && address.length > 20, modifier = big) { Text(s[if (busy) "updating" else "watchAdd"]) }
}

@Composable fun ImportWizardScreen(w: ImportWizard, accounts: List<Account>, busy: Boolean, devices: List<NearbyLedger>, s: Strings, actions: FeatureActions, onUsb: () -> Unit, onScan: () -> Unit, onBle: (String) -> Unit, work: Map<String, BalanceStage> = emptyMap()) {
    TransferWindow(s["addLedger"], s, false, actions.closeWizard) {
        LinearProgressIndicator(progress = { (w.step.ordinal + 1) / 4f }, modifier = Modifier.fillMaxWidth())
        when (w.step) {
            WizardStep.CONNECT -> {
                Text(s["wizConnect"], style = MaterialTheme.typography.titleLarge); Text(s["wizConnectHint"], color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Choice(s["usb"], s["wizUsbHint"], Icons.Outlined.Usb, !busy, onUsb)
                    Choice(s["ble"], s["wizBleHint"], Icons.Outlined.Bluetooth, !busy, onScan)
                    devices.forEach { d -> Choice(d.name, d.address.takeLast(5), Icons.Outlined.Link, !busy) { onBle(d.address) } }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            WizardStep.CHAINS -> {
                var advanced by rememberSaveable { mutableStateOf(false) }; var index by rememberSaveable { mutableStateOf("0") }
                val valid = index.toIntOrNull()?.let { it in 0..1000 } == true
                Text(s["wizChains"], style = MaterialTheme.typography.titleLarge); Text(s["wizChainsHint"], color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column { Chain.entries.forEach { c ->
                    Row(Modifier.fillMaxWidth().toggleable(c in w.chains, role = Role.Checkbox) { actions.toggleChain(c) }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(c.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Checkbox(c in w.chains, null)
                    }
                    HorizontalDivider()
                } }
                TextButton(onClick = { advanced = !advanced }, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["wizAdvanced"]) }
                if (advanced) OutlinedTextField(index, { index = it.take(4) }, label = { Text(s["index"]) }, isError = !valid, supportingText = { Text(s["wizIndexHint"]) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Button(onClick = { actions.startWizard(index.toInt()) }, enabled = valid && w.chains.isNotEmpty(), modifier = big) { Text(s["wizStart"]) }
            }
            WizardStep.DEVICE -> w.chain?.let { chain ->
                Text("${w.position + 1} / ${w.chains.size}", color = MaterialTheme.colorScheme.onSurfaceVariant); Text(chain.title, style = MaterialTheme.typography.headlineSmall)
                Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s["wizOnLedger"], color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("1. " + s["wizOpenApp"].format(chain.title), fontWeight = FontWeight.SemiBold)
                        Text("2. " + s["wizPressRead"], fontWeight = FontWeight.SemiBold)
                        Text("3. " + s[if (chain == Chain.BTC) "wizApproveKey" else "wizApproveAddress"], fontWeight = FontWeight.SemiBold)
                    }
                }
                w.problem?.let { p ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(s["problem" + p.name]); if (p == LedgerProblem.OTHER) Text(w.detail.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (w.working) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(s["wizWaiting"]) }
                Button(onClick = actions.readChain, enabled = !w.working && !busy, modifier = big) { Text(s[if (w.problem == null) "wizRead" else "wizRetry"]) }
                TextButton(onClick = actions.skipChain, enabled = !w.working, modifier = big) { Text(s["wizSkip"]) }
            }
            WizardStep.DONE -> {
                val added = accounts.filter { it.id in w.imported }; val main = added.any { work[it.id] == BalanceStage.MAIN }
                val names = added.filter { work[it.id] == BalanceStage.TOKENS }.map { it.chain.title }.distinct()
                Text(s[if (added.isEmpty()) "wizNone" else "wizDone"], style = MaterialTheme.typography.titleLarge)
                if (added.isNotEmpty()) Text(when { main -> s["wizFetching"]; names.isNotEmpty() -> s["tokensLoading"] + names.joinToString("、"); else -> s["wizFetched"] }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                added.forEach { a -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.Check, null, tint = LocalLensColors.current.success); Text(a.name, style = MaterialTheme.typography.titleMedium) } }
                if (main) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(onClick = actions.closeWizard, modifier = big) { Text(s["close"]) }
            }
        }
    }
}

@Composable fun LockScreen(s: Strings, onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(32.dp), verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
            Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text(s["lockTitle"], style = MaterialTheme.typography.headlineSmall)
            Text(s["lockBody"], color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onUnlock, modifier = big) { Text(s["unlock"]) }
        }
    }
}

@Composable internal fun SourcePanel(report: SourceReport, s: Strings) {
    if (report.running) LinearProgressIndicator(Modifier.fillMaxWidth())
    report.results.forEach { r ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (r.status == SourceStatus.OK) Icons.Outlined.Check else Icons.Outlined.CloudOff, null, tint = if (r.status == SourceStatus.OK) LocalLensColors.current.success else MaterialTheme.colorScheme.error)
            Column { Text("${r.label} · ${r.provider}"); Text(s["source" + r.status.name], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (r.status != SourceStatus.OK && r.provider in setOf("Blockscout", "TronGrid", "Koios")) Text(s["sourceAdd" + r.provider], style = MaterialTheme.typography.bodySmall) }
        }
    }
}
