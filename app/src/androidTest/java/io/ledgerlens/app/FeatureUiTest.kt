package io.ledgerlens.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal

class FeatureUiTest {
    @get:Rule val compose = createComposeRule()
    private fun scrollTo(text: String): SemanticsNodeInteraction {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true)); return compose.onAllNodesWithText(text, substring = true).onFirst()
    }
    @Test fun wizardGuidesEachChainAndExplainsRejection() {
        var w by mutableStateOf(ImportWizard()); var reads = 0
        val actions = FeatureActions(toggleChain = { w = w.toggle(it) }, startWizard = { w = w.start(it) }, readChain = { reads++; w = if (reads == 1) w.reading().failed("Ledger status 6985. x") else w.reading().succeeded("x") }, skipChain = { w = w.skipped() })
        compose.setContent { LensTheme("light") { ImportWizardScreen(w, emptyList(), false, emptyList(), Strings("zh-TW"), actions, { w = w.connected() }, {}, {}) } }
        compose.onNodeWithText("使用 USB 連接").performClick()
        compose.onNodeWithText("TRON").performClick(); compose.onNodeWithText("Bitcoin").performClick()
        compose.onNodeWithText("下一步").performScrollTo().performClick()
        compose.onNodeWithText("1. 在 Ledger 上打開 Ethereum App").assertIsDisplayed()
        compose.onAllNodesWithText("讀取帳戶").onLast().performScrollTo().performClick()
        compose.onNodeWithText("你在 Ledger 上按了拒絕", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("重試").performScrollTo().performClick()
        compose.onNodeWithText("1. 在 Ledger 上打開 TRON App").assertIsDisplayed()
        compose.onNodeWithText("先跳過這條鏈").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(WizardStep.DONE, w.step) }
    }
    @Test fun watchFormRequiresAnAddressAndPassesTheChosenChain() {
        var added: Triple<Chain, String, String>? = null
        compose.setContent { LensTheme("dark") { AddAccountScreen(Strings("zh-TW"), false, {}, {}, { c, a, n, _ -> added = Triple(c, a, n) }) } }
        compose.onNodeWithText("只觀察一個地址").performClick(); compose.onNodeWithText("加入觀察").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("TRON").performScrollTo().performClick(); compose.onNodeWithText("公開地址").performTextInput(TRON_USDT)
        compose.onNodeWithText("加入觀察").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(Triple(Chain.TRON, TRON_USDT, ""), added) }
    }
    @Test fun twdTotalStakingAndWatchedRowsAreLabelledAndPrivate() {
        val now = System.currentTimeMillis()
        val own = Account("a", "TRON 1", Chain.TRON, Chain.TRON.path(0), "k", "DEMO"); val other = Account("b", "交易所", Chain.ETH, "", "", "DEMO2", watchOnly = true)
        val q = Quote(BigDecimal.ONE, QuoteState.LIVE, now)
        val state = PortfolioState(listOf(own, other), mapOf(
            own.id to AccountSnapshot(listOf(nativePlaceholder(own).copy(quantity = BigDecimal(100), balanceKnown = true, quote = q), stakingAsset(own, STAKING_FROZEN, BigDecimal(900)).copy(quote = q))),
            other.id to AccountSnapshot(listOf(nativePlaceholder(other).copy(quantity = BigDecimal(5000), balanceKnown = true, quote = q)), warning = "eth.blockscout.com: HTTP 403", complete = false)), Preferences(currency = "TWD"), twdRate = q.copy(price = BigDecimal("33")))
        var shown by mutableStateOf(state)
        compose.setContent { LensTheme("dark") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("NT$ 33,000").assertIsDisplayed(); compose.onNodeWithText("總估值不含觀察地址").assertIsDisplayed()
        scrollTo("以下鏈的資料沒有完整更新：Ethereum").assertIsDisplayed(); scrollTo("TRX · 質押中").assertExists(); scrollTo("只觀察 · 交易所").performClick()
        compose.onAllNodesWithText("傳送").assertCountEquals(1) // only the home button behind this screen
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { shown = state.copy(preferences = state.preferences.copy(privacy = true)) }
        compose.onAllNodesWithText("NT$", substring = true).assertCountEquals(0)
    }
    @Test fun settingsExposeLockCurrencyAndConnectionTest() {
        var saved = Preferences(); var checks = 0
        compose.setContent { var s by remember { mutableStateOf(PortfolioState()) }
            LensTheme("light") { LensApp(s, emptyList(), null, {}, {}, {}, {}, {}, { saved = it; s = s.copy(preferences = it) }, {}, {}, {}, sources = SourceReport(listOf(SourceResult("ERC-20", "Blockscout", SourceStatus.BLOCKED))), features = FeatureActions(checkSources = { checks++ })) } }
        compose.onNodeWithText("設定").performClick()
        compose.onNodeWithText("安全").performClick(); scrollTo("30 分鐘").performClick(); compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("顯示").performClick(); scrollTo("台幣 TWD").performClick(); compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("資料來源").performClick(); scrollTo("儲存並測試連線").performClick(); scrollTo("來源拒絕連線").assertExists()
        compose.runOnIdle { assertEquals(30, saved.lockGraceMinutes); assertEquals("TWD", saved.currency); assertTrue(saved.appLock); assertEquals(1, checks) }
    }
    private val txid = "ab".repeat(32)
    private fun funded(): PortfolioState {
        val q = Quote(BigDecimal.ONE, QuoteState.LIVE, 1); val eth = Account("e", "主帳戶", Chain.ETH, Chain.ETH.path(0), "k", "DEMO"); val tron = Account("t", "TRON 1", Chain.TRON, Chain.TRON.path(0), "k", "DEMO")
        fun usdt(a: Account, c: String, n: Int) = Asset("${a.id}:$c", a.id, a.chain, "USDT", "Tether", BigDecimal(n), c, 6, q)
        return PortfolioState(listOf(eth, tron), mapOf(eth.id to AccountSnapshot(listOf(usdt(eth, ETH_USDT, 5))), tron.id to AccountSnapshot(listOf(usdt(tron, TRON_USDT, 900), stakingAsset(tron, STAKING_FROZEN, BigDecimal(50)).copy(quote = q)))),
            transfers = listOf(TransferRecord(txid, "t", Chain.TRON, "USDT", "Recipient", "200", TransferStatus.PENDING, 1)))
    }
    @Test fun homeSendsInThreeStepsAndSortsByValue() {
        var form by mutableStateOf(TransferUi()); var prepared = 0; val state = funded()
        compose.setContent { LensTheme("light") { LensApp(state, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}, transfer = form, onSend = { form = TransferUi(it) }, onTransferEdit = { r, a, m -> form = form.copy(recipient = r, amount = a, maximum = m) }, onPrepare = { prepared++ }) } }
        assertTrue(compose.onAllNodesWithText("TRON · 1 USDT").onFirst().getBoundsInRoot().top < compose.onNodeWithText("Ethereum · 1 USDT").getBoundsInRoot().top)
        compose.onNodeWithText("傳送").performClick(); compose.onNodeWithText("要傳送哪個資產？").assertIsDisplayed()
        compose.onAllNodesWithText("900 USDT").onLast().performClick()
        compose.runOnIdle { assertEquals("t:$TRON_USDT", form.assetId) }
        compose.onNodeWithText("下一步").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("收款地址 · TRON").performTextInput("TDemo"); compose.onNodeWithText("下一步").performScrollTo().performClick()
        compose.onNodeWithText("數量 · USDT").performTextInput("901"); compose.onNodeWithText("超過可用餘額").assertExists(); compose.onNodeWithText("估算費用並檢查交易").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("數量 · USDT").performTextReplacement("900"); compose.onNodeWithText("估算費用並檢查交易").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, prepared) }
        compose.onNodeWithContentDescription("返回").performClick(); compose.onNodeWithText("收款地址 · TRON").assertIsDisplayed()
    }
    @Test fun activityShowsPendingTransferAndWarnsAgainstResending() {
        compose.setContent { LensTheme("dark") { LensApp(funded(), emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("−200").performClick()
        compose.onNodeWithText("不用重送。", substring = true).assertIsDisplayed(); compose.onNodeWithText(txid).performScrollTo().assertIsDisplayed()
    }
    @Test fun removingAnAccountNeedsConfirmation() {
        var removed: String? = null
        compose.setContent { LensTheme("light") { LensApp(funded(), emptyList(), null, {}, {}, {}, {}, {}, {}, {}, { removed = it }, {}) } }
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("主帳戶").performClick(); compose.onNodeWithText("移除帳戶").performScrollTo().performClick()
        compose.runOnIdle { assertNull(removed) }
        compose.onAllNodesWithText("移除帳戶").onLast().performClick(); compose.runOnIdle { assertEquals("e", removed) }
    }
}
