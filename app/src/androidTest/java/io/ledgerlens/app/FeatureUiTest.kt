package io.ledgerlens.app

import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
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
    private fun capture(name: String) {
        compose.waitForIdle(); val instrumentation = InstrumentationRegistry.getInstrumentation(); val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        java.io.File(instrumentation.targetContext.cacheDir, name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
    }
    @Test fun aLostBitcoinTransactionIsUnlockedOnlyAfterTheWarning() {
        val b = Account("b", "Bitcoin", Chain.BTC, Chain.BTC.path(0), "public", "bc1demo", 1); val id = "cd".repeat(32); val hour = 3_600_000L; val unlocked = mutableListOf<String>()
        fun state(status: TransferStatus, age: Long, chain: Chain = Chain.BTC, nonce: Long? = null) = PortfolioState(listOf(b), preferences = Preferences(language = "zh-TW"), snapshots = mapOf("b" to AccountSnapshot(listOf(nativePlaceholder(b)))),
            transfers = listOf(TransferRecord(id, "b", chain, chain.symbol, "bc1friend", "0.25", status, System.currentTimeMillis() - age, nonce = nonce)))
        var shown by mutableStateOf(state(TransferStatus.UNKNOWN, 2 * hour))
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}, features = FeatureActions(unlock = { unlocked += it })) } }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("−0.25").performClick()
        compose.onNodeWithText("滿 24 小時", substring = true).assertIsDisplayed(); compose.onNodeWithText("解除鎖定").assertDoesNotExist()
        compose.runOnIdle { shown = state(TransferStatus.PENDING, 48 * hour) }; compose.onNodeWithText("解除鎖定").assertDoesNotExist()
        compose.runOnIdle { shown = state(TransferStatus.UNKNOWN, 48 * hour) }; capture("v0111-unlock1.png")
        compose.onNodeWithText("解除鎖定").performClick(); compose.onNodeWithText("可能付兩次", substring = true).assertIsDisplayed(); capture("v0111-unlock2.png")
        compose.onNodeWithText("取消").performClick(); compose.runOnIdle { assertTrue(unlocked.isEmpty()) }
        compose.onNodeWithText("解除鎖定").performClick(); compose.onNodeWithText("我了解，解除鎖定").performClick(); compose.runOnIdle { assertEquals(listOf(id), unlocked) }
        compose.runOnIdle { shown = shown.copy(transferWork = true) }; compose.onNodeWithText("正在查詢⋯").assertIsNotEnabled()
        compose.runOnIdle { shown = state(TransferStatus.RELEASED, 48 * hour) }; compose.onNodeWithText("仍有可能成功", substring = true).assertIsDisplayed(); compose.onNodeWithText("解除鎖定").assertDoesNotExist(); capture("v0111-unlock3.png")
        compose.runOnIdle { shown = state(TransferStatus.RELEASED, hour, Chain.ETH, 5) }; compose.onNodeWithText("最多只會成功一筆", substring = true).assertIsDisplayed()
        compose.runOnIdle { shown = state(TransferStatus.EXPIRED, hour, Chain.TRON) }; compose.onNodeWithText("之後也不會再成功", substring = true).assertIsDisplayed(); capture("v0111-unlock4.png")
    }
    private fun received(): PortfolioState {
        val at = System.currentTimeMillis(); fun row(symbol: String, amount: String, contract: String?, tx: String) = Receipt(tx.repeat(64), "t", Chain.TRON, symbol, amount, at, "TPayer", contract)
        return funded().copy(receipts = mapOf("t" to ReceiptLog(listOf(row("USDT", "12.5", TRON_USDT, "1"), row("USDT", "999", "TFake", "2")), at, at), "e" to ReceiptLog(error = RECEIPT_KEY_NEEDED, attemptedAt = at)))
    }
    @Test fun activityListsReceivedAssetsAndKeepsFakeTokensAside() {
        val asked = mutableListOf<Boolean>()
        compose.setContent { LensTheme("light") { LensApp(received(), emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}, features = FeatureActions(receipts = { asked += it })) } }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("+12.5").assertIsDisplayed(); compose.onNodeWithText("−200").assertIsDisplayed()
        compose.onNodeWithText("收到").performClick(); compose.onAllNodesWithText("−200").assertCountEquals(0); compose.onAllNodesWithText("+999").assertCountEquals(0)
        compose.onNodeWithText("需要 Alchemy 金鑰", substring = true).assertIsDisplayed()
        scrollTo("顯示未驗證代幣（1）").performClick(); scrollTo("+999").performClick()
        compose.onNodeWithText("名稱可能是仿冒的", substring = true).assertIsDisplayed(); compose.onNodeWithText("TPayer").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick(); compose.onNodeWithContentDescription("更新交易與收款").performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), asked) }
        scrollTo("前往資料來源設定").performClick(); compose.onNodeWithText("儲存並測試連線").assertExists()
    }
    @Test fun largeAmountsHaveSeparatorsOnHomeDetailsAndActivity() {
        val q = Quote(BigDecimal.ONE, QuoteState.LIVE, 1); val state = received().let { s -> s.copy(
            snapshots = s.snapshots + ("t" to AccountSnapshot(listOf(Asset("t:$TRON_USDT", "t", Chain.TRON, "USDT", "Tether", BigDecimal("6574.060561"), TRON_USDT, 6, q)))),
            transfers = listOf(TransferRecord(txid, "t", Chain.TRON, "USDT", "Recipient", "200000.000000", TransferStatus.CONFIRMED, 1)),
            receipts = mapOf("t" to ReceiptLog(listOf(Receipt("3".repeat(64), "t", Chain.TRON, "USDT", "1234567.5", System.currentTimeMillis(), "TPayer", TRON_USDT)), 1, 1))) }
        var shown by mutableStateOf(PortfolioState())
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("預覽介面").performClick()
        scrollTo("2,400 TRX").assertExists(); scrollTo("Bitcoin · 62,000 USDT").performClick()
        compose.onNodeWithText("62,000").assertIsDisplayed(); compose.onNodeWithContentDescription("返回").performClick()
        scrollTo("離開預覽").performClick(); compose.runOnIdle { shown = state }
        scrollTo("6,574.060561 USDT").assertExists()
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("+1,234,567.5").performClick()
        compose.onNodeWithText("+1,234,567.5 USDT").assertIsDisplayed(); compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("−200,000.000000").performClick(); compose.onNodeWithText("−200,000.000000 USDT").assertIsDisplayed()
    }
    @Test fun homeShowsDayChangeAndAllocationUnlessPrivate() {
        val now = System.currentTimeMillis(); val btc = Account("b", "BTC 1", Chain.BTC, Chain.BTC.path(0), "k", "DEMO"); val ada = Account("a", "ADA 1", Chain.ADA, Chain.ADA.path(0), "k", "DEMO")
        fun holding(a: Account, quantity: Int, price: String) = a.id to AccountSnapshot(listOf(nativePlaceholder(a).copy(quantity = BigDecimal(quantity), balanceKnown = true, quote = Quote(BigDecimal(price), QuoteState.LIVE, now))))
        var shown by mutableStateOf(PortfolioState(listOf(btc, ada), mapOf(holding(btc, 1, "300"), holding(ada, 100, "1")), dayOpens = mapOf("BTC" to DayOpen(BigDecimal(250), now), "ADA" to DayOpen(BigDecimal("1.25"), now))))
        compose.setContent { LensTheme("dark") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("+6.67%  +25.00 USDT · 24 小時漲跌").assertIsDisplayed(); scrollTo("−20.00%").assertExists(); scrollTo("+20.00%").assertExists()
        scrollTo("資產佔比").performClick(); compose.onAllNodesWithText("75.0%", substring = true).onLast().assertExists(); compose.onNodeWithText("沒有報價的資產不列入", substring = true).assertExists()
        compose.runOnIdle { shown = shown.copy(preferences = Preferences(privacy = true)) }
        compose.onAllNodesWithText("%", substring = true).assertCountEquals(0)
    }
    @Test fun gainColorsCanBeSwapped() {
        var saved = Preferences()
        compose.setContent { var s by remember { mutableStateOf(PortfolioState()) }; LensTheme("light") { LensApp(s, emptyList(), null, {}, {}, {}, {}, {}, { saved = it; s = s.copy(preferences = it) }, {}, {}, {}) } }
        compose.onNodeWithText("設定").performClick(); compose.onNodeWithText("顯示").performClick(); compose.runOnIdle { assertTrue(saved.redUp) }
        scrollTo("綠漲紅跌").performClick(); compose.runOnIdle { assertFalse(saved.redUp) }
    }
    @Test fun removingAnAccountNeedsConfirmation() {
        var removed: String? = null
        compose.setContent { LensTheme("light") { LensApp(funded(), emptyList(), null, {}, {}, {}, {}, {}, {}, {}, { removed = it }, {}) } }
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("主帳戶").performClick(); compose.onNodeWithText("移除帳戶").performScrollTo().performClick()
        compose.runOnIdle { assertNull(removed) }
        compose.onAllNodesWithText("移除帳戶").onLast().performClick(); compose.runOnIdle { assertEquals("e", removed) }
    }

    private val refreshHome = "更新價格與餘額"; private val refreshActivity = "更新交易與收款"
    private val watched = Account("w", "交易所", Chain.TRON, "", "", "DEMO", watchOnly = true)
    private val running = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)
    private fun absent(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun PortfolioState.working(stage: BalanceStage, vararg ids: String) = copy(balanceWork = ids.associateWith { stage })
    private fun PortfolioState.with(id: String, edit: (AccountSnapshot) -> AccountSnapshot) = copy(snapshots = snapshots + (id to edit(snapshots.getValue(id))))
    private fun time(at: Long) = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))

    @Test fun anUnknownBalanceSaysWhetherItIsBeingRead() {
        val tron = Account("t", "TRON 1", Chain.TRON, Chain.TRON.path(0), "k", "DEMO")
        // Listed, but the first query has not started yet: it will by itself, so this is no failure.
        val unread = PortfolioState(listOf(tron), mapOf("t" to AccountSnapshot(listOf(nativePlaceholder(tron)), at = 0))); val reading = listOf(unread, unread.working(BalanceStage.MAIN, "t"))
        val failed = unread.with("t") { it.copy(error = "timeout", lastAttemptAt = 1) }; var shown by mutableStateOf(unread)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        for (state in reading) { compose.runOnIdle { shown = state }; scrollTo("正在查詢餘額…").assertIsDisplayed(); absent("餘額尚未取得"); absent("0 TRX") }
        compose.runOnIdle { shown = failed }; scrollTo("餘額尚未取得").assertIsDisplayed(); absent("正在查詢餘額…"); absent("0 TRX")
        compose.onNodeWithText("帳戶").performClick()
        for (state in reading) { compose.runOnIdle { shown = state }; compose.onNodeWithText("正在查詢餘額…", substring = true).assertIsDisplayed(); absent("餘額尚未取得") }
        compose.runOnIdle { shown = failed }; compose.onNodeWithText("餘額尚未取得", substring = true).assertIsDisplayed(); absent("正在查詢餘額…")
        compose.onNodeWithText("Ledger Lens").assertDoesNotExist()
    }
    @Test fun sendingWaitsForTokenNamesAndSaysSo() {
        val idle = funded(); var shown by mutableStateOf(idle.working(BalanceStage.TOKENS, "t"))
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        val both = "清單還沒列完：TRON\n讀完之前不能傳送。"
        compose.onNodeWithText(both, substring = true).assertExists(); compose.onNodeWithContentDescription(refreshHome).assertIsEnabled(); compose.onNodeWithText("傳送").assertIsNotEnabled()
        scrollTo("900 USDT").performClick(); compose.onAllNodesWithText("傳送").assertCountEquals(2); compose.onAllNodesWithText("傳送").onLast().assertIsNotEnabled()
        compose.runOnIdle { shown = idle }
        absent("清單還沒列完"); absent("讀完之前不能傳送"); compose.onAllNodesWithText("傳送").onLast().assertIsEnabled()
        compose.onNodeWithContentDescription("返回").performClick(); scrollTo("傳送").assertIsEnabled()
        // Interrupted reading stays visible, and a watched address has no send button to explain.
        compose.runOnIdle { shown = idle.with("t") { it.copy(minor = TOKENS_UNREAD, complete = false) } }
        compose.onNodeWithText("其他代幣還沒讀完", substring = true).assertExists(); compose.onNodeWithText("錢包總估值").assertExists(); absent(TOKENS_UNREAD)
        compose.runOnIdle { shown = PortfolioState(listOf(watched), mapOf("w" to AccountSnapshot(emptyList()))).working(BalanceStage.TOKENS, "w") }
        compose.onNodeWithText("清單還沒列完：TRON", substring = true).assertExists(); absent("讀完之前不能傳送")
    }
    @Test fun refreshRestsOnlyWhileEveryAccountIsBeingRead() {
        val idle = funded(); var shown by mutableStateOf(idle.working(BalanceStage.MAIN, "e", "t")); var asked = 0
        compose.setContent { LensTheme("dark") { LensApp(shown, emptyList(), null, { asked++ }, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithContentDescription(refreshHome).assertIsNotEnabled(); compose.onAllNodes(running).assertCountEquals(1)
        compose.runOnIdle { shown = idle.working(BalanceStage.MAIN, "e") }; compose.onAllNodes(running).assertCountEquals(1); compose.onNodeWithContentDescription(refreshHome).performClick()
        compose.runOnIdle { assertEquals(1, asked); shown = idle }; compose.onAllNodes(running).assertCountEquals(0); compose.onNodeWithContentDescription(refreshHome).assertIsEnabled()
    }
    @Test fun aFailedUpdateExplainsItselfUntilTheNextAttempt() {
        val offline = "Unable to resolve host \"api.trongrid.io\""; val base = funded(); val tron = base.accounts.last()
        val failed = base.copy(snapshots = base.snapshots + ("t" to AccountSnapshot(listOf(nativePlaceholder(tron)), error = offline, at = 0))); var shown by mutableStateOf(failed)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        scrollTo("以下鏈的資料沒有完整更新：TRON").assertIsDisplayed(); compose.onNodeWithText("連不上查詢服務", substring = true).assertIsDisplayed(); compose.onNodeWithText("按首頁右上角的更新圖示重試", substring = true).assertIsDisplayed()
        absent("先前的餘額與更新時間沒有改變"); scrollTo("餘額尚未取得").assertExists(); absent("0 TRX")
        compose.runOnIdle { shown = base.with("t") { it.copy(error = offline) } }; scrollTo("先前的餘額與更新時間沒有改變").assertIsDisplayed()
        compose.runOnIdle { shown = failed.working(BalanceStage.MAIN, "t") }; absent("以下鏈的資料沒有完整更新"); absent("連不上查詢服務")
    }
    @Test fun balanceAndPriceTimesAreSeparateAndUnknownStaysADash() {
        val balance = 1_790_000_000_000; val price = balance + 7_200_000; val older = balance - 7_200_000; val base = funded()
        val state = base.with("t") { s -> s.copy(at = balance, assets = s.assets.map { it.copy(quote = it.quote?.copy(at = price)) }) }; var shown by mutableStateOf(state)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        scrollTo("900 USDT").performClick(); compose.onNodeWithText("餘額更新時間").assertExists(); compose.onNodeWithText(time(balance)).assertExists(); compose.onNodeWithText("報價時間").assertExists(); compose.onNodeWithText(time(price)).assertExists()
        compose.runOnIdle { shown = state.with("t") { it.copy(at = 0) } }; compose.onNodeWithText(time(balance)).assertDoesNotExist(); compose.onNodeWithText("—").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        // Watched addresses are outside the total by default, but their age still matters when there is nothing else.
        val second = watched.copy(id = "w2"); fun at(time: Long) = AccountSnapshot(emptyList(), at = time)
        compose.runOnIdle { shown = PortfolioState(listOf(watched, second), mapOf("w" to at(balance), "w2" to at(older))) }; compose.onNodeWithText("餘額 " + time(older), substring = true).assertExists()
        compose.runOnIdle { shown = PortfolioState(listOf(watched), mapOf("w" to at(0))) }; compose.onNodeWithText("餘額 — ", substring = true).assertExists()
    }
    @Test fun addingAnAccountCanBeLeftWhileBusy() {
        var closed = 0; var open by mutableStateOf(true)
        compose.setContent { LensTheme("light") { if (open) AddAccountScreen(Strings("zh-TW"), true, { closed++; open = false }, {}, { _, _, _, _ -> }) } }
        compose.onNodeWithContentDescription("返回").assertIsEnabled().performClick(); compose.runOnIdle { assertEquals(1, closed); open = true }
        compose.onNodeWithContentDescription("返回").assertExists(); InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000) { closed == 2 }
    }
    @Test fun theWizardEndsWithTheStateOfTheImportedAccounts() {
        val accounts = funded().accounts; var work by mutableStateOf(mapOf("t" to BalanceStage.MAIN)); val done = ImportWizard(WizardStep.DONE, imported = listOf("t"))
        compose.setContent { LensTheme("light") { ImportWizardScreen(done, accounts, false, emptyList(), Strings("zh-TW"), FeatureActions(), {}, {}, {}, work) } }
        compose.onNodeWithText("正在自動取得餘額…").assertExists(); compose.onAllNodes(running).assertCountEquals(1)
        compose.runOnIdle { work = mapOf("t" to BalanceStage.TOKENS) }; compose.onNodeWithText("清單還沒列完：TRON", substring = true).assertExists(); compose.onAllNodes(running).assertCountEquals(0)
        compose.runOnIdle { work = mapOf("e" to BalanceStage.MAIN) }; compose.onNodeWithText("餘額查詢已完成").assertExists(); compose.onAllNodes(running).assertCountEquals(0)
    }

    private val at = 1_790_000_000_000
    /** Bitcoin was read, TRON is being read and Cardano failed after an earlier success. */
    private fun mixedReceipts(): PortfolioState { fun account(c: Chain) = Account(c.name, c.title, c, c.path(0), "k", "DEMO")
        val old = Receipt("4".repeat(64), "ADA", Chain.ADA, "ADA", "7", at, "Payer")
        return PortfolioState(listOf(Chain.BTC, Chain.TRON, Chain.ADA).map(::account), receiptWork = setOf("TRON"), receipts = mapOf("BTC" to ReceiptLog(emptyList(), at, at), "ADA" to ReceiptLog(listOf(old), at, at, "Connection reset")))
    }
    @Test fun activityNamesTheChainsStillBeingReadAndWhenTheRestWas() {
        val base = mixedReceipts().let { it.copy(accounts = it.accounts.take(2), receipts = it.receipts - "ADA") }; var shown by mutableStateOf(base)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("正在查詢收款紀錄：TRON").assertIsDisplayed(); compose.onAllNodes(running).assertCountEquals(1); absent("還沒有交易紀錄")
        compose.onNodeWithText("Bitcoin").performClick(); absent("正在查詢收款紀錄"); compose.onAllNodes(running).assertCountEquals(0)
        compose.onNodeWithText("收款查詢時間：", substring = true).assertIsDisplayed().assertTextContains(time(at), substring = true); compose.onNodeWithText("還沒有交易紀錄").assertIsDisplayed()
        compose.onNodeWithText("收到").performClick(); compose.onNodeWithText("沒有查到收款紀錄").assertIsDisplayed()
        // Neither read nor being read is not the same as empty.
        compose.runOnIdle { shown = base.copy(receiptWork = emptySet()) }; compose.onNodeWithText("TRON").performClick(); compose.onNodeWithText("還沒查詢收款紀錄", substring = true).assertIsDisplayed(); absent("沒有查到收款紀錄")
    }
    @Test fun failedReceiptsKeepOldRowsAndNeverLookEmpty() {
        var shown by mutableStateOf(mixedReceipts())
        compose.setContent { LensTheme("dark") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("活動").performClick(); val states = listOf("收款紀錄沒有更新", "正在查詢收款紀錄", "收款查詢時間")
        for (kind in listOf("全部", "收到")) { compose.onAllNodesWithText(kind).onFirst().performClick(); for (text in states) scrollTo(text).assertExists(); compose.onNodeWithText("連不上查詢服務", substring = true).assertExists(); compose.onNodeWithText("先前查到的紀錄會保留", substring = true).assertExists(); scrollTo("+7").assertExists() }
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0); compose.onNodeWithText("送出").performClick(); for (text in states) absent(text); compose.onAllNodes(running).assertCountEquals(0); compose.onNodeWithText("還沒有交易紀錄").assertIsDisplayed()
        val failed = mixedReceipts().let { it.copy(accounts = it.accounts.takeLast(1), receiptWork = emptySet(), receipts = mapOf("ADA" to ReceiptLog(error = "Connection reset"))) }
        val keyless = PortfolioState(listOf(funded().accounts.first()), receipts = mapOf("e" to ReceiptLog(error = RECEIPT_KEY_NEEDED)))
        for (kind in listOf("全部", "收到")) for (state in listOf(failed, keyless)) { compose.onAllNodesWithText(kind).onFirst().performClick(); compose.runOnIdle { shown = state }; absent("沒有查到收款紀錄"); absent("還沒有交易紀錄") }
        // A retry replaces the failure until it is known again.
        compose.runOnIdle { shown = failed.copy(receiptWork = setOf("ADA")) }; absent("收款紀錄沒有更新"); compose.onNodeWithText("正在查詢收款紀錄：Cardano").assertExists()
    }
    @Test fun activityRefreshStartsOnlyWhatIsShown() {
        val asked = mutableListOf<String>(); val open = funded().copy(accounts = funded().accounts.takeLast(1), receipts = mapOf("t" to ReceiptLog(at = at))); var shown by mutableStateOf(open)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}, onStatus = { asked += "sent" }, features = FeatureActions(receipts = { if (it) asked += "received" })) } }
        compose.onNodeWithText("活動").performClick(); val button = compose.onNodeWithContentDescription(refreshActivity)
        fun press(kind: String, vararg expected: String) { compose.onAllNodesWithText(kind).onFirst().performClick(); asked.clear(); button.assertIsEnabled().performClick(); compose.runOnIdle { assertEquals(expected.toList(), asked) } }
        press("全部", "sent", "received"); press("收到", "received"); press("送出", "sent")
        compose.runOnIdle { shown = open.copy(transfers = open.transfers.map { it.copy(status = TransferStatus.CONFIRMED) }) }; button.assertIsNotEnabled(); press("全部", "received")
        compose.runOnIdle { shown = open.copy(receiptWork = setOf("t")) }; compose.onNodeWithText("收到").performClick(); button.assertIsNotEnabled()
        compose.runOnIdle { shown = open.copy(accounts = open.accounts + open.accounts[0].copy(id = "t2"), receiptWork = setOf("t")) }; press("收到", "received")
        // The choice belongs to one visit.
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("活動").performClick(); compose.onAllNodesWithText("全部").onFirst().assertIsSelected()
    }
    @Test fun privateModeHidesAmountsButNotTheState() {
        val base = funded(); val raw = "provider said 900"; val hidden = base.copy(preferences = Preferences(privacy = true)).with("e") { it.copy(error = raw) }; var shown by mutableStateOf(hidden.working(BalanceStage.TOKENS, "t"))
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        scrollTo("清單還沒列完：TRON").assertExists(); scrollTo("以下鏈的資料沒有完整更新：Ethereum").assertExists(); compose.onNodeWithText("按首頁右上角的更新圖示重試", substring = true).assertExists(); absent(raw)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("••••")); absent("900 USDT")
        compose.runOnIdle { shown = hidden.copy(transferErrors = mapOf(txid to raw), receipts = mapOf("t" to ReceiptLog(error = raw))) }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("收款紀錄沒有更新：TRON", substring = true).assertExists(); compose.onNodeWithText("交易狀態沒有更新", substring = true).assertExists(); absent(raw); absent("−200")
        absent("技術細節"); compose.runOnIdle { shown = shown.copy(preferences = Preferences()) }; absent(raw)
        for (i in 0..1) { compose.onAllNodesWithText("技術細節").assertCountEquals(2)[i].performScrollTo().performClick(); compose.onAllNodesWithText(raw, substring = true).assertCountEquals(i + 1) }
    }
    @Test fun largeEnglishTextKeepsEverythingReachable() {
        val base = funded().copy(preferences = Preferences(language = "en")).with("t") { s -> s.copy(assets = s.assets.map { if (it.isStaking) it else it.copy(quantity = BigDecimal("1234567.123456")) }) }
        var shown by mutableStateOf(base.working(BalanceStage.TOKENS, "t").with("e") { it.copy(error = "timeout") }); var asked = 0
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { LensTheme("light") { LensApp(shown, emptyList(), null, { asked++ }, {}, {}, {}, {}, {}, {}, {}, {}) } } }
        scrollTo("Other tokens are still loading, so the list is not complete: TRON").assertIsDisplayed(); scrollTo("Not fully updated: Ethereum").assertIsDisplayed(); scrollTo("Cannot reach the data service").assertIsDisplayed()
        scrollTo("1,234,567.123456 USDT").assertIsDisplayed(); compose.onNodeWithContentDescription("Refresh prices and balances").performClick(); compose.runOnIdle { assertEquals(1, asked); shown = base }
        scrollTo("Send").performClick(); compose.onNodeWithText("Send which asset?").assertIsDisplayed()
    }
    @Test fun aManualStatusQueryIsVisibleAndAFailureKeepsTheTransaction() {
        val idle = funded(); var shown by mutableStateOf(idle)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}, onStatus = { shown = shown.copy(transferWork = true, transferErrors = emptyMap()) }) } }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("送出").performClick(); val button = compose.onNodeWithContentDescription(refreshActivity); button.performClick()
        compose.onNodeWithText("正在查詢交易狀態…").assertIsDisplayed(); button.assertIsNotEnabled()
        compose.runOnIdle { shown = shown.copy(transferWork = false, transferErrors = mapOf(txid to "Read timed out"), transfers = idle.transfers.map { it.copy(error = "Read timed out") }) }
        absent("正在查詢交易狀態"); compose.onNodeWithText("交易狀態沒有更新，交易維持原本的狀態", substring = true).assertIsDisplayed(); compose.onNodeWithText("連不上查詢服務", substring = true).assertIsDisplayed()
        compose.onNodeWithText("等待確認", substring = true).assertIsDisplayed(); absent("失敗"); button.assertIsEnabled().performClick(); absent("交易狀態沒有更新")
        compose.runOnIdle { shown = idle.copy(transfers = idle.transfers.map { it.copy(status = TransferStatus.CONFIRMED) }) }; absent("正在查詢交易狀態"); compose.onNodeWithText("已確認", substring = true).assertIsDisplayed(); button.assertIsNotEnabled()
    }
    @Test fun transactionsCanBeCheckedWhileReceiptsAreBeingRead() {
        val asked = mutableListOf<String>(); val base = funded().copy(accounts = funded().accounts.takeLast(1), receiptWork = setOf("t")); var shown by mutableStateOf(base)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}, onStatus = { asked += "sent" }, features = FeatureActions(receipts = { if (it) asked += "received" })) } }
        compose.onNodeWithText("活動").performClick(); val button = compose.onNodeWithContentDescription(refreshActivity)
        button.performClick(); compose.onNodeWithText("送出").performClick(); button.performClick(); compose.runOnIdle { assertEquals(listOf("sent", "sent"), asked); shown = base.copy(transferWork = true) }
        compose.onAllNodesWithText("全部").onFirst().performClick(); compose.onNodeWithText("正在查詢收款紀錄：TRON").assertIsDisplayed(); compose.onNodeWithText("正在查詢交易狀態…").assertIsDisplayed(); button.assertIsNotEnabled()
    }
    @Test fun accountDetailsExplainAnUnfinishedListWithoutTheMarker() {
        val state = funded().with("t") { it.copy(minor = "Read timed out\n$TOKENS_UNREAD", complete = false) }; var shown by mutableStateOf(state)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("TRON 1").performClick()
        compose.onNodeWithText(Strings("zh-TW")["tokensUnread"] + "\n連不上查詢服務，請檢查網路連線。").assertExists(); absent("Read timed out"); absent(TOKENS_UNREAD); absent("部分沒有報價的代幣還沒讀到")
        compose.onNodeWithText("技術細節").performScrollTo().performClick(); compose.onNodeWithText("Read timed out").assertExists(); absent(TOKENS_UNREAD)
        compose.runOnIdle { shown = state.working(BalanceStage.TOKENS, "t") }; compose.onNodeWithText("清單還沒列完：TRON", substring = true).assertExists(); absent("其他代幣還沒讀完"); absent("Read timed out")
        compose.runOnIdle { shown = state.working(BalanceStage.MAIN, "t") }; compose.onNodeWithText("正在查詢餘額…").assertExists(); absent("清單還沒列完")
        compose.runOnIdle { shown = state.with("t") { it.copy(minor = "Bad symbol") } }; compose.onNodeWithText("部分沒有報價的代幣還沒讀到，不影響總估值。\n原因不明。\n按首頁右上角的更新圖示重試。").assertExists(); absent("Bad symbol")
        compose.onNodeWithText("技術細節").performScrollTo().performClick(); compose.onNodeWithText("Bad symbol").assertExists()
    }
    @Test fun accountsStayUsableDuringBalanceUpdatesButNotDuringLedgerWork() {
        val base = funded(); var shown by mutableStateOf(base.working(BalanceStage.TOKENS, "t", "e")); var removed: String? = null; var verified: String? = null
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), "Ledger Flex", {}, {}, {}, {}, {}, {}, {}, { removed = it }, {}, onVerify = { id, _ -> verified = id }) } }
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("主帳戶").performClick(); compose.onNodeWithText("接收").performClick(); compose.onNodeWithText("在 Ledger 核對地址").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("e", verified); shown = base.copy(busy = true) }; compose.onNodeWithText("在 Ledger 核對地址").assertIsNotEnabled(); compose.runOnIdle { shown = base.working(BalanceStage.MAIN, "e") }
        compose.onAllNodesWithContentDescription("返回").onLast().performClick()
        compose.onNodeWithText("移除帳戶").performScrollTo().assertIsEnabled(); compose.runOnIdle { shown = base.copy(busy = true) }; compose.onNodeWithText("移除帳戶").assertIsNotEnabled()
        compose.runOnIdle { shown = base.working(BalanceStage.MAIN, "e") }; compose.onNodeWithText("移除帳戶").performClick(); compose.runOnIdle { assertNull(removed) }
        compose.onAllNodesWithText("移除帳戶").onLast().performClick(); compose.runOnIdle { assertEquals("e", removed) }
    }
    @Test fun accountButtonsStayInPlaceWhileTheStateChanges() {
        val done = funded()
        val states = mapOf("done" to done, "main" to done.working(BalanceStage.MAIN, "t"), "tokens" to done.working(BalanceStage.TOKENS, "t"), "error" to done.with("t") { it.copy(error = "Read timed out") },
            "warning" to done.with("t") { it.copy(warning = "api.trongrid.io: HTTP 500") }, "unread" to done.with("t") { it.copy(minor = TOKENS_UNREAD, complete = false) }, "limited" to done.with("t") { it.copy(scanLimited = true) })
        var shown by mutableStateOf(done)
        compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("TRON 1").performClick()
        fun places() = listOf("改名", "移除帳戶").map { compose.onNodeWithText(it).assertIsDisplayed().getBoundsInRoot() }
        val expected = places()
        for ((name, state) in states) { compose.runOnIdle { shown = state }; assertEquals(name, expected, places()) }
        compose.runOnIdle { shown = states.getValue("error") }; compose.onNodeWithText("連不上查詢服務", substring = true).performScrollTo().assertIsDisplayed()
    }
    @Test fun aWatchedAddressInsideAnImportedAccountSaysWhereItIsCounted() {
        val own = Account("o", "我的比特幣", Chain.BTC, Chain.BTC.path(0), "k", "DEMO"); val w = Account("w", "舊地址", Chain.BTC, "", "", "DEMO2", watchOnly = true, includedIn = "o"); val q = Quote(BigDecimal(100), QuoteState.LIVE, 1)
        fun holding(a: Account) = AccountSnapshot(listOf(nativePlaceholder(a).copy(quantity = BigDecimal.ONE, balanceKnown = true, quote = q)), at = 1)
        fun paid(a: Account) = ReceiptLog(listOf(Receipt(txid, a.id, Chain.BTC, "BTC", "0.5", 1)), at = 1, attemptedAt = System.currentTimeMillis())
        val state = PortfolioState(listOf(own, w), mapOf("o" to holding(own), "w" to holding(w)), Preferences(countWatched = true), receipts = mapOf("o" to paid(own), "w" to paid(w))); val label = "已算在「我的比特幣」裡"
        compose.setContent { LensTheme("light") { LensApp(state, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        val header = compose.onNodeWithText("錢包總估值", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text }; assertTrue("$header", "100.00 USDT" in header); scrollTo(label).assertExists()
        compose.onNodeWithText("活動").performClick(); compose.onAllNodesWithText("+0.5").assertCountEquals(1)
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText(label, substring = true).assertIsDisplayed(); capture("v0112-included.png"); compose.onNodeWithText("舊地址").performClick(); compose.onNodeWithText("Bitcoin · 只觀察 · $label").assertIsDisplayed()
    }
    @Test fun anOldTwdRateIsNamedWhereverItIsUsedAndMovesNothing() {
        val eth = Account("e", "主帳戶", Chain.ETH, Chain.ETH.path(0), "k", "DEMO"); val at = 1_700_000_000_000; val live = Quote(BigDecimal("32.1"), QuoteState.LIVE, at)
        val state = PortfolioState(listOf(eth), mapOf("e" to AccountSnapshot(listOf(nativePlaceholder(eth).copy(quantity = BigDecimal(2), balanceKnown = true, quote = Quote(BigDecimal(5000), QuoteState.LIVE, at))), at = at)), Preferences(currency = "TWD"), twdRate = live)
        val old = state.copy(twdRate = live.copy(state = QuoteState.STALE)); val note = " · 舊匯率"
        var shown by mutableStateOf(state); compose.setContent { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        fun button(text: String) = compose.onNodeWithText(text).getBoundsInRoot()
        val send = button("傳送"); compose.onNodeWithText("匯率 " + time(at), substring = true).assertIsDisplayed(); absent("舊匯率")
        compose.runOnIdle { shown = old }
        compose.onAllNodesWithText("NT$ 321,000").onFirst().assertIsDisplayed(); compose.onNodeWithText("10,000.00 USDT · 舊匯率 1 USDT = NT$ 32.1").assertIsDisplayed(); compose.onNodeWithText("匯率 " + time(at), substring = true).assertIsDisplayed()
        assertEquals("the buttons stay where they are", send, button("傳送")); capture("v0112-rate-home.png")
        scrollTo("Ethereum · 5,000 USDT").performClick(); compose.onNodeWithText("≈ NT$ 321,000$note").assertIsDisplayed(); compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText("舊匯率", substring = true).assertIsDisplayed(); capture("v0112-rate-accounts.png")
        compose.onNodeWithText("主帳戶").performClick(); compose.onNodeWithText("估值$note").assertIsDisplayed()
        compose.runOnIdle { shown = old.copy(preferences = old.preferences.copy(privacy = true)) }; absent("舊匯率")
        compose.runOnIdle { shown = old.copy(preferences = Preferences()) }; absent("舊匯率")
    }
}
