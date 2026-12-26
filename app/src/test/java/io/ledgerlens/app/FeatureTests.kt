package io.ledgerlens.app

import io.ledgerlens.app.data.*
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.Strings
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class FeatureTests {
    private class FakeHttp(val response: (String, String?) -> String) : Http() {
        val calls = mutableListOf<String>()
        override suspend fun get(url: String, headers: Map<String, String>): String { calls += url; return response(url, null) }
        override suspend fun post(url: String, body: String, headers: Map<String, String>): String { calls += url; return response(url, body) }
    }
    private val vectors = JSONArray(javaClass.getResource("/import-vectors.json")!!.readText()).let { a -> (0 until a.length()).map(a::getJSONObject) }
    private fun account(chain: Chain, watch: Boolean = false) = vectors.first { it.getString("chain") == chain.name }.let {
        Account(chain.name, chain.title, chain, if (watch) "" else chain.path(0), if (watch) "" else it.getString("key"), it.getString("address"), 1, watchOnly = watch) }
    private fun amount(s: AccountSnapshot, kind: String) = s.assets.firstOrNull { it.contract == kind }?.quantity

    @Test fun wizardWalksSelectedChainsAndKeepsPlaceOnFailure() {
        var w = ImportWizard().toggle(Chain.ADA); assertEquals(2, w.chains.size) // ignored before connecting
        w = w.connected().toggle(Chain.TRON).toggle(Chain.BTC); assertEquals(listOf(Chain.ETH, Chain.TRON), w.chains)
        assertEquals(WizardStep.CHAINS, w.start(1001).step)
        w = w.start(2).reading(); assertEquals(w, w.skipped())
        w = w.failed("Ledger status 6985. Unlock device"); assertEquals(LedgerProblem.REJECTED, w.problem); assertEquals(Chain.ETH, w.chain); assertFalse(w.working)
        w = w.reading().succeeded("a"); assertEquals(Chain.TRON, w.chain); assertNull(w.problem)
        w = w.skipped(); assertEquals(WizardStep.DONE, w.step); assertEquals(listOf("a"), w.imported); assertEquals(w, w.skipped())
        assertEquals(WizardStep.CHAINS, ImportWizard(WizardStep.CHAINS, emptyList()).start(0).step)
    }
    @Test fun deviceErrorsBecomeInstructionsInEveryLanguage() {
        val cases = mapOf("Ledger status 5515. x" to LedgerProblem.LOCKED, "Ledger status 6E00. x" to LedgerProblem.WRONG_APP, "Public key and device address do not match" to LedgerProblem.WRONG_APP,
            "UNKNOWN_ERROR (0x6985)" to LedgerProblem.REJECTED, "No Ledger USB device found" to LedgerProblem.NO_DEVICE, "Ledger status 6E09. x" to LedgerProblem.REJECTED)
        for ((message, problem) in cases) { assertEquals(message, problem, ledgerProblem(message)); for (l in listOf("zh-TW", "zh-CN", "en")) assertNotEquals(message, Strings(l).explain(message)) }
        assertNull(ledgerProblem("eth.blockscout.com: HTTP 403")); assertNull(ledgerProblem("Transaction 0x6985" + "ab".repeat(30)))
        for (p in LedgerProblem.entries) assertNotEquals("problem$p", Strings("en")["problem$p"])
        for (p in SourceStatus.entries) assertNotEquals("source$p", Strings("en")["source$p"])
    }
    @Test fun shortQuantitiesNeverHideTinyBalances() {
        assertEquals("<0.000001", io.ledgerlens.app.ui.shortQuantity(BigDecimal("0.000000000000000001"))); assertEquals("0", io.ledgerlens.app.ui.shortQuantity(BigDecimal("0E-18")))
        assertEquals("1.123456", io.ledgerlens.app.ui.shortQuantity(BigDecimal("1.123456789"))); assertEquals("2400", io.ledgerlens.app.ui.shortQuantity(BigDecimal("2400")))
    }
    @Test fun onlyTheWholePartIsGroupedAndOtherTextIsUntouched() {
        val cases = mapOf("62000" to "62,000", "6574.060561" to "6,574.060561", "-1234567.0001234" to "-1,234,567.0001234", "+1000" to "+1,000", "−2400" to "−2,400", "200000.000000" to "200,000.000000",
            "999" to "999", "0.2863" to "0.2863", "<0.000001" to "<0.000001", "1E+5" to "1E+5", "62,000" to "62,000", "餘額尚未取得" to "餘額尚未取得", "" to "")
        for ((plain, shown) in cases) assertEquals(shown, io.ledgerlens.app.ui.groupDigits(plain))
    }
    @Test fun referenceRatesStayShort() {
        assertEquals("12,338.58", io.ledgerlens.app.ui.shortRate(BigDecimal("12338.57707509881"))); assertEquals("3.45", io.ledgerlens.app.ui.shortRate(BigDecimal("3.448745910577972")))
        assertEquals("0.291", io.ledgerlens.app.ui.shortRate(BigDecimal("0.2908091123330715")))
    }
    @Test fun tokenNamesSurviveRestartAndUnpricedGapsKeepTheTotalComplete() = runBlocking {
        val tron = account(Chain.TRON); val data = """{"data":[{"balance":1000000,"trc20":[],"assetV2":[{"key":"1000","value":12}]}]}"""
        val first = ChainBalances(FakeHttp { url, _ -> if (url.contains("/v1/")) data else """{"name":"54657374","abbr":"54","precision":1}""" })
        assertTrue(first.fetch(tron, Preferences()).complete)
        val saved = EncryptedStore.decode(EncryptedStore.encode(PortfolioState(tokenMeta = first.tokenCache))).tokenMeta; assertEquals(first.tokenCache, saved)
        val again = FakeHttp { _, _ -> data }; assertTrue(ChainBalances(again, saved).fetch(tron, Preferences()).complete); assertEquals(1, again.calls.size)
        val gap = ChainBalances(FakeHttp { url, _ -> if (url.contains("/v1/")) data else throw ApiException("api.trongrid.io", 429) }).fetch(tron, Preferences())
        val quoted = gap.copy(assets = gap.assets.map { it.copy(quote = Quote(BigDecimal.ONE, QuoteState.LIVE, 1)) })
        assertTrue(PortfolioState(listOf(tron), mapOf(tron.id to quoted)).valuationComplete); assertFalse(PortfolioState(listOf(tron), mapOf(tron.id to quoted.copy(warning = "x"))).valuationComplete)
        assertEquals(30L, suspendedSeconds("exceeds the frequency limit(500), and the query server is suspended for 30 s")); assertNull(suspendedSeconds("{}"))
        assertFalse(Strings("zh-TW").explain("api.trongrid.io: HTTP 429").contains("有效的"))
    }
    @Test fun lockHonoursGracePeriodAndClockProblems() {
        assertFalse(shouldLock(false, 0, 999_999_999, 0)); assertFalse(shouldLock(true, null, 5, 0))
        assertTrue(shouldLock(true, 100, 100, 0)); assertFalse(shouldLock(true, 0, 299_999, 5)); assertTrue(shouldLock(true, 0, 300_000, 5)); assertTrue(shouldLock(true, 500, 100, 5))
    }
    @Test fun newSettingsSurviveRestartAndOldFilesGetSafeDefaults() {
        val watched = account(Chain.ETH, true)
        val state = PortfolioState(listOf(watched), mapOf(watched.id to AccountSnapshot(emptyList(), at = 1)), Preferences(currency = "TWD", countWatched = true, appLock = false, lockGraceMinutes = 30), twdRate = Quote(BigDecimal("33.126"), QuoteState.STALE, 9))
        val json = EncryptedStore.encode(state); assertEquals(state, EncryptedStore.decode(json))
        json.remove("twdRate"); json.getJSONArray("accounts").getJSONObject(0).remove("watchOnly"); listOf("currency", "countWatched", "appLock", "lockGrace").forEach { json.getJSONObject("preferences").remove(it) }
        val old = EncryptedStore.decode(json); assertEquals(Preferences(), old.preferences); assertFalse(old.accounts.single().watchOnly); assertNull(old.twdRate)
    }
    @Test fun watchedAddressesStayOutOfTotalsUnlessChosenAndNeverRotate() {
        val own = account(Chain.BTC); val other = account(Chain.ETH, true)
        fun row(a: Account) = AccountSnapshot(listOf(nativePlaceholder(a).copy(quantity = BigDecimal.ONE, balanceKnown = true, quote = Quote(BigDecimal.TEN, QuoteState.LIVE, 1))))
        val state = PortfolioState(listOf(own, other), mapOf(own.id to row(own), other.id to row(other)))
        assertEquals(BigDecimal.TEN, state.total); assertEquals(2, state.assets.size)
        assertEquals(BigDecimal(20), state.copy(preferences = Preferences(countWatched = true)).total)
        val btc = account(Chain.BTC, true); assertFalse(btc.canRotateReceivingAddress); assertEquals(btc.address, btc.receivingAddress().address)
        assertThrows(IllegalArgumentException::class.java) { btc.receivingAddress(1) }
    }
    @Test fun watchedBitcoinAndCardanoQueryOnlyThatAddress() = runBlocking {
        val btc = account(Chain.BTC, true)
        val http = FakeHttp { _, _ -> """{"address":"${btc.address}","chain_stats":{"tx_count":1,"funded_txo_sum":150,"spent_txo_sum":50},"mempool_stats":{"tx_count":0}}""" }
        assertEquals(BigDecimal("0.00000100"), ChainBalances(http).fetch(btc, Preferences()).assets.single().quantity); assertEquals(1, http.calls.size)
        val ada = account(Chain.ADA, true)
        val koios = FakeHttp { url, _ -> if (url.endsWith("address_info")) """[{"address":"${ada.address}","balance":"7000000"}]""" else "[]" }
        val s = ChainBalances(koios).fetch(ada, Preferences()); assertEquals(BigDecimal("7.000000"), s.assets.single().quantity); assertTrue(s.complete); assertEquals(2, koios.calls.size)
    }
    @Test fun cardanoRewardsAreSeparateAndDelegationIsNotDoubleCounted() = runBlocking {
        val ada = account(Chain.ADA); val stake = io.ledgerlens.app.crypto.AddressCodec.stake(ada.publicKey)
        val http = FakeHttp { url, _ -> when {
            url.endsWith("account_addresses") -> """[{"stake_address":"$stake","addresses":["${ada.address}"]}]"""
            url.endsWith("address_info") -> """[{"address":"${ada.address}","balance":"10000000"}]"""
            url.endsWith("account_info") -> """[{"stake_address":"$stake","total_balance":"12500000","rewards_available":"2500000"}]"""
            else -> "[]" } }
        val s = ChainBalances(http).fetch(ada, Preferences())
        assertEquals(BigDecimal("10.000000"), s.assets.first().quantity); assertEquals(BigDecimal("2.500000"), amount(s, STAKING_REWARD)); assertTrue(s.complete)
    }
    @Test fun tronCountsStakedDelegatedUnstakingAndRewardsButNotBorrowedEnergy() = runBlocking {
        val tron = account(Chain.TRON)
        val data = """{"data":[{"balance":1000000,"trc20":[],"frozenV2":[{"amount":2000000},{"type":"ENERGY","amount":3000000},{"type":"TRON_POWER"}],"unfrozenV2":[{"unfreeze_amount":4000000}],
            "delegated_frozenV2_balance_for_bandwidth":5000000,"acquired_delegated_frozenV2_balance_for_bandwidth":90000000,"account_resource":{"delegated_frozenV2_balance_for_energy":6000000,"acquired_delegated_frozenV2_balance_for_energy":90000000},"votes":[{"vote_count":1}]}]}"""
        val s = ChainBalances(FakeHttp { url, _ -> if (url.endsWith("getReward")) """{"reward":700000}""" else data }).fetch(tron, Preferences())
        assertEquals(BigDecimal("16.000000"), amount(s, STAKING_FROZEN)); assertEquals(BigDecimal("4.000000"), amount(s, STAKING_UNFREEZING)); assertEquals(BigDecimal("0.700000"), amount(s, STAKING_REWARD))
        for (a in s.assets.filter { it.isStaking }) { assertFalse(canTransfer(a)); assertEquals("TRX", PriceMapping.symbol(a)) }
        val failed = ChainBalances(FakeHttp { url, _ -> if (url.endsWith("getReward")) throw ApiException("api.trongrid.io", 429) else data }).fetch(tron, Preferences())
        assertEquals(BigDecimal("1.000000"), failed.assets.first().quantity); assertFalse(failed.complete)
    }
    @Test fun blockedTokenIndexFallsBackToVerifiedContracts() = runBlocking {
        val eth = account(Chain.ETH)
        val http = FakeHttp { url, body -> when {
            url.contains("blockscout") -> throw ApiException("eth.blockscout.com", 403)
            body!!.contains("eth_getBalance") -> """{"result":"0x0"}"""
            body.contains(ETH_USDT) -> """{"result":"0x${"5f5e100".padStart(64, '0')}"}"""
            else -> """{"result":"0x${"0".repeat(64)}"}""" } }
        val s = ChainBalances(http).fetch(eth, Preferences()); val usdt = s.assets.single { it.contract == ETH_USDT }
        assertEquals(BigDecimal("100.000000"), usdt.quantity); assertTrue(canTransfer(usdt)); assertFalse(s.complete); assertNull(s.warning); assertNotNull(s.minor)
    }
    @Test fun zeroTokensOnlyAppearWhenTheyReplaceAHolding() {
        val a = account(Chain.ETH); val zero = Asset("x", a.id, Chain.ETH, "DAI", "DAI", BigDecimal.ZERO, "0xdai", 18)
        val fresh = AccountSnapshot(listOf(nativePlaceholder(a).copy(balanceKnown = true), zero), complete = false)
        assertEquals(1, mergeSnapshot(fresh, null).assets.size)
        val spent = mergeSnapshot(fresh, AccountSnapshot(listOf(zero.copy(quantity = BigDecimal.TEN)))).assets.single { it.id == "x" }
        assertEquals(0, spent.quantity.signum())
    }
    @Test fun twdUsesFallbackRejectsNonsenseAndFormats() = runBlocking {
        val http = FakeHttp { url, _ -> if (url.contains("maicoin")) """{"last":"3312.6"}""" else """{"data":{"lastPrice":"33.12500000"}}""" }
        val rate = twdRate(http, 5); assertEquals(BigDecimal("33.12500000"), rate.price); assertEquals(5, rate.at)
        assertEquals("NT$ 33,125", formatTwd(BigDecimal(1000), rate)); assertEquals("NT$ 0", formatTwd(BigDecimal.ZERO, rate))
        try { twdRate(FakeHttp { _, _ -> "{}" }); fail() } catch (_: Exception) { }
    }
    @Test fun sourceCheckExplainsEachFailureWithoutSendingWalletAddresses() = runBlocking {
        val http = FakeHttp { url, _ -> when { url.contains("mempool") -> "900000"; url.contains("publicnode") -> """{"result":"0x1"}"""; url.contains("blockscout") -> throw ApiException("x", 403)
            url.contains("trongrid") -> throw ApiException("x", 401); url.contains("koios") -> throw ApiException("x", 429); else -> throw java.io.IOException("offline") } }
        val r = SourceCheck(http).run(Preferences(tronGridKey = "bad")).associate { it.label to it.status }
        assertEquals(mapOf("Bitcoin" to SourceStatus.OK, "Ethereum" to SourceStatus.OK, "ERC-20" to SourceStatus.BLOCKED, "TRON" to SourceStatus.BAD_KEY, "Cardano" to SourceStatus.LIMITED, "USDT" to SourceStatus.UNREACHABLE), r)
    }
}
