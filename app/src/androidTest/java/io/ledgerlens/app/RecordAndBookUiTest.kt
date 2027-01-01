package io.ledgerlens.app

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

class RecordAndBookUiTest {
    @get:Rule val compose = createComposeRule()
    private fun capture(name: String) {
        compose.waitForIdle(); val i = InstrumentationRegistry.getInstrumentation(); val bitmap = requireNotNull(i.uiAutomation.takeScreenshot())
        File(i.targetContext.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
    }
    private val max = "0x8a1b2c3d4e5f60718293a4b5c6d7e8f901234567"; private val fake = "0x8a1bffffffffffffffffffffffffffffffff4567"
    private val eth = Account("e", "主帳戶", Chain.ETH, Chain.ETH.path(0), "k", "0x1111111111111111111111111111111111111111"); private val asset = nativePlaceholder(eth).copy(quantity = BigDecimal(3), balanceKnown = true, quote = Quote(BigDecimal(2500), QuoteState.LIVE, 1))
    private val wallet = PortfolioState(listOf(eth), mapOf("e" to AccountSnapshot(listOf(asset), at = 1)), contacts = listOf(Contact("1", "MAX 轉入", Chain.ETH, max, 1), Contact("2", "冷錢包", Chain.TRON, "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t", 1)))
    private val confirm = "確認並交由 Ledger 簽署"
    private fun draft(to: String, expires: Long = 9) = TransferDraft(asset.id, "e", Chain.ETH, "ETH", to, BigDecimal.ONE, BigDecimal("0.001"), BigDecimal.ZERO, "{}", expires)
    @Composable private fun App(state: PortfolioState, transfer: TransferUi = TransferUi(), records: DayRecords = DayRecords(), features: FeatureActions = FeatureActions(), onConfirm: () -> Unit = {}, onEdit: (String, String, Boolean) -> Unit = { _, _, _ -> }) =
        LensTheme("light") { LensApp(state, emptyList(), "USB", {}, {}, {}, {}, {}, {}, {}, {}, {}, transfer = transfer, onTransferEdit = onEdit, onConfirm = onConfirm, features = features, records = records) }

    @Test fun aSavedAddressIsPickedByNameAndStillShownInFull() {
        var form by mutableStateOf(TransferUi(asset.id)); compose.setContent { App(wallet, form) { to, amount, all -> form = form.copy(recipient = to, amount = amount, maximum = all) } }
        // Only the addresses of this chain can be picked.
        compose.onNodeWithText("冷錢包").assertDoesNotExist(); compose.onNodeWithText("存到地址簿").assertDoesNotExist(); compose.onNodeWithText("MAX 轉入").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(max, form.recipient) }; compose.onNodeWithText("地址簿：MAX 轉入", useUnmergedTree = true).assertExists(); compose.onNodeWithText("小心，這可能是假地址").assertDoesNotExist(); capture("v0120-pick.png")
        compose.runOnIdle { form = form.copy(draft = draft(max)) }
        compose.onNodeWithText("MAX 轉入").assertIsDisplayed(); compose.onNodeWithText(max).assertIsDisplayed(); compose.onNodeWithText(confirm).performScrollTo().assertIsEnabled()
    }
    @Test fun aFakeAddressIsNotSignedBeforeItWasCompared() {
        var signed = 0; var form by mutableStateOf(TransferUi(asset.id, recipient = fake)); compose.setContent { App(wallet, form, onConfirm = { signed++ }) }
        compose.onNodeWithText("小心，這可能是假地址").performScrollTo().assertIsDisplayed(); compose.onNodeWithText("它和地址簿的「MAX 轉入」很像", substring = true).assertExists(); capture("v0120-fake-entry.png")
        compose.runOnIdle { form = form.copy(draft = draft(fake)) }
        compose.onNodeWithText("小心，這可能是假地址").performScrollTo().assertIsDisplayed(); capture("v0120-fake-review.png")
        compose.onNodeWithText(confirm).performScrollTo().assertIsNotEnabled().performClick(); compose.runOnIdle { assertEquals(0, signed) }
        val tick = compose.onNodeWithText("我已經向收款人確認過整個地址"); tick.performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(confirm).performScrollTo().assertIsEnabled().performClick(); compose.runOnIdle { assertEquals(1, signed) }
        // A new estimate has to be checked again.
        compose.runOnIdle { form = form.copy(draft = draft(fake, 10)) }; compose.onNodeWithText(confirm).performScrollTo().assertIsNotEnabled()
    }
    @Test fun theAddressBookIsKeptInSettings() {
        val calls = mutableListOf<String>(); val features = FeatureActions(saveContact = { chain, address, name, done -> calls += "$chain $address $name"; done() }, renameContact = { id, name -> calls += "$id=$name" }, deleteContact = { calls += "-$it" })
        compose.setContent { App(wallet, features = features) }
        compose.onNodeWithText("設定").performClick(); compose.onNodeWithText("地址簿").performClick(); compose.onNodeWithText(max).assertIsDisplayed(); capture("v0120-book.png")
        compose.onNodeWithText("新增地址").performClick(); compose.onNodeWithText("名稱").performTextInput("朋友"); compose.onNodeWithText("收款地址 · Ethereum").performTextInput(fake)
        compose.onNodeWithText("小心，這可能是假地址").assertExists(); capture("v0120-book-add.png"); compose.onNodeWithText("儲存").performScrollTo().assertIsNotEnabled(); compose.onNodeWithText("我已經向收款人確認過整個地址").performScrollTo().performClick(); compose.onNodeWithText("儲存").performScrollTo().performClick(); compose.onNodeWithText("名稱").assertDoesNotExist()
        compose.onNodeWithText("MAX 轉入").performClick(); compose.onNodeWithText("改名").performClick(); compose.onNode(hasSetTextAction()).performTextReplacement("MAX"); compose.onNodeWithText("儲存").performClick()
        compose.onNodeWithText("從地址簿刪除").performClick(); compose.runOnIdle { assertEquals(listOf("ETH $fake 朋友", "1=MAX"), calls) }
        compose.onAllNodesWithText("從地址簿刪除").onLast().performClick(); compose.runOnIdle { assertEquals("-1", calls.last()) }
    }
    @Test fun aSentTransferCanBeSavedAndShowsItsNameAfterwards() {
        val record = TransferRecord("0x" + "ab".repeat(32), "e", Chain.ETH, "ETH", max, "1", TransferStatus.CONFIRMED, 1); var state by mutableStateOf(wallet.copy(contacts = emptyList(), transfers = listOf(record))); var saved = ""
        compose.setContent { App(state, features = FeatureActions(saveContact = { chain, address, name, done -> saved = "$chain $address $name"; done() })) }
        compose.onNodeWithText("活動").performClick(); compose.onNodeWithText("傳送 ETH").performClick(); compose.onNodeWithText("存到地址簿").performClick()
        compose.onNodeWithText("儲存").performScrollTo().assertIsNotEnabled(); compose.onNodeWithText("名稱").performTextInput("MAX"); compose.onNodeWithText("儲存").performScrollTo().performClick(); compose.runOnIdle { assertEquals("ETH $max MAX", saved); state = state.copy(contacts = wallet.contacts) }
        compose.onNodeWithText("存到地址簿").assertDoesNotExist(); compose.onNodeWithText("MAX 轉入").assertIsDisplayed(); compose.onNodeWithContentDescription("返回").performClick(); compose.onNodeWithText("MAX 轉入 · 已確認", substring = true).assertIsDisplayed()
    }

    private val today = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
    private fun day(ago: Int, btc: String, partial: Boolean = false) = DayRecord(today - ago, System.currentTimeMillis() - ago * 86_400_000L, listOf(DayHolding("BTC", BigDecimal(btc), BigDecimal(btc) * BigDecimal(90000)), DayHolding("USDT", BigDecimal(1200), BigDecimal(1200)), DayHolding("NIGHT", BigDecimal(500), null)), partial, BigDecimal("32.9"))
    private val days = listOf(day(70, "0.05"), day(25, "0.1"), day(24, "0.1"), day(23, "0.12"), day(20, "0.12"), day(12, "0.15", true), day(11, "0.15"), day(10, "0.16"), day(4, "0.16"), day(3, "0.18"), day(1, "0.2"), day(0, "0.2"))
    private fun openRecord() { compose.onNodeWithText("查看走勢 ›", useUnmergedTree = true).performClick(); compose.onNodeWithText("估算走勢").assertIsSelected(); compose.onNodeWithText("每日紀錄").performClick() }
    @Test fun theDailyRecordShowsWhatWasHeldAndLeavesGapsEmpty() {
        var deleted = 0; var records by mutableStateOf(DayRecords(days)); compose.setContent { App(wallet.copy(preferences = Preferences(currency = "TWD")), records = records, features = FeatureActions(deleteRecords = { deleted++; records = DayRecords() })) }
        openRecord(); compose.onAllNodesWithText("19,200.00 USDT").onFirst().assertIsDisplayed(); compose.onNodeWithText("≈ NT$ 631,680 · 當天匯率 32.9").assertIsDisplayed(); compose.onNodeWithText("期間增減（包含存入和轉出） · +9,000.00 USDT").assertExists(); capture("v0120-record.png")
        compose.onNodeWithText("0.2 BTC").performScrollTo().assertIsDisplayed(); compose.onNodeWithText("18,000.00 USDT").assertExists(); compose.onNodeWithText("當時沒有價格").assertExists(); capture("v0120-record-held.png")
        // The day before yesterday was not recorded, so the button goes to the day before that.
        repeat(2) { compose.onNodeWithContentDescription("前一天").performScrollTo().performClick() }; compose.onNodeWithText("17,400.00 USDT").assertExists()
        compose.onNodeWithText("一星期").performScrollTo().performClick(); compose.onNodeWithText("期間增減（包含存入和轉出） · +3,600.00 USDT").assertExists(); compose.onAllNodesWithText("全部").onLast().performScrollTo().performClick(); compose.onNodeWithText("期間增減（包含存入和轉出） · +13,500.00 USDT").assertExists()
        compose.onNodeWithText("查看每日資料").performScrollTo().performClick(); compose.onNodeWithText("關閉").performClick()
        compose.onNodeWithText("刪除全部紀錄").performScrollTo().performClick(); compose.runOnIdle { assertEquals(0, deleted) }; compose.onAllNodesWithText("刪除全部紀錄").onLast().performClick()
        compose.runOnIdle { assertEquals(1, deleted) }; compose.onNodeWithText("還沒有紀錄", substring = true).performScrollTo().assertIsDisplayed()
    }
    @Test fun partialDaysPrivacyAndADamagedFileAreNamed() {
        var state by mutableStateOf(wallet); var records by mutableStateOf(DayRecords(listOf(day(1, "0.1"), day(0, "0.3", true)))); compose.setContent { App(state, records = records) }; openRecord()
        compose.onNodeWithText("部分估值：這天有資料沒有更新", substring = true).assertExists(); compose.onNodeWithText("期間增減", substring = true).assertDoesNotExist(); compose.onNodeWithText("當天匯率", substring = true).assertDoesNotExist()
        compose.runOnIdle { state = state.copy(preferences = Preferences(privacy = true)) }
        compose.onNodeWithText("隱私模式已隱藏走勢與估值").assertExists(); for (text in listOf("28,200.00 USDT", "0.3 BTC", "查看每日資料")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.runOnIdle { records = DayRecords(unreadable = true) }; compose.onNodeWithText("紀錄檔打不開", substring = true).assertExists(); compose.onNodeWithText("一個月").assertDoesNotExist(); compose.onNodeWithText("刪除全部紀錄").assertExists()
    }
}
