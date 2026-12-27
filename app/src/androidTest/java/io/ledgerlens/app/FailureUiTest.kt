package io.ledgerlens.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal

class FailureUiTest {
    @get:Rule val compose = createComposeRule()
    private val s = Strings("zh-TW"); private val at = 1_790_000_000_000
    private val btc = Account("b", "交易所 BTC", Chain.BTC, "", "", "bc1demo", watchOnly = true); private val eth = Account("e", "交易所 ETH", Chain.ETH, "", "", "0xdemo", watchOnly = true)
    private val tron = Account("t", "TRON 1", Chain.TRON, Chain.TRON.path(0), "k", "DEMO")
    private val noBtc = "Unable to resolve host \"mempool.space\""; private val noEth = "Unable to resolve host \"ethereum-rpc.publicnode.com\""
    private val noPrices = "BTCUSDT: Unable to resolve host \"api.binance.com\"\nETHUSDT: Unable to resolve host \"api.binance.com\""
    private fun held(a: Account, amount: String, state: QuoteState = QuoteState.STALE) = AccountSnapshot(listOf(nativePlaceholder(a).copy(quantity = BigDecimal(amount), balanceKnown = true, quote = Quote(BigDecimal("2000"), state, at))), at = at, lastAttemptAt = at)
    private fun never(a: Account) = AccountSnapshot(listOf(nativePlaceholder(a)), at = 0, complete = false)
    private fun one(a: Account, snapshot: AccountSnapshot, preferences: Preferences = Preferences()) = PortfolioState(listOf(a), mapOf(a.id to snapshot), preferences)
    private var shown by mutableStateOf(PortfolioState())
    private fun launch(state: PortfolioState, font: Float = 1f) {
        shown = state
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) { LensTheme("light") { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } } }
    }
    private fun show(state: PortfolioState) { compose.runOnIdle { shown = state }; compose.waitForIdle() }
    private fun count(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun absent(vararg texts: String) { for (text in texts) assertEquals(text, 0, count(text)) }
    private fun present(vararg texts: String) { for (text in texts) assertTrue(text, count(text) > 0) }
    private fun scrollTo(text: String): SemanticsNodeInteraction { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true)); return compose.onAllNodesWithText(text, substring = true).onFirst() }
    private fun openAccount(a: Account) { compose.onNodeWithText("帳戶").performClick(); compose.onNodeWithText(a.name).performClick() }
    private val details get() = compose.onNodeWithText("技術細節")

    @Test fun aNewAccountIsBeingReadOnTheHomePageAndInItsDetails() {
        val waiting = one(btc, never(btc)); val reading = waiting.copy(balanceWork = mapOf("b" to BalanceStage.MAIN)); val failed = one(btc, never(btc).copy(error = noBtc, lastAttemptAt = at)); launch(waiting)
        for (state in listOf(waiting, reading)) { show(state); scrollTo("正在查詢餘額…").assertIsDisplayed(); absent("餘額尚未取得", "無報價", "0 BTC", "沒有完整更新") }
        show(failed); scrollTo("餘額尚未取得").assertIsDisplayed(); absent("正在查詢餘額…", "無報價", "0 BTC")
        // The balance is there but its first price is still on the way.
        show(one(btc, held(btc, "0.5").let { it.copy(assets = it.assets.map { a -> a.copy(quote = null) }) }).copy(balanceWork = mapOf("b" to BalanceStage.MAIN))); scrollTo("0.5 BTC").assertIsDisplayed(); absent("無報價")
        show(shown.copy(balanceWork = emptyMap())); present("無報價")
        show(waiting); openAccount(btc)
        // The list behind the details has a test of its own.
        fun inside(text: String) = compose.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().size
        for (state in listOf(waiting, reading)) { show(state); assertTrue(inside("正在查詢餘額…") > 0); for (text in listOf("餘額尚未取得", "餘額沒有更新", "0 BTC")) assertEquals(text, 0, inside(text)) }
        show(failed); present("餘額沒有更新。\n" + s["networkDown"] + "\n" + s["failNoBalance"] + "\n" + s["balanceRetry"]); absent("正在查詢餘額…", "先前的餘額", "保留", "0 BTC")
    }
    @Test fun aNewAccountIsBeingReadInTheAccountList() {
        val waiting = one(btc, never(btc)); launch(waiting); compose.onNodeWithText("帳戶").performClick()
        for (state in listOf(waiting, waiting.copy(balanceWork = mapOf("b" to BalanceStage.MAIN)))) { show(state); present("正在查詢餘額…"); absent("餘額尚未取得", "無報價", "0 BTC") }
        show(one(btc, never(btc).copy(error = noBtc, lastAttemptAt = at))); present("餘額尚未取得"); absent("正在查詢餘額…")
    }
    @Test fun twoOfflineChainsAndPricesShareOneCardAboveTheFirstAsset() {
        val state = PortfolioState(listOf(eth, btc), mapOf("e" to held(eth, "1.5").copy(error = noEth), "b" to held(btc, "0.5").copy(error = noBtc)), priceError = noPrices); launch(state)
        fun once(text: String) = assertEquals(text, 1, count(text))
        once("以下鏈的資料沒有完整更新：Ethereum、Bitcoin\n報價也沒有更新。"); once("連不上查詢服務"); once("先前的餘額與更新時間沒有改變。價格沿用上次的報價。"); once("按首頁右上角的更新圖示重試"); once("檢查資料來源")
        absent("Unable to resolve", "無法取得 Binance", "技術細節")
        val lines = compose.onAllNodes(hasAnyAncestor(hasClickAction() and hasAnyDescendant(hasText("檢查資料來源"))), useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action }.sumOf { read -> mutableListOf<TextLayoutResult>().also { read(it) }.single().lineCount }
        assertTrue("$lines lines", lines in 5..6)
        // Another row of chain filters has to fit as well.
        val row = compose.onNode(hasText("1.5 ETH", substring = true)).assertIsDisplayed().getBoundsInRoot(); val page = compose.onNode(hasScrollToNodeAction()).getBoundsInRoot()
        assertTrue("${page.bottom - row.bottom} left", page.bottom - row.bottom >= 48.dp)
    }
    @Test fun onlyWhatFailedIsMentioned() {
        val fine = PortfolioState(listOf(eth, btc), mapOf("e" to held(eth, "1.5", QuoteState.LIVE), "b" to held(btc, "0.5", QuoteState.LIVE))); launch(fine); absent("沒有更新", "檢查資料來源")
        show(fine.copy(snapshots = fine.snapshots + ("b" to fine.snapshots.getValue("b").copy(error = noBtc)))); present("以下鏈的資料沒有完整更新：Bitcoin"); absent("Ethereum、", "、Bitcoin", "報價沒有更新", "報價也沒有更新"); scrollTo("1.5 ETH").assertIsDisplayed()
        // Prices alone: with an earlier price, and without any.
        show(fine.copy(priceError = noPrices, snapshots = fine.snapshots + ("b" to held(btc, "0.5")))); present("報價沒有更新。", "無法取得 Binance", "價格沿用上次的報價"); absent("以下鏈的資料", "餘額與更新時間", "連不上查詢服務", "Unable to resolve")
        show(one(btc, held(btc, "0.5").let { it.copy(assets = it.assets.map { a -> a.copy(quote = null) }) }).copy(priceError = noPrices)); present("沒有更早的報價可用"); absent("沿用", "保留"); scrollTo("0.5 BTC").assertExists()
        // An unknown reason is called unknown, and nothing turns into zero.
        show(one(btc, never(btc).copy(error = "Something new", lastAttemptAt = at))); present("原因不明。", s["failNoBalance"]); absent("Something new", "先前的餘額", "保留", "沿用", "0 BTC"); scrollTo("餘額尚未取得").assertExists()
        // One chain has an earlier balance and the other does not.
        show(PortfolioState(listOf(eth, btc), mapOf("e" to held(eth, "1.5").copy(error = noEth), "b" to never(btc).copy(error = noBtc, lastAttemptAt = at)))); present(s["failSomeKept"]); absent("先前的餘額與更新時間沒有改變")
        // Advice that solves the problem stays.
        show(one(tron, held(tron, "5").copy(warning = "api.trongrid.io: HTTP 401"))); present(s["tronLimited"], s["failPartKept"]); show(one(tron, held(tron, "5").copy(error = "api.trongrid.io: HTTP 429", minor = TOKENS_UNREAD))); present(s["tronBusy"]); absent(s["tokensUnread"], "HTTP")
    }
    @Test fun theProvidersWordsStayFoldedInTheAccountTheActivityAndTheChart() {
        val state = one(btc, held(btc, "0.5").copy(error = noBtc)).copy(receipts = mapOf("b" to ReceiptLog(at = at, attemptedAt = at, error = noBtc))); launch(state); absent("技術細節")
        fun unfold(hidden: String) { absent(hidden); details.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick(); compose.onNodeWithText(hidden, substring = true).performScrollTo().assertIsDisplayed(); details.performScrollTo().performClick(); absent(hidden) }
        openAccount(btc); present("餘額沒有更新。\n" + s["networkDown"] + "\n" + s["balanceKept"] + "\n" + s["balanceRetry"]); unfold(noBtc)
        compose.onNodeWithContentDescription("返回").performClick(); compose.onNodeWithText("活動").performClick(); present("收款紀錄沒有更新：Bitcoin\n" + s["networkDown"]); unfold(noBtc)
    }
    @Test fun theChartFoldsTheProvidersWordsToo() {
        var privacy by mutableStateOf(false)
        compose.setContent { LensTheme("dark") { Column { HistoryFailure(noPrices, s, privacy) } } }
        for (mode in listOf(false, true)) { compose.runOnIdle { privacy = mode }; compose.waitForIdle(); present(s["historyError"] + "\n" + s["binanceUnavailable"]); absent("api.binance.com"); details.performClick(); compose.onNodeWithText("api.binance.com", substring = true).assertIsDisplayed(); details.performClick() }
    }
    @Test fun privateModeNeverShowsWhatItUsedToHide() {
        val private = Preferences(privacy = true); val base = one(btc, held(btc, "0.5"), private); fun receipts(error: String) = base.copy(receipts = mapOf("b" to ReceiptLog(at = at, attemptedAt = at, error = error)))
        launch(base.copy(priceError = noPrices, snapshots = mapOf("b" to held(btc, "0.5").copy(error = "raw 0.5")))); present("原因不明", "無法取得 Binance"); absent("raw 0.5", "0.5 BTC", "api.binance.com", "技術細節")
        // The activity page hid messages without a translation, and quoted the others.
        compose.onNodeWithText("活動").performClick(); for (error in listOf("raw 0.5", "api.trongrid.io: HTTP 429")) { show(receipts(error)); present("收款紀錄沒有更新"); absent(error, "技術細節") }
        show(receipts(noBtc)); absent(noBtc); details.performClick(); present(noBtc)
        // The account page quoted every message except those its explanation replaces.
        openAccount(btc); show(base.copy(snapshots = mapOf("b" to held(btc, "0.5").copy(error = "api.trongrid.io: HTTP 429")))); present(s["tronBusy"]); absent("HTTP 429", "技術細節", "0.5")
        show(base.copy(snapshots = mapOf("b" to held(btc, "0.5").copy(error = "raw")))); present("原因不明"); absent("raw"); details.performScrollTo().performClick(); present("raw")
    }
    @Test fun aBrokenContractIsToldApartFromALostConnection() {
        fun minor(text: String) = one(tron, held(tron, "5").copy(minor = text, complete = false))
        launch(minor("Zero length BigInteger")); absent("合約資料不完整", "還沒讀", "BigInteger"); openAccount(tron)
        present(s["tokenBroken"]); absent("BigInteger", "還沒讀", "技術細節", "重試")
        show(minor("Read timed out")); present(s["minorTokens"] + "\n" + s["networkDown"] + "\n" + s["balanceRetry"]); absent(s["tokenBroken"], "Read timed out")
        show(minor("Zero length BigInteger\nRead timed out")); present(s["tokenBroken"], s["minorTokens"]); absent("BigInteger", "Read timed out"); details.performScrollTo().performClick(); present("Read timed out"); absent("BigInteger")
        show(minor(TOKENS_UNREAD)); present(s["tokensUnread"]); absent(s["tokenBroken"], s["minorTokens"], TOKENS_UNREAD, "技術細節")
    }
    @Test fun aTokenWithoutANameShowsItsContract() {
        val contract = "TXYZabcdefghijklmnopqrstuvwxyz1234"; fun token(symbol: String) = Asset("t:$contract", "t", Chain.TRON, symbol, symbol, BigDecimal(7), contract, 6, Quote(BigDecimal.ZERO, QuoteState.MISSING, at))
        val state = one(tron, held(tron, "5").let { it.copy(assets = it.assets + token("\u200B \u3164")) }).copy(receipts = mapOf("t" to ReceiptLog(listOf(Receipt("a".repeat(64), "t", Chain.TRON, "\u200B", "9", at, null, contract)), at, at))); launch(state)
        scrollTo("7 未命名代幣").assertIsDisplayed(); val row = compose.onNode(hasText("7 未命名代幣") and hasClickAction()); row.assertTextContains("未命名代幣").assertTextContains("TRON · TXYZab…1234", substring = true).assertTextContains("?")
        row.performClick(); absent(contract); compose.onNodeWithText("進階資訊").performScrollTo().performClick(); compose.onNodeWithText(contract).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick(); compose.onNodeWithText("活動").performClick(); scrollTo("顯示").performClick()
        compose.onNode(hasText("收到 未命名代幣") and hasClickAction()).assertTextContains("TXYZab…1234", substring = true).assertTextContains("?")
    }
    @Test fun largeTextKeepsEveryPartReachable() {
        val state = PortfolioState(listOf(eth, btc), mapOf("e" to held(eth, "1.5").copy(error = noEth), "b" to held(btc, "0.5").copy(error = noBtc, warning = "PAXG balance RPC unavailable")), priceError = noPrices); launch(state, 2f)
        val card = scrollTo("以下鏈的資料沒有完整更新").assertIsDisplayed().getBoundsInRoot(); val total = compose.onNodeWithText("傳送").getBoundsInRoot(); assertTrue(card.top >= total.bottom); scrollTo("檢查資料來源").assertIsDisplayed()
        openAccount(btc); compose.onAllNodesWithText("技術細節").assertCountEquals(2); val first = compose.onAllNodesWithText("技術細節").onFirst()
        first.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick(); compose.onNodeWithText(noBtc).performScrollTo().assertIsDisplayed(); first.performScrollTo().performClick(); absent(noBtc)
        val notice = compose.onNodeWithText("餘額沒有更新。\n" + s["networkDown"], substring = true).getBoundsInRoot(); assertTrue(first.getBoundsInRoot().top >= notice.bottom)
    }
}
