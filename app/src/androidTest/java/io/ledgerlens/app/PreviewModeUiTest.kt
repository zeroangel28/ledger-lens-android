package io.ledgerlens.app

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal

class PreviewModeUiTest {
    @get:Rule val compose = createComposeRule()
    private val label = "示範資料 · 不代表真實持倉或即時價格"; private val exit = "離開預覽"
    private var state by mutableStateOf(PortfolioState())
    private val asked = mutableListOf<String>()
    private var watch: (() -> Unit) -> Unit = {}
    private fun open(preferences: Preferences = Preferences(), scale: Float = 1f) {
        state = PortfolioState(preferences = preferences)
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { LensTheme("light") {
            LensApp(state, emptyList(), null, { asked += "balances" }, {}, {}, {}, {}, {}, {}, { id -> asked += "remove"; state = state.copy(accounts = state.accounts.filter { it.id != id }) }, {},
                onPrices = { asked += "prices" }, onStatus = { asked += "status" }, onHistory = { asked += "history" }, onMarketOpened = { asked += "market" }, onSend = { asked += "send" },
                features = FeatureActions(receipts = { asked += "receipts" }, watch = { _, _, _, added -> watch(added) }))
        } } }
    }
    private fun preview() { scrollTo("預覽介面").performClick() }
    private fun tab(name: String) = compose.onAllNodesWithText(name).onLast().performClick()
    private fun scrollTo(text: String): SemanticsNodeInteraction {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true)); return compose.onAllNodesWithText(text, substring = true).onFirst()
    }
    /** The empty accounts page mentions the button in a sentence, so the text has to match exactly. */
    private fun add(s: Strings = Strings("zh-TW")) { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s["addAccount"])); compose.onNodeWithText(s["addAccount"]).performClick() }
    private fun top() = compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
    private fun absent(vararg texts: String) = texts.forEach { compose.onAllNodesWithText(it, substring = true).assertCountEquals(0) }
    private fun back() = compose.onNodeWithContentDescription("返回").performClick()

    @Test fun demoAccountsShowTheSameNumbersAsHome() {
        open(); preview(); val rows = listOf("7,750.00 USDT" to "0.125 BTC", "4,416.00 USDT" to "1.84 ETH", "360.00 USDT" to "2,400 TRX", "306.00 USDT" to "850 ADA")
        for (page in listOf("資產", "帳戶")) { tab(page); for ((value, quantity) in rows) { scrollTo(value).assertExists(); scrollTo(quantity).assertExists() } }
    }
    @Test fun demoAccountAndAssetDetailsAreLabelledAndReadOnly() {
        open(); preview(); val buttons = arrayOf("接收", "複製地址", "改名", "移除帳戶", "隱藏此資產", "Mainnet")
        tab("帳戶"); scrollTo("Bitcoin 1").performClick(); compose.onAllNodesWithText(label).assertCountEquals(2); absent(*buttons); back()
        tab("資產"); scrollTo("0.125 BTC").performClick(); compose.onAllNodesWithText(label).onLast().assertIsDisplayed(); compose.onNodeWithText("這個資產的紀錄").performScrollTo().assertIsDisplayed(); absent(*buttons)
    }
    @Test fun everyPageShowsLabelledDemoDataAndNothingIsQueried() {
        open(); preview(); compose.onNodeWithText(label).assertIsDisplayed(); compose.onNodeWithContentDescription("更新價格與餘額").assertIsNotEnabled()
        tab("活動"); compose.onNodeWithText(label).assertIsDisplayed(); compose.onNodeWithText(exit).assertIsDisplayed(); compose.onNodeWithContentDescription("更新交易與收款").assertIsNotEnabled()
        for (amount in listOf("+400", "+0.025", "+150", "−0.15")) scrollTo(amount).assertExists(); absent("還沒查詢收款紀錄", "收款查詢時間")
        tab("帳戶"); compose.onNodeWithText(label).assertIsDisplayed(); compose.onNodeWithText(exit).assertIsDisplayed()
        for (chain in Chain.entries) scrollTo("${chain.title} 1").assertExists(); absent("還沒有帳戶")
        tab("資產"); compose.onNodeWithText(label).assertIsDisplayed(); compose.runOnIdle { assertEquals(emptyList<String>(), asked) }
    }
    @Test fun demoActivityCanBeFiltered() {
        open(); preview(); tab("活動")
        compose.onNodeWithText("Bitcoin").performClick(); compose.onNodeWithText("+0.025").assertIsDisplayed(); absent("+400", "+150", "−0.15")
        compose.onNodeWithText("Ethereum").performClick(); compose.onNodeWithText("−0.15").assertIsDisplayed(); absent("+0.025")
        compose.onNodeWithText("收到").performClick(); compose.onNodeWithText("沒有查到收款紀錄").assertIsDisplayed()
        compose.onNodeWithText("送出").performClick(); compose.onNodeWithText("−0.15").assertIsDisplayed()
        compose.onNodeWithText("TRON").performClick(); compose.onNodeWithText("收到").performClick(); compose.onNodeWithText("+400").assertIsDisplayed()
    }
    @Test fun demoRecordsAreLabelledAndOfferNothingToCopyOrOpen() {
        open(); preview(); tab("活動")
        for ((row, amount) in listOf("+400" to "+400 TRX", "−0.15" to "−0.15 ETH")) {
            scrollTo(row).performClick(); compose.onNodeWithText(amount).assertIsDisplayed()
            // One label on the page behind, one in the open record.
            compose.onAllNodesWithText(label).assertCountEquals(2); absent("複製交易 ID", "瀏覽器查看", "Mainnet"); back()
        }
    }
    @Test fun theDemoAllocationIsLabelledToo() {
        open(); preview(); scrollTo("資產佔比").performClick(); compose.onNodeWithText("沒有報價的資產不列入", substring = true).assertExists()
        compose.onAllNodesWithText(label).assertCountEquals(2).onLast().assertIsDisplayed()
    }
    @Test fun leavingFromAnyPageRemovesAllDemoData() {
        open()
        for (page in listOf("資產", "活動", "帳戶")) {
            tab("資產"); preview(); tab(page); compose.onNodeWithText(exit).performClick()
            for (next in listOf("帳戶", "活動", "資產")) { tab(next); absent(label, exit, "Bitcoin 1", "+400", "−0.15", "2,400 TRX") }
        }
        compose.onNodeWithText("從你的 Ledger 開始").assertIsDisplayed()
    }
    @Test fun theFirstAccountEndsThePreviewAndRemovingItDoesNotRestoreIt() {
        val real = Account("r", "我的冷錢包", Chain.ETH, "", "", "0xReal", watchOnly = true)
        open(); preview(); scrollTo("Cardano").performClick(); tab("帳戶"); add(); back(); compose.onNodeWithText(label).assertIsDisplayed()
        // Failing leaves the form open and the preview untouched.
        watch = { state = state.copy(message = "Invalid watch address") }
        add(); compose.onNodeWithText("只觀察一個地址").performScrollTo().performClick(); compose.onNodeWithText("公開地址").performTextInput("0x" + "1".repeat(40)); compose.onNodeWithText("加入觀察").performScrollTo().performClick()
        compose.runOnIdle { state = state.copy(message = null) }; compose.onAllNodesWithText(label).assertCountEquals(1)
        watch = { added -> state = state.copy(accounts = listOf(real), snapshots = mapOf("r" to AccountSnapshot(listOf(nativePlaceholder(real).copy(quantity = BigDecimal("3.5"), balanceKnown = true))))); added() }
        compose.onNodeWithText("加入觀察").performScrollTo().performClick()
        compose.onNodeWithText("資產").assertIsSelected(); scrollTo("3.5 ETH").assertIsDisplayed(); absent(label, exit, "2,400 TRX")
        tab("活動"); absent(label, "+400"); tab("帳戶"); absent(label, "Bitcoin 1"); compose.onNodeWithText("我的冷錢包").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(accounts = emptyList(), snapshots = emptyMap()) }
        for (page in listOf("帳戶", "活動", "資產")) { tab(page); absent(label, exit, "Bitcoin 1", "+400") }; compose.onNodeWithText("從你的 Ledger 開始").assertIsDisplayed()
    }
    @Test fun demoAmountsFollowTheCurrencyAndPrivateMode() {
        open(Preferences(currency = "TWD")); preview(); scrollTo("NT$").assertIsDisplayed(); absent("暫時無法取得台幣匯率")
        compose.runOnIdle { state = state.copy(preferences = Preferences(currency = "TWD", privacy = true)) }
        for (page in listOf("資產", "活動", "帳戶")) { tab(page); top(); absent("NT$", "2,400", "+400", "0.025", "0.15"); if (page != "帳戶") scrollTo("••••").assertExists() }
        tab("活動"); compose.onAllNodesWithText("••••").onFirst().performClick(); absent("400", "0.15"); back()
        // Without a rate, real accounts still say so.
        val real = Account("r", "我的冷錢包", Chain.ETH, "", "", "0xReal")
        compose.runOnIdle { state = state.copy(accounts = listOf(real), snapshots = mapOf("r" to AccountSnapshot(listOf(nativePlaceholder(real)))), preferences = Preferences(currency = "TWD")) }
        scrollTo("暫時無法取得台幣匯率").assertExists()
    }
    @Test fun preparationIsShownBeforeAnythingAsksForTheLedger() {
        open()
        for (language in listOf("zh-TW", "zh-CN", "en")) { val s = Strings(language)
            compose.runOnIdle { state = PortfolioState(preferences = Preferences(language = language)) }
            tab(s["accounts"]); val needs = listOf("newPrepare", "newPrepareLedger", "newPrepareLink", "newPrepareApps", "newNoWords").map { s[it] }
            for (text in needs + s["newNoLedger"]) scrollTo(text).assertIsDisplayed()
            add(s)
            val import = compose.onNodeWithText(s["addLedger"]).getBoundsInRoot().top
            for (text in needs) { val row = compose.onAllNodesWithText(text).onLast(); row.assertIsDisplayed(); assertTrue(text, row.getBoundsInRoot().bottom <= import) }
            compose.onNodeWithContentDescription(s["back"]).performClick()
        }
    }
    @Test fun largeTextKeepsPreparationAndDemoReachable() {
        open(scale = 2f); tab("帳戶"); for (text in listOf("可以傳資料的 USB 線", "24 個字", "只觀察一個地址")) scrollTo(text).assertIsDisplayed()
        add(); for (text in listOf("從 Ledger 匯入", "只觀察一個地址")) compose.onNodeWithText(text).performScrollTo().assertIsDisplayed(); back()
        tab("資產"); preview(); for (page in listOf("活動", "帳戶")) { tab(page); compose.onNodeWithText(label).assertIsDisplayed(); compose.onNodeWithText(exit).assertIsDisplayed() }
        compose.onNodeWithText(exit).performClick(); absent(label)
    }
    @Test fun aFailedPaymentQueryOnlyPromisesRecordsThatExist() {
        val real = Account("r", "我的冷錢包", Chain.BTC, "", "", "bc1real", watchOnly = true); val kept = "先前查到的紀錄會保留"; val retry = "按右上角的更新圖示重試。"
        fun failed(at: Long) { state = PortfolioState(listOf(real), receipts = mapOf("r" to ReceiptLog(at = at, attemptedAt = 2, error = "Connection reset"))) }
        open(); compose.runOnIdle { failed(0) }; tab("活動"); scrollTo("收款紀錄沒有更新：Bitcoin").assertIsDisplayed(); scrollTo(retry).assertExists(); absent(kept)
        compose.runOnIdle { failed(1) }; scrollTo(kept).assertExists(); scrollTo(retry).assertExists()
    }
    @Test fun aReceivedTokenWithoutANameIsNamedInItsDetails() {
        val tron = Account("t", "TRON 1", Chain.TRON, "", "", "TReal", watchOnly = true)
        open(); compose.runOnIdle { state = PortfolioState(listOf(tron), receipts = mapOf("t" to ReceiptLog(listOf(Receipt("tx", "t", Chain.TRON, "\u3164", "7", 1, "TPayer", "TNameless")), 1, 1))) }
        tab("活動"); scrollTo("顯示未驗證代幣（1）").performClick(); scrollTo("收到 未命名代幣").performClick()
        compose.onNodeWithText("+7 未命名代幣").assertIsDisplayed(); compose.onAllNodesWithText("收到 未命名代幣").assertCountEquals(2)
    }
    private fun chainFiltersAreFullyVisible(scale: Float) {
        open(scale = scale); preview()
        for (page in listOf("資產", "活動")) {
            tab(page); scrollTo("Cardano"); val width = compose.onAllNodes(isRoot()).onFirst().getBoundsInRoot().right
            for (name in listOf("全部") + Chain.entries.map { it.title }) {
                val chip = compose.onAllNodes(hasText(name) and isSelectable() and hasClickAction()).onLast().assertIsDisplayed()
                // Clipped bounds would hide that a chip runs off the screen.
                val place = chip.getUnclippedBoundsInRoot()
                assertTrue("$page $name", place.left.value >= 0 && place.right <= width); chip.performClick().assertIsSelected()
            }
        }
    }
    @Test fun chainFiltersFitAtNormalSize() = chainFiltersAreFullyVisible(1f)
    @Test fun chainFiltersFitAtDoubleSize() = chainFiltersAreFullyVisible(2f)
}
