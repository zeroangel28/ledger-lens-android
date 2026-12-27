package io.ledgerlens.app

import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.Strings
import io.ledgerlens.app.ui.demoState
import org.junit.Assert.*
import org.junit.Test

class WordingTests {
    private val languages = listOf("zh-TW", "zh-CN", "en")
    /** Per language: what must be gone and what has to stay, separated by "|". */
    private fun check(key: String, gone: List<String>, kept: List<String>) = languages.forEachIndexed { i, language ->
        val text = Strings(language)[key]
        for (word in gone[i].split("|").filter { it.isNotEmpty() }) assertFalse("$language $key still says $word", text.contains(word, ignoreCase = true))
        for (word in kept[i].split("|")) assertTrue("$language $key lost $word", text.contains(word))
    }
    @Test fun firstScreenNamesTheDeviceAndWhatStaysOnIt() = check("emptyBody", listOf("公鑰", "公钥", "public key"),
        listOf("Flex 是 Ledger 的硬體錢包|只讀取|私鑰不會離開 Ledger", "Flex 是 Ledger 的硬件钱包|只读取|私钥不会离开 Ledger", "Flex is a hardware wallet made by Ledger|only reads|never leave your Ledger"))
    @Test fun referenceRatesAreNotAnOffer() = check("referenceRateBasis", listOf("滑價", "滑点", "slippage"),
        listOf("Binance|只供參考|會不同|手續費|NIGHT 是 Cardano 上的代幣", "Binance|仅供参考|会不同|手续费|NIGHT 是 Cardano 上的代币", "Binance|for reference only|will differ|fees|NIGHT is a token on Cardano"))
    @Test fun oneWatchedAddressIsNotTheWholeWallet() = check("watchPartial", listOf("可能不完整", "可能不完整", "may show only"),
        listOf("只算這一個地址|BTC 與 ADA|不會算進來|不代表錢不見", "只算这一个地址|BTC 与 ADA|不会算进来|不代表钱不见", "Only this one address|BTC and ADA|not included|does not mean money is missing"))
    @Test fun receivedPaymentsAreExplainedAndEveryExclusionIsKept() {
        check("activityHint", listOf("鏈上已確認", "链上已确认", "on-chain"), listOf("已經完成、在區塊鏈上查得到|只包含從這個 App 送出", "已经完成、在区块链上查得到|仅包含从本应用发送", "complete|on the blockchain|only transactions sent from this app"))
        check("receiptHint", listOf("鏈上已確認", "链上已确认", "on-chain"), listOf("已經完成、在區塊鏈上查得到|找零|質押獎勵|TRC-10|TRX", "已经完成、在区块链上查得到|找零|质押奖励|TRC-10|TRX", "complete|on the blockchain|change|staking rewards|TRC-10|TRX"))
    }
    @Test fun theTaiwanDollarRateSaysWhoSetsIt() = check("currencyHint", listOf("備援", "备用", "fallback"),
        listOf("MAX 與 BitoPro 是台灣的交易所|5 分鐘|USDT", "MAX 与 BitoPro 是台湾的交易所|5 分钟|USDT", "MAX and BitoPro are exchanges in Taiwan|5 minutes|USDT"))
    @Test fun preparationIsListedInEveryLanguage() {
        check("newPrepareLink", listOf("", "", ""), listOf("USB|藍牙", "USB|蓝牙", "USB|Bluetooth"))
        check("newNoWords", listOf("", "", ""), listOf("不會要求|24 個字", "不会要求|24 个词", "never asks|24 words"))
        check("newNoLedger", listOf("", "", ""), listOf("只觀察一個地址|不能傳送", "只观察一个地址|不能发送", "Watch an address|cannot send"))
        for (language in languages) { val s = Strings(language)
            assertTrue(s["newNoLedger"].contains(s["addWatch"]))
            for (key in listOf("newAccounts", "newPrepare", "newPrepareLedger", "newPrepareApps", "accountEmpty")) assertNotEquals(key, s[key]) }
    }
    @Test fun demoDataFillsEveryPageWithoutLookingChecked() {
        val demo = demoState(); val receipts = demo.receipts.values.flatMap { it.rows }
        assertEquals(Chain.entries, demo.accounts.map { it.chain }); assertNotNull(demo.twdRate); assertTrue(demo.valuationComplete)
        assertEquals(demo.accounts.map { it.id }.toSet(), demo.receipts.keys); assertTrue(demo.receipts.values.all { it.at == 0L && it.attemptedAt == 0L && it.error == null })
        assertTrue(receipts.size >= 2); assertEquals(1, demo.transfers.size); assertTrue(demo.transfers.none { it.status in unresolved })
        assertEquals(4, (receipts.map { it.chain } + demo.transfers.map { it.chain }).distinct().size)
        assertTrue((demo.accounts.map { it.address } + receipts.flatMap { listOf(it.txid, it.sender!!) } + demo.transfers.flatMap { listOf(it.txid, it.recipient) }).all { it.startsWith("DEMO") })
    }
}
