package io.ledgerlens.app.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import io.ledgerlens.app.model.*
import java.math.BigDecimal

private fun number(n: BigDecimal) = n.stripTrailingZeros().toPlainString()
@Composable internal fun TransferWindow(title: String, s: Strings, locked: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = { if (!locked) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = !locked, dismissOnClickOutside = false)) {
        val view = LocalView.current; val lightBars = MaterialTheme.colorScheme.background.luminance() > 0.5f
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.let { window ->
            window.setDimAmount(0f)
            WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = lightBars; isAppearanceLightNavigationBars = lightBars }
        } }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose, enabled = !locked) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, s["back"]) }
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(8.dp))
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp), content = content)
            }
        }
    }
}

@Composable fun ReceiveScreen(a: Account, s: Strings, busy: Boolean, connection: String?, onClose: () -> Unit, onConnect: () -> Unit, onVerify: (Int) -> Unit, asset: Asset? = null, onGenerate: (() -> Unit)? = null) {
    val clipboard = LocalClipboardManager.current; val context = LocalContext.current
    var selectedIndex by rememberSaveable(a.id) { mutableIntStateOf(a.receiveIndex) }
    var lastIssuedIndex by rememberSaveable(a.id) { mutableIntStateOf(a.receiveIndex) }
    LaunchedEffect(a.receiveIndex) {
        if (lastIssuedIndex != a.receiveIndex) { selectedIndex = a.receiveIndex; lastIssuedIndex = a.receiveIndex }
    }
    val receiving = remember(a.id, a.publicKey, selectedIndex) { a.receivingAddress(selectedIndex) }
    var copied by remember(receiving.address) { mutableStateOf(false) }
    val qr = remember(receiving.address) {
        val matrix = MultiFormatWriter().encode(receiving.address, BarcodeFormat.QR_CODE, 640, 640)
        val pixels = IntArray(640 * 640) { i -> if (matrix[i % 640, i / 640]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
        Bitmap.createBitmap(pixels, 640, 640, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    TransferWindow(s["receive"] + " " + (asset?.symbol ?: a.chain.symbol), s, busy, onClose) {
        Text(s["onlyNetwork"].format(a.chain.title), style = MaterialTheme.typography.titleMedium)
        Text(a.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Image(qr, s["receiveQr"], Modifier.align(Alignment.CenterHorizontally).widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f).background(Color.White))
        Text(receiving.address, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(receiving.address)); copied = true }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s[if (copied) "copied" else "copy"]) }
            OutlinedButton(onClick = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, receiving.address), s["share"])) }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["share"]) }
        }
        if (!a.watchOnly) {
            Button(onClick = { if (connection == null) onConnect() else onVerify(selectedIndex) }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(s[if (connection == null) "connectVerify" else "verifyAddress"]) }
            Text(s["verifyHint"], color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (a.canRotateReceivingAddress) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selectedIndex-- }, enabled = !busy && selectedIndex > 0) { Icon(Icons.Outlined.ChevronLeft, s["previousReceive"]) }
                Text(s["receiveNumber"] + " #" + (selectedIndex + 1), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { selectedIndex++ }, enabled = !busy && selectedIndex < a.receiveIndex) { Icon(Icons.Outlined.ChevronRight, s["nextReceive"]) }
            }
            if (onGenerate != null) TextButton(onClick = onGenerate, enabled = !busy && a.receiveIndex < MAX_RECEIVE_INDEX, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(s[if (busy) "updating" else "newReceive"]) }
            Text(s["newReceiveHint"], color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        } else Text(s[if (a.watchOnly) "watchReceiveHint" else "singleReceiveHint"], color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        if (!a.watchOnly) Advanced(s) { Text("m/" + receiving.path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable fun SendScreen(form: TransferUi, asset: Asset, account: Account, s: Strings, connection: String?, onClose: () -> Unit, onConnect: () -> Unit,
    onEdit: (String, String, Boolean) -> Unit, onScan: () -> Unit, onPrepare: () -> Unit, onConfirm: () -> Unit, newRecipient: Boolean = false, privacy: Boolean = false, onActivity: () -> Unit = onClose,
    contacts: List<Contact> = emptyList(), contact: Contact? = null, similar: KnownAddress? = null, onSaveContact: () -> Unit = {}) {
    val clipboard = LocalClipboardManager.current
    var amountStep by rememberSaveable(asset.id) { mutableStateOf(false) }
    val draft = form.draft; val signing = form.working && draft != null
    // "Maximum" is the balance itself. It stays covered in private mode, but nothing can be signed before the amount has been seen.
    var uncovered by rememberSaveable(draft?.expiresAt) { mutableStateOf(false) }; val covered = privacy && form.maximum && !signing && !uncovered
    // Asked again for every new estimate. Without this tick an address that looks like another one is never signed for.
    var compared by rememberSaveable(draft?.recipient, draft?.expiresAt) { mutableStateOf(false) }
    val big = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val back = { when { form.stage == "submitted" -> onClose(); draft != null -> onEdit(form.recipient, form.amount, form.maximum); amountStep -> amountStep = false; else -> onClose() } }
    TransferWindow(s[when { signing -> "signTitle"; draft != null -> "reviewTransaction"; else -> "send" }] + if (draft == null) " " + asset.symbol else "", s, form.working, back) {
        if (form.stage != "submitted") LinearProgressIndicator(progress = { if (draft != null) 1f else if (amountStep) 2 / 3f else 1 / 3f }, modifier = Modifier.fillMaxWidth())
        when {
            form.stage == "submitted" -> {
                val (icon, words) = when (form.submission) { Submission.ACCEPTED -> Icons.Outlined.HourglassTop to "sent"; Submission.UNCERTAIN -> Icons.Outlined.Info to "unsure"; Submission.REFUSED -> Icons.Outlined.ErrorOutline to "refused" }
                Icon(icon, null, Modifier.size(40.dp), tint = if (form.submission == Submission.REFUSED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Text(s[words + "Title"], style = MaterialTheme.typography.headlineSmall); Text(s[words + "Body"], color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onActivity, modifier = big) { Text(s["viewProgress"]) }
                TextButton(onClick = onClose, modifier = big) { Text(s["close"]) }
            }
            draft != null -> {
                Text((if (covered) "••••" else number(draft.amount)) + " " + draft.symbol, style = MaterialTheme.typography.headlineMedium)
                Text(s["recipient"], style = MaterialTheme.typography.labelLarge)
                contact?.let { Text(it.name, style = MaterialTheme.typography.titleMedium) }
                Text(draft.recipient, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                if (signing) {
                    Text(s["signCompare"], style = MaterialTheme.typography.titleMedium)
                    Text(s["signAfter"].format(draft.chain.title), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    similar?.let { LookalikeWarning(draft.recipient, it, s); ComparedCheck(compared, s) { value -> compared = value } }
                    if (newRecipient) Notice(s["newRecipient"], Icons.Outlined.Info)
                    val native = asset.contract == null
                    Column {
                        DetailLine(s["from"], account.name)
                        DetailLine(s["network"], draft.chain.title + " · Mainnet")
                        DetailLine(s["networkFee"], "≤ " + number(draft.fee) + " " + draft.chain.symbol)
                        if (draft.extraNative.signum() > 0) DetailLine(s["attachedAda"], number(draft.extraNative) + " ADA")
                        DetailLine(s["totalDebit"], if (covered) "••••" else if (native) number(draft.amount + draft.fee) + " " + draft.symbol else number(draft.amount) + " " + draft.symbol + " + ≤ " + number(draft.fee + draft.extraNative) + " " + draft.chain.symbol)
                    }
                    Text(s["openAppFirst"].format(draft.chain.title), style = MaterialTheme.typography.titleMedium)
                    Text(s["reviewWarning"], color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (connection == null) OutlinedButton(onClick = onConnect, modifier = big) { Text(s["connect"]) }
                }
                if (covered) {
                    Text(s["coveredHint"], color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { uncovered = true }, modifier = big) { Icon(Icons.Outlined.Visibility, null); Spacer(Modifier.width(8.dp)); Text(s["uncover"]) }
                } else Button(onClick = onConfirm, enabled = !form.working && connection != null && (similar == null || compared), modifier = big) { Icon(Icons.Outlined.Security, null); Spacer(Modifier.width(8.dp)); Text(s["confirmOnLedger"]) }
                if (!signing) TextButton(onClick = { onEdit(form.recipient, form.amount, form.maximum) }, modifier = big) { Text(s["edit"]) }
            }
            !amountStep -> {
                OutlinedTextField(form.recipient, { onEdit(it, form.amount, form.maximum) }, label = { Text(s["recipient"] + " · " + asset.chain.title) }, supportingText = contact?.let { { Text(s["bookIs"].format(it.name)) } }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onScan, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Outlined.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text(s["scanQr"]) }
                    OutlinedButton(onClick = { onEdit(clipboard.getText()?.text.orEmpty().trim(), form.amount, form.maximum) }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(s["paste"]) }
                }
                similar?.let { LookalikeWarning(form.recipient, it, s) }
                Text(s["networkMustMatch"].format(asset.chain.title), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { amountStep = true }, enabled = form.recipient.isNotBlank(), modifier = big) { Text(s["wizStart"]) }
                if (contact == null && form.recipient.length > 20) TextButton(onClick = onSaveContact, modifier = big) { Text(s["bookSave"]) }
                if (contacts.isNotEmpty()) Column { Text(s["setBook"], style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); contacts.forEach { c -> ContactRow(c, false) { onEdit(c.address, form.amount, form.maximum) } } }
            }
            else -> {
                val typed = form.amount.toBigDecimalOrNull()
                val over = !form.maximum && asset.balanceKnown && typed != null && typed > asset.quantity
                OutlinedTextField(form.amount, { onEdit(form.recipient, it, false) }, label = { Text(s["amount"] + " · " + asset.symbol) }, enabled = !form.working && !form.maximum, isError = over,
                    supportingText = { Text(if (over) s["overBalance"] else s["available"] + " " + if (privacy) "••••" else if (asset.balanceKnown) number(asset.quantity) + " " + asset.symbol else s["unknownBalance"]) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                FilterChip(selected = form.maximum, onClick = { onEdit(form.recipient, form.amount, !form.maximum) }, enabled = !form.working, label = { Text(s["maximum"]) })
                Text(s["feeNote"].format(asset.chain.symbol), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onPrepare, enabled = !form.working && form.recipient.isNotBlank() && !over && (form.maximum || typed != null && typed.signum() > 0), modifier = big) { Text(s["estimateReview"]) }
            }
        }
        if (form.working) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(s[form.stage ?: "preparing"]) }
        form.error?.let { Text(s.explain(it), color = MaterialTheme.colorScheme.error) }
    }
}
