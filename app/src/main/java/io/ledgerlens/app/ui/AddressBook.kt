package io.ledgerlens.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.*

private val big = Modifier.fillMaxWidth().heightIn(min = 52.dp)

/** Addresses are never shortened here: only the full text tells a real one from a fake. */
@Composable internal fun ContactRow(c: Contact, showChain: Boolean, onClick: () -> Unit) = Column {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(c.name, style = MaterialTheme.typography.titleMedium)
        if (showChain) Text(c.chain.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(c.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
}

@Composable internal fun AddressBookPage(contacts: List<Contact>, s: Strings, onAdd: () -> Unit, onOpen: (Contact) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(s["bookHint"], color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (contacts.isEmpty()) Text(s["bookEmpty"]) else Column { contacts.sortedWith(compareBy({ it.chain }, { it.name.lowercase() })).forEach { c -> ContactRow(c, true) { onOpen(c) } } }
        Button(onClick = onAdd, modifier = big) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text(s["bookAdd"]) }
    }
}

/** [chain] is fixed when the address comes from a transfer; otherwise the user picks it. */
@Composable internal fun ContactForm(state: PortfolioState, s: Strings, chain: Chain?, prefill: String, onSave: (Chain, String, String, () -> Unit) -> Unit, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var picked by rememberSaveable { mutableStateOf(chain ?: Chain.ETH) }; var address by rememberSaveable { mutableStateOf(prefill) }; var name by rememberSaveable { mutableStateOf("") }
    val known = remember(state.accounts, state.contacts, state.transfers, state.receipts, picked) { state.knownAddresses(picked) }
    TransferWindow(s["bookAdd"], s, state.busy, onClose) {
        if (chain != null) Text(chain.title, color = MaterialTheme.colorScheme.primary)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chain.entries.forEach { c -> FilterChip(selected = picked == c, onClick = { picked = c }, enabled = !state.busy, label = { Text(c.title) }) } }
        OutlinedTextField(name, { name = it.take(60) }, label = { Text(s["bookNameLabel"]) }, placeholder = { Text(s["bookNameExample"]) }, enabled = !state.busy, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (chain != null) Text(address, fontFamily = FontFamily.Monospace) else {
            OutlinedTextField(address, { address = it.trim().take(200) }, label = { Text(s["recipient"] + " · " + picked.title) }, enabled = !state.busy, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { address = clipboard.getText()?.text.orEmpty().trim().take(200) }, enabled = !state.busy, modifier = big) { Text(s["paste"]) }
        }
        // A saved address is not questioned again when sending, so the question is asked here.
        var compared by rememberSaveable(picked, address) { mutableStateOf(false) }; val similar = known.lookalike(picked, address)
        similar?.let { LookalikeWarning(address, it, s); ComparedCheck(compared, s) { value -> compared = value } }
        Text(s["bookCheck"], color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { onSave(picked, address, name, onClose) }, enabled = !state.busy && name.isNotBlank() && address.length > 20 && (similar == null || compared), modifier = big) { Text(s[if (state.busy) "updating" else "watchlistDone"]) }
    }
}

@Composable internal fun ContactScreen(c: Contact, s: Strings, onRename: (String) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current; var copied by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }
    TransferWindow(c.name, s, false, onClose) {
        Text(c.chain.title, color = MaterialTheme.colorScheme.primary)
        Text(c.address, fontFamily = FontFamily.Monospace)
        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(c.address)); copied = true }, modifier = big) { Text(s[if (copied) "copied" else "copy"]) }
        Text(s["bookFixed"], color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { renaming = true }, modifier = big) { Text(s["rename"]) }
        TextButton(onClick = { deleting = true }, modifier = big) { Text(s["bookDelete"], color = MaterialTheme.colorScheme.error) }
    }
    if (renaming) { var name by remember { mutableStateOf(c.name) }
        AlertDialog(onDismissRequest = { renaming = false }, title = { Text(s["rename"]) }, text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onRename(name); renaming = false }, enabled = name.isNotBlank()) { Text(s["watchlistDone"]) } }, dismissButton = { TextButton(onClick = { renaming = false }) { Text(s["cancel"]) } }) }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text(s["bookDelete"]) }, text = { Text(c.name + "\n\n" + s["bookDeleteBody"]) },
        confirmButton = { TextButton(onClick = { deleting = false; onDelete() }) { Text(s["bookDelete"], color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onClick = { deleting = false }) { Text(s["cancel"]) } })
}

/** Both addresses in full, with the part that differs standing out. */
@Composable internal fun LookalikeWarning(address: String, known: KnownAddress, s: Strings) {
    val typed = normalizeForDisplay(address, known.address)
    val head = typed.commonPrefixWith(known.address).length; val tail = typed.commonSuffixWith(known.address).length.coerceAtMost(minOf(typed.length, known.address.length) - head)
    fun marked(text: String) = buildAnnotatedString { append(text.take(head)); withStyle(SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)) { append(text.substring(head, text.length - tail)) }; append(text.takeLast(tail)) }
    val source = s["known" + known.source.name].let { if (known.name == null) it else it.format(known.name) }
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Outlined.WarningAmber, null); Text(s["fakeTitle"], style = MaterialTheme.typography.titleMedium) }
            Text(s["fakeBody"].format(source), style = MaterialTheme.typography.bodyMedium)
            Text(s["fakeThis"], style = MaterialTheme.typography.labelMedium); Text(marked(typed), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            Text(source, style = MaterialTheme.typography.labelMedium); Text(marked(known.address), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
@Composable internal fun ComparedCheck(checked: Boolean, s: Strings, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 52.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(checked, null); Text(s["fakeChecked"]) }
/** Ethereum addresses may be typed with capitals that carry no difference; the known one is stored in lower case. */
private fun normalizeForDisplay(address: String, known: String) = address.trim().let { if (known.startsWith("0x") || known.startsWith("bc1")) it.lowercase() else it }
