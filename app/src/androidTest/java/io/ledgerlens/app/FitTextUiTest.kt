package io.ledgerlens.app

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.platform.app.InstrumentationRegistry
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** A phone of another width and font size. Overriding LocalDensity would not reach dialogs, nor the uneven growth of large system fonts. */
@Composable internal fun Phone(widthDp: Int, fontScale: Float, content: @Composable () -> Unit) = key(widthDp, fontScale) {
    AndroidView({ outer ->
        val phone = ContextThemeWrapper(outer, 0).apply { applyOverrideConfiguration(Configuration().apply { this.fontScale = fontScale; densityDpi = outer.resources.displayMetrics.widthPixels * 160 / widthDp }) }
        ComposeView(phone).apply { setContent { LensTheme("light") { Surface(Modifier.fillMaxSize(), content = content) } } }
    }, Modifier.fillMaxSize())
}
internal data class Drawn(val text: String, val layout: TextLayoutResult) {
    val size get() = layout.layoutInput.style.fontSize.value
    /** One pixel of tolerance, because sizes are rounded. */
    val cut get() = lines.joinToString("") != text || (0 until layout.lineCount).any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 } || layout.getLineBottom(layout.lineCount - 1) > layout.size.height + 1
    val lines get() = (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)) }
}
/** Texts of the topmost window only: the page behind a dialog stays composed. */
internal fun ComposeContentTestRule.drawn(): List<Drawn> {
    val nodes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
    return runOnUiThread { nodes.filter { it.root == nodes.last().root }.mapNotNull { node ->
        val found = mutableListOf<TextLayoutResult>(); node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        found.firstOrNull()?.let { Drawn(node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text ?: it.layoutInput.text.text, it) }
    } }
}
internal fun ComposeContentTestRule.show(state: PortfolioState, widthDp: Int = 411, fontScale: Float = 1f) = setContent { Phone(widthDp, fontScale) { LensApp(state, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }

class FitTextUiTest {
    @get:Rule val compose = createComposeRule()
    private val s = Strings("zh-TW")
    private val phones = listOf(1f, 1.3f, 1.5f, 2f).flatMap { scale -> listOf(320, 411).map { it to scale } }
    private val inNumber = Regex("[0-9.,+−%<-]")
    private fun assertNumbersWhole(where: String) {
        val amounts = compose.drawn().filter { d -> d.text.any(Char::isDigit) && !(d.text.length > 40 && ' ' !in d.text) }
        for (d in amounts) {
            for ((line, next) in d.lines.zipWithNext()) assertFalse("$where: ${d.lines}", inNumber.matches(line.takeLast(1)) && inNumber.matches(next.take(1)))
            assertFalse("$where cut off: ${d.lines}", d.cut)
            assertTrue("$where too small: ${d.text} ${d.size}", d.size > 9.99f)
        }
    }
    private fun press(text: String) {
        val found = compose.onAllNodes(hasText(text, substring = true) and hasClickAction())
        if (found.fetchSemanticsNodes().isEmpty()) compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text, substring = true))
        found.onFirst().performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle()
    }
    private fun back() { InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); compose.waitForIdle() }
    private fun holdings(chain: Chain, quantity: String, price: String) = Account(chain.name, "${chain.title} 1", chain, chain.path(0), "k", "DEMO").let { a ->
        a to AccountSnapshot(listOf(nativePlaceholder(a).copy(quantity = BigDecimal(quantity), balanceKnown = true, quote = Quote(BigDecimal(price), QuoteState.LIVE, now))), at = now) }
    private val now = System.currentTimeMillis(); private val txid = "a".repeat(64)
    private fun rich(currency: String): PortfolioState {
        val all = listOf(holdings(Chain.BTC, "157010.08339253", "104250.12"), holdings(Chain.ETH, "12345.123456789012345678", "12440.55"), holdings(Chain.TRON, "99999999999.123456", "0.31234"), holdings(Chain.ADA, "44999999999.123456", "0.87654"))
        val rates = mapOf(WatchCoin.ADA to "0.87654", WatchCoin.NIGHT to "0.0000004321", WatchCoin.ETH to "12440.55")
        return PortfolioState(all.map { it.first }, all.associate { (a, snapshot) -> a.id to snapshot }, Preferences(currency = currency), updatedAt = now, twdRate = Quote(BigDecimal("4.1234"), QuoteState.LIVE, now),
            watchQuotes = rates.mapValues { Quote(BigDecimal(it.value), QuoteState.LIVE, now) }, dayOpens = mapOf("BTC" to "94250.12", "ETH" to "13440.55", "TRX" to "0.3", "ADA" to "0.8").mapValues { DayOpen(BigDecimal(it.value), now) },
            transfers = listOf(TransferRecord(txid, "TRON", Chain.TRON, "TRX", "Recipient", "12345678901.123456", TransferStatus.CONFIRMED, now)),
            receipts = mapOf("ADA" to ReceiptLog(listOf(Receipt("b".repeat(64), "ADA", Chain.ADA, "ADA", "32345678901.123456", now, "Payer")), now, now)))
    }

    @Test fun numbersStayWholeOnEveryPage() {
        var phone by mutableStateOf(phones.first()); var shown by mutableStateOf(rich("USDT"))
        compose.setContent { Phone(phone.first, phone.second) { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        for ((p, currency) in phones.map { it to "USDT" } + phones.filter { it.second != 1.3f && it.first == 320 || it.second == 2f }.map { it to "TWD" }) {
            compose.runOnIdle { phone = p; shown = rich(currency) }; val at = "$p $currency"
            press("資產")
            for (text in listOf("錢包總估值", "資產佔比", "Bitcoin ·", "Ethereum ·", "TRON ·", "Cardano ·", "1 ADA", "1 ETH")) { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true)); assertNumbersWhole("$at home $text") }
            press("資產佔比"); compose.onNodeWithText(s["allocationBasis"]).assertExists(); assertNumbersWhole("$at allocation"); back()
            for (chain in listOf("Bitcoin ·", "Ethereum ·", "TRON ·", "Cardano ·")) { press(chain); compose.onNodeWithText("手續費用什麼付").assertExists(); assertNumbersWhole("$at $chain"); back() }
            press("傳送"); compose.onNodeWithText(s["pickSend"]).assertExists(); assertNumbersWhole("$at pick"); back()
            press("活動"); compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("+32,345,678,901.123456")); compose.onNodeWithText("+32,345,678,901.123456").assertExists(); assertNumbersWhole("$at activity")
            press("−12,345,678,901.123456"); compose.onNodeWithText("−12,345,678,901.123456 TRX").assertExists(); assertNumbersWhole("$at transfer"); back()
            press("+32,345,678,901.123456"); compose.onNodeWithText("+32,345,678,901.123456 ADA").assertExists(); assertNumbersWhole("$at receipt"); back()
            press("帳戶"); compose.onNodeWithText("99,999,999,999.123456 TRX").assertExists(); assertNumbersWhole("$at accounts")
            for (chain in Chain.entries) { press("${chain.title} 1"); compose.onNodeWithText("移除帳戶").assertExists(); assertNumbersWhole("$at account $chain"); back() }
        }
    }
    @Test fun theDayChangeIsTheLastLineOfEveryAsset() {
        var phone by mutableStateOf(phones.first()); compose.setContent { Phone(phone.first, phone.second) { LensApp(rich("USDT"), emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        for (p in phones) {
            compose.runOnIdle { phone = p }; compose.waitForIdle()
            for ((chain, change) in listOf("Bitcoin ·" to "+10.61%", "Ethereum ·" to "−7.44%", "TRON ·" to "+4.11%", "Cardano ·" to "+9.57%")) {
                compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(chain, substring = true))
                val price = compose.onNodeWithText(chain, substring = true, useUnmergedTree = true).fetchSemanticsNode(); val move = compose.onNodeWithText(change, useUnmergedTree = true).fetchSemanticsNode()
                assertTrue("$p $chain", move.positionInRoot.y >= price.positionInRoot.y + price.size.height - 1); assertEquals("$p $chain", price.positionInRoot.x, move.positionInRoot.x, 1f)
            }
        }
    }
    @Test fun historyNumbersStayWhole() {
        val today = LocalDate.parse("2026-10-09").toEpochDay(); var phone by mutableStateOf(phones.first())
        val history = PortfolioHistory((today - 20..today).map { HistoryPoint(it, BigDecimal("30876543210.12") + BigDecimal(today - it).movePointRight(9), 0) })
        compose.setContent { Phone(phone.first, phone.second) { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { HistoryChartCard(history, false, s) } } }
        for (p in phones) {
            compose.runOnIdle { phone = p }; compose.onNodeWithText("30876543210.12 USDT").assertExists(); assertNumbersWhole("$p history")
            press("查看每日資料"); compose.onAllNodesWithText("2026/09/19 UTC").onLast().assertExists(); assertNumbersWhole("$p table"); back()
        }
    }
    @Test fun onlyAbsurdTokenAmountsWrapAndTheyLoseNothing() {
        val digits = "1234567890".repeat(4); val huge = groupDigits(digits)
        compose.setContent { Phone(411, 2f) { Column { ListRow("GIFT", "TRON", {}, end = huge); ListRow("TRX", "TRON", {}, end = "99,999,999,999.123456 TRX"); ListRow("ADA", "Cardano", {}, end = "NT$ 999,999,999,999", endSub = "44,999,999,999.123456 ADA") } } }
        val all = compose.drawn().associateBy { it.text }
        all.getValue(huge).let { assertTrue(it.lines.size > 1); assertEquals(huge, it.lines.joinToString("")); assertEquals(10f, it.size, 0.01f); assertFalse(it.cut) }
        for (text in listOf("99,999,999,999.123456 TRX", "NT$ 999,999,999,999", "44,999,999,999.123456 ADA")) all.getValue(text).let { assertTrue(it.lines.toString(), it.lines.dropLast(1).all { line -> line.endsWith(" ") }); assertTrue(it.size >= 10f) }
    }
    @Test fun aSingleLineStaysInItsFrameWhateverItSays() {
        var phone by mutableStateOf(phones.first()); var shown by mutableStateOf("")
        compose.setContent { Phone(phone.first, phone.second) { Column(Modifier.padding(24.dp)) { listOf(MaterialTheme.typography.labelLarge, MaterialTheme.typography.headlineSmall, MaterialTheme.typography.bodyLarge).forEachIndexed { i, style ->
            Box(Modifier.testTag("frame$i")) { FitText(shown, style = style, singleLine = true) } } } } }
        fun frames() = (0..2).map { compose.onNodeWithTag("frame$it").fetchSemanticsNode() }
        for (p in phones) {
            compose.runOnIdle { phone = p; shown = "" }; val empty = frames().map { it.positionInRoot to it.size.height }
            for (text in listOf("餘額尚未取得", "部分估值 · 正在查詢餘額…", "Partial estimate · Checking balance…", "0 BTC", "12,345.123456789012345678 ETH", "99,999,999,999.123456 TRX", "NT$ 999,999,999,999")) {
                compose.runOnIdle { shown = text }; assertEquals("$p $text", empty, frames().map { it.positionInRoot to it.size.height })
                val texts = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes(); assertEquals(3, texts.size); assertNumbersWhole("$p")
                for ((frame, inner) in frames().zip(texts)) { val top = inner.positionInRoot.y - frame.positionInRoot.y; assertTrue("$p $text $top ${inner.size} ${frame.size}", top >= -1f && top + inner.size.height <= frame.size.height + 1) }
            }
        }
    }
    @Test fun usualAmountsKeepTheirSizeAndPlace() {
        compose.setContent { Phone(411, 1f) { Column { ListRow("BTC", "Bitcoin · 62,000 USDT", {}, end = "9,734,625.17 USDT", endSub = "157.010083 BTC"); DetailLine("1 ETH", "6,666.67 ADA", amount = true); FitText("12,345.67 USDT", singleLine = true) } } }
        val sizes = compose.drawn().associate { it.text to (it.size to it.lines.size) }
        assertEquals(mapOf("BTC" to (16f to 1), "Bitcoin · 62,000 USDT" to (12f to 1), "9,734,625.17 USDT" to (16f to 1), "157.010083 BTC" to (12f to 1), "1 ETH" to (16f to 1), "6,666.67 ADA" to (16f to 1), "12,345.67 USDT" to (16f to 1)), sizes)
        assertEquals(compose.onNodeWithText("BTC", useUnmergedTree = true).getBoundsInRoot().top, compose.onNodeWithText("9,734,625.17 USDT", useUnmergedTree = true).getBoundsInRoot().top)
    }
    @Test fun privateAmountsLookTheSameWhateverTheyAre() {
        fun hidden(state: PortfolioState) = state.copy(preferences = state.preferences.copy(privacy = true))
        val little = rich("USDT").let { r -> r.copy(snapshots = r.snapshots.mapValues { (_, snapshot) -> snapshot.copy(assets = snapshot.assets.map { it.copy(quantity = it.quantity.movePointLeft(6)) }) }) }
        var shown by mutableStateOf(hidden(little)); compose.setContent { Phone(320, 2f) { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        fun look() = compose.drawn().map { Triple(it.text, it.size, it.layout.size) }
        for (page in listOf("資產", "帳戶")) {
            press(page); compose.runOnIdle { shown = hidden(little) }; val expected = look(); assertTrue(expected.any { it.first == "••••" })
            compose.runOnIdle { shown = hidden(rich("USDT")) }; assertEquals(expected, look())
        }
    }
    @Test fun theSendReviewKeepsItsPlainLines() {
        val long = "99999999999.123456 TRX + ≤ 12345678.123456 TRX"
        compose.setContent { Phone(320, 2f) { DetailLine("total", long) } }
        assertEquals(16f, compose.drawn().single { it.text == long }.size, 0f)
    }
}
