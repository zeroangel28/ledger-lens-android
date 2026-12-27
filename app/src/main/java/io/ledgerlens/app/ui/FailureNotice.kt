package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.*

/** In private mode, provider messages without a translation stay hidden. Several hosts often fail for one reason. */
private fun reasons(errors: List<String>, s: Strings, privacy: Boolean) = errors.map { it to s.explain(it) }.filter { (raw, text) -> !privacy || raw != text }.flatMap { it.second.lines() }.distinct()

@Composable internal fun FailureNotice(title: String, errors: List<String>, next: String?, s: Strings, privacy: Boolean) =
    Notice((listOf(title) + reasons(errors, s, privacy) + listOfNotNull(next)).joinToString("\n"), Icons.Outlined.CloudOff)
@Composable internal fun HistoryFailure(error: String, s: Strings, privacy: Boolean) =
    Text(s["historyError"] + "\n" + s.explain(error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

@Composable internal fun HomeProblems(state: PortfolioState, s: Strings, preview: Boolean, onSources: () -> Unit) {
    if (preview) return
    val incomplete = state.accounts.filter { a -> state.balanceWork[a.id] != BalanceStage.MAIN && state.snapshots[a.id]?.let { it.error != null || it.warning != null } == true }
    if (incomplete.isNotEmpty()) {
        val failed = incomplete.mapNotNull { state.snapshots[it.id] }
        Surface(onClick = onSources, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Outlined.CloudOff, null, tint = LocalLensColors.current.warning); Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(s["sourceIncomplete"] + incomplete.chainTitles())
                val details = reasons(failed.mapNotNull { it.error ?: it.warning }, s, state.preferences.privacy) + listOfNotNull(s["balanceKept"].takeIf { failed.any { it.error != null && it.at > 0 } }, s["balanceRetry"])
                Text(details.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                Text(s["sourceOpen"], color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            } }
        }
    }
    if (state.priceError != null) Notice(s["priceError"] + "\n" + s.explain(state.priceError), Icons.Outlined.CloudOff)
}

/** Has no layout of its own: the notices take the spacing of the column they are placed in. */
@Composable internal fun AccountProblems(a: Account, state: PortfolioState, s: Strings) {
    val snap = state.snapshots[a.id]; val stage = state.balanceWork[a.id]
    if (stage == BalanceStage.MAIN) LoadingLine(s["balanceLoading"]) else {
        snap?.error?.let { Notice(s["syncError"] + "\n" + s.explain(it), Icons.Outlined.CloudOff) }
        snap?.warning?.let { Notice(s["partialSync"] + "\n" + s.explain(it), Icons.Outlined.Info) }
        if (stage == BalanceStage.TOKENS) Notice(s["tokensLoading"] + a.chain.title, Icons.Outlined.HourglassTop)
        else snap?.minor?.let { Notice(if (snap.tokensUnread) s.explain(it) else s["minorTokens"] + "\n" + s.explain(it), Icons.Outlined.Info) }
    }
    if (snap?.scanLimited == true) Notice(s["scanLimited"], Icons.Outlined.Info)
}
