package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.*

/** The provider's own words. Private mode shows only what it showed before they could be folded away: messages that [Strings.explain] quotes, and with [strict] none that lack a translation. */
private fun sourceText(errors: List<String>, s: Strings, privacy: Boolean, strict: Boolean = false) =
    errors.filter { val shown = s.explain(it); !privacy || it in shown && !(strict && it == shown) }.flatMap { it.lines() }.distinct()

@Composable private fun TechnicalDetails(source: List<String>, s: Strings) {
    if (source.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = 48.dp)) { Text(s["failDetails"]); Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null) }
    if (open) Text(source.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
/** Always in this order: what happened, why, what is kept and how to try again. */
@Composable private fun Failure(title: String, errors: List<String>, next: String?, source: List<String>, s: Strings, icon: ImageVector = Icons.Outlined.CloudOff) =
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            val text = listOf(title) + s.plain(errors.joinToString("\n")).ifEmpty { null }.let(::listOfNotNull) + listOfNotNull(next)
            Text(text.joinToString("\n"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            TechnicalDetails(source, s)
        }
    } }

@Composable internal fun FailureNotice(title: String, errors: List<String>, next: String?, s: Strings, privacy: Boolean) = Failure(title, errors, next, sourceText(errors, s, privacy, strict = true), s)
@Composable internal fun HistoryFailure(error: String, s: Strings, privacy: Boolean) = Column {
    Text(s["historyError"] + "\n" + s.plain(error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    TechnicalDetails(sourceText(listOf(error), s, privacy), s)
}

/** One card for balances and prices together, short enough to leave the first asset on the screen. The provider's words stay in the account. */
@Composable internal fun HomeProblems(state: PortfolioState, s: Strings, preview: Boolean, onSources: () -> Unit) {
    if (preview) return
    val incomplete = state.accounts.filter { a -> state.balanceWork[a.id] != BalanceStage.MAIN && state.snapshots[a.id]?.let { it.error != null || it.warning != null } == true }
    val price = state.priceError
    if (incomplete.isEmpty() && price == null) return
    val snaps = incomplete.mapNotNull { state.snapshots[it.id] }; val failed = snaps.filter { it.error != null }
    val reasons = s.plain(snaps.mapNotNull { it.error ?: it.warning }.joinToString("\n")).lines().filter { it.isNotEmpty() }
    // Without a connection Binance is not to blame, and one reason is enough.
    val priceReasons = if (price == null || s["networkDown"] in reasons && price.lines().all(s::offline)) emptyList() else s.plain(price).lines()
    val balances = when { failed.isEmpty() -> null; failed.all { it.at > 0 } -> "balanceKept"; failed.none { it.at > 0 } -> "failNoBalance"; else -> "failSomeKept" }
    val partial = "failPartKept".takeIf { failed.size < snaps.size }
    val prices = if (price == null) null else if (state.assets.any { it.quote?.state == QuoteState.STALE && it.quote.price.signum() > 0 }) "failPriceKept" else "failPriceNone"
    Surface(onClick = onSources, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Outlined.CloudOff, null, tint = LocalLensColors.current.warning); Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (incomplete.isEmpty()) s["priceError"] else s["sourceIncomplete"] + incomplete.chainTitles() + if (price == null) "" else "\n" + s["failPriceToo"], style = MaterialTheme.typography.bodyMedium)
            Text(((reasons + priceReasons).distinct() + s.sentences(balances?.let(s::get), partial?.let(s::get), prices?.let(s::get)) + s["balanceRetry"]).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
            Text(s["sourceOpen"], color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        } }
    }
}

/** Has no layout of its own: the notices take the spacing of the column they are placed in. */
@Composable internal fun AccountProblems(a: Account, state: PortfolioState, s: Strings) {
    val snap = state.snapshots[a.id]; val privacy = state.preferences.privacy; val retry = s["balanceRetry"]
    if (state.readingBalance(a.id)) LoadingLine(s["balanceLoading"]) else {
        snap?.error?.let { Failure(s["syncError"], listOf(it), s[if (snap.at > 0) "balanceKept" else "failNoBalance"] + "\n" + retry, sourceText(listOf(it), s, privacy), s) }
        snap?.warning?.let { Failure(s["partialSync"], listOf(it), s["failPartKept"] + "\n" + retry, sourceText(listOf(it), s, privacy), s, Icons.Outlined.Info) }
        if (state.balanceWork[a.id] == BalanceStage.TOKENS) Notice(s["tokensLoading"] + a.chain.title, Icons.Outlined.HourglassTop)
        else snap?.minor?.let { minor ->
            val (broken, lost) = minor.lines().filter { it != TOKENS_UNREAD }.partition(::isBrokenContract)
            if (snap.tokensUnread) Failure(s["tokensUnread"], lost, null, sourceText(lost, s, privacy), s, Icons.Outlined.Info)
            else if (lost.isNotEmpty()) Failure(s["minorTokens"], lost, retry, sourceText(lost, s, privacy), s, Icons.Outlined.Info)
            if (broken.isNotEmpty()) Notice(s["tokenBroken"], Icons.Outlined.Info)
        }
    }
    if (snap?.scanLimited == true) Notice(s["scanLimited"], Icons.Outlined.Info)
}
