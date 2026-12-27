package io.ledgerlens.app

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal

class AccountBalanceUiTest {
    @get:Rule val compose = createComposeRule()
    private val at = 1_790_000_000_000L; private val time = "餘額 " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
    private val btc = Account("b", "我的比特幣", Chain.BTC, Chain.BTC.path(0), "k", "DEMO"); private val tron = Account("t", "我的波場", Chain.TRON, Chain.TRON.path(0), "k", "DEMO")
    private fun price(n: String, state: QuoteState = QuoteState.LIVE) = Quote(BigDecimal(n), state, at)
    private fun coin(a: Account, quantity: String, quote: Quote?) = nativePlaceholder(a).copy(quantity = BigDecimal(quantity), balanceKnown = true, quote = quote)
    private fun token(i: Int, quote: Quote?, quantity: String = "$i", contract: String = "C$i") = Asset("t:$contract", "t", Chain.TRON, "TOKEN$i", "Token $i", BigDecimal(quantity), contract, 6, quote)
    private val usdt = Asset("t:usdt", "t", Chain.TRON, "USDT", "Tether USD", BigDecimal("900"), "usdt", 6, price("1"))
    private fun holding(a: Account, vararg assets: Asset, edit: AccountSnapshot.() -> AccountSnapshot = { this }) = PortfolioState(listOf(a), mapOf(a.id to AccountSnapshot(assets.toList(), at = at).edit()))
    private val funded = holding(btc, coin(btc, "1234.5678", price("50000"))); private val waiting = holding(btc, nativePlaceholder(btc)) { copy(at = 0, complete = false) }
    private val never = holding(btc, nativePlaceholder(btc)) { copy(at = 0, complete = false, error = "Read timed out", lastAttemptAt = at) }
    private val failed = holding(btc, coin(btc, "1234.5678", price("50000", QuoteState.STALE))) { copy(error = "Read timed out") }
    private fun PortfolioState.working(stage: BalanceStage) = copy(balanceWork = accounts.associate { it.id to stage })
    private fun PortfolioState.private() = copy(preferences = preferences.copy(privacy = true))
    private var shown by mutableStateOf(PortfolioState()); private var phone by mutableStateOf(411 to 1f)
    private fun start(state: PortfolioState) {
        shown = state; compose.setContent { Phone(phone.first, phone.second) { LensApp(shown, emptyList(), null, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }; accounts()
    }
    private fun accounts() { compose.onNode(hasText("帳戶") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    private fun open(a: Account) { compose.onNode(hasText(a.name) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    /** Texts of the account's row in reading order: name, subtitle, amounts. */
    private fun row(state: PortfolioState): List<String> {
        compose.runOnIdle { shown = state }; val a = state.accounts.single()
        return compose.onNode(hasText(a.name) and hasClickAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text }.dropWhile { it != a.name }.drop(1)
    }
    private fun texts() = compose.drawn().map { it.text }

    @Test fun theListShowsTheEstimateAndTheCoinInEveryState() {
        start(funded)
        assertEquals(listOf("Bitcoin · $time", "61,728,390.00 USDT", "1,234.5678 BTC"), row(funded))
        assertEquals(listOf("Bitcoin · $time", "NT$ 1,975,308,480", "1,234.5678 BTC"), row(funded.copy(preferences = Preferences(currency = "TWD"), twdRate = price("32"))))
        assertEquals(listOf("Bitcoin · $time", "0.00 USDT", "0 BTC"), row(holding(btc, coin(btc, "0", price("50000")))))
        assertEquals(listOf("Bitcoin · $time", "1,234.5678 BTC"), row(holding(btc, coin(btc, "1234.5678", null))))
        assertEquals(listOf("Bitcoin · $time · 部分估值", "61,728,390.00 USDT", "1,234.5678 BTC"), row(holding(btc, coin(btc, "1234.5678", price("50000", QuoteState.STALE)))))
        assertEquals(listOf("Bitcoin · 正在查詢餘額…", "61,728,390.00 USDT", "1,234.5678 BTC"), row(funded.working(BalanceStage.MAIN)))
        assertEquals(listOf("Bitcoin · 沒有完整更新 · $time · 部分估值", "61,728,390.00 USDT", "1,234.5678 BTC"), row(failed))
        assertEquals(listOf("Bitcoin", "正在查詢餘額…"), row(never.working(BalanceStage.MAIN)))
        assertEquals(listOf("Bitcoin · 沒有完整更新", "餘額尚未取得"), row(never))
        assertEquals(listOf("Bitcoin", "正在查詢餘額…"), row(waiting))
        assertEquals(listOf("TRON · $time", "900.00 USDT", "0 TRX"), row(holding(tron, coin(tron, "0", price("0.3")), usdt)))
        assertEquals(listOf("TRON · $time · 其他代幣讀取中", "900.00 USDT", "0 TRX"), row(holding(tron, coin(tron, "0", price("0.3")), usdt).working(BalanceStage.TOKENS)))
        assertEquals("900.00 USDT", row(holding(tron, coin(tron, "0", price("0.3")), usdt.copy(hidden = true)))[1])
    }
    @Test fun detailsShowTheSameNumbersAndKeepOldOnesWhenAnUpdateFails() {
        start(funded); open(btc)
        assertTrue(texts().containsAll(listOf("估值", "61,728,390.00 USDT", "1,234.5678 BTC")))
        compose.runOnIdle { shown = funded.working(BalanceStage.MAIN) }; assertTrue(texts().containsAll(listOf("估值 · 正在查詢餘額…", "61,728,390.00 USDT", "1,234.5678 BTC")))
        compose.runOnIdle { shown = failed }; assertTrue(texts().containsAll(listOf("部分估值", "61,728,390.00 USDT", "1,234.5678 BTC", time.removePrefix("餘額 "))))
        compose.runOnIdle { shown = holding(btc, coin(btc, "1234.5678", null)) }; texts().let { assertTrue("1,234.5678 BTC" in it); assertFalse("估值" in it || "0.00 USDT" in it) }
        compose.runOnIdle { shown = never }; texts().let { all -> assertTrue("餘額尚未取得" in all && "正在查詢餘額…" !in all); assertTrue(all.none { it.contains("0 BTC") || it.contains("0.00") }) }
        compose.runOnIdle { shown = waiting }; texts().let { assertTrue("正在查詢餘額…" in it && "餘額尚未取得" !in it) }
        compose.runOnIdle { shown = never.private() }; assertEquals(4, texts().count { it == "••••" })
        compose.onAllNodesWithText("Mainnet", substring = true).assertCountEquals(0)
    }
    @Test fun detailsListAtMostFiveAssetsAndPointToTheRest() {
        val many = holding(tron, coin(tron, "3", price("0.3")), usdt, stakingAsset(tron, STAKING_FROZEN, BigDecimal(50)).copy(quote = price("0.3")), usdt.copy(id = "t:hidden", symbol = "SECRET", contract = "hidden", hidden = true),
            *(1..300).map { token(it, if (it <= 6) price("0.01") else price("0", QuoteState.MISSING)) }.toTypedArray())
        start(many); open(tron)
        val listed = listOf("USDT", "TRX · " + Strings("zh-TW")[STAKING_FROZEN], "TRX", "TOKEN6", "TOKEN5")
        // Round badges repeat the symbol.
        val rows = texts().filter { it in listed || it.startsWith("TOKEN") || it.startsWith("SECRET") }.distinct()
        assertEquals(listed.toSet(), rows.toSet()); assertEquals("USDT", rows.first()); compose.onNodeWithText("其他資產請到「資產」頁查看。").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { shown = holding(tron, coin(tron, "0", price("0.3")), usdt) }
        texts().let { assertTrue(it.containsAll(listOf("0 TRX", "900 USDT"))); assertFalse("其他資產請到「資產」頁查看。" in it) }
        compose.runOnIdle { shown = shown.working(BalanceStage.TOKENS) }; compose.onNodeWithText("其他代幣還在讀取", substring = true).assertExists(); compose.onNodeWithText("其他資產請到「資產」頁查看。").assertExists()
    }
    @Test fun privateDetailsDoNotTellHowManyTokensThereAre() {
        fun tokens(n: Int) = holding(tron, coin(tron, "$n", price("0.3")), *(1..n).map { token(it, price("5")) }.toTypedArray()).private()
        start(tokens(3)); val list = row(tokens(3)); assertEquals(listOf("TRON · $time", "••••", "••••"), list); assertEquals(list, row(tokens(300))); assertEquals(list, row(tokens(0)))
        open(tron); val many = texts(); compose.runOnIdle { shown = tokens(3) }; assertEquals(many, texts()); compose.runOnIdle { shown = tokens(300) }; assertEquals(many, texts())
        assertTrue("其他資產請到「資產」頁查看。" in many); assertTrue(many.none { it.contains("TOKEN") || it.contains("USDT") })
    }
    @Test fun onlyWatchedAddressesOfWalletsWithManyAddressesSaySo() {
        val hint = Strings("zh-TW")["watchPartial"]; start(funded)
        for (chain in Chain.entries) for (watch in listOf(true, false)) {
            val a = Account("x", "帳戶 X", chain, "", "k", "DEMO", watchOnly = watch); compose.runOnIdle { shown = holding(a, coin(a, "1", price("2"))) }; open(a)
            assertEquals("$chain $watch", if (watch && (chain == Chain.BTC || chain == Chain.ADA)) 1 else 0, texts().count { it == hint })
            compose.onNodeWithContentDescription("返回").performClick()
        }
    }
    @Test fun renameAndRemoveStayInPlaceInEveryStateAndSize() {
        start(funded)
        val states = mapOf("done" to funded, "loading" to funded.working(BalanceStage.MAIN), "failed" to failed, "never" to never, "waiting" to waiting, "never loading" to never.working(BalanceStage.MAIN), "no price" to holding(btc, coin(btc, "1234.5678", null)),
            "zero" to holding(btc, coin(btc, "0", price("50000"))), "huge" to holding(btc, coin(btc, "20999999.12345678", price("104250.12"))), "private" to funded.private())
        for (p in listOf(411 to 1f, 411 to 2f, 320 to 1f, 320 to 2f)) {
            compose.runOnIdle { phone = p; shown = funded }; accounts(); open(btc)
            fun places() = listOf("改名", "移除帳戶").map { compose.onNodeWithText(it).fetchSemanticsNode().let { node -> node.positionInRoot to node.size } }
            val expected = places()
            for ((name, state) in states) { compose.runOnIdle { shown = state }; assertEquals("$p $name", expected, places()) }
            compose.onNodeWithContentDescription("返回").performSemanticsAction(SemanticsActions.OnClick)
        }
    }
}
