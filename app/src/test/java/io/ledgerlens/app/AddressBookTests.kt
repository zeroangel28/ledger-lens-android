package io.ledgerlens.app

import io.ledgerlens.app.crypto.AddressCodec
import io.ledgerlens.app.data.EncryptedStore
import io.ledgerlens.app.model.*
import io.ledgerlens.app.ui.Strings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AddressBookTests {
    private val max = "0x8a1b2c3d4e5f60718293a4b5c6d7e8f901234567"; private val fake = "0x8a1bffffffffffffffffffffffffffffffff4567"
    private val tron = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private fun contact(address: String, chain: Chain = Chain.ETH, name: String = "MAX") = Contact(name, name, chain, address, 1)
    private fun paid(sender: String) = ReceiptLog(listOf(Receipt("t-$sender", "a", Chain.ETH, "ETH", "0.01", 1, sender)))
    private fun sent(address: String) = TransferRecord("s-$address", "a", Chain.ETH, "ETH", address, "1", TransferStatus.CONFIRMED, 1)
    private fun PortfolioState.check(address: String, chain: Chain = Chain.ETH) = knownAddresses(chain).lookalike(chain, address)

    @Test fun contactsAreSavedAndOlderFilesHaveNone() {
        val state = PortfolioState(contacts = listOf(contact(max), contact(tron, Chain.TRON, "冷錢包")))
        val json = JSONObject(EncryptedStore.encode(state).toString()); assertEquals(state.contacts, EncryptedStore.decode(json).contacts)
        json.remove("contacts"); assertTrue(EncryptedStore.decode(json).contacts.isEmpty())
        assertEquals("MAX", state.contact(Chain.ETH, " " + max.uppercase().replace("0X", "0x") + " ")?.name); assertNull(state.contact(Chain.TRON, max)); assertNull("case matters on TRON", state.contact(Chain.TRON, tron.lowercase()))
    }
    @Test fun aFakeIsFoundWherePeopleLook() {
        assertTrue(looksLike(Chain.ETH, max, fake)); assertFalse(looksLike(Chain.ETH, max, max))
        assertTrue("three and three", looksLike(Chain.ETH, max, "0x8a1" + "f".repeat(34) + "567")); assertTrue("only the end, but five", looksLike(Chain.ETH, max, "0x" + "f".repeat(35) + "34567"))
        assertFalse("two and three", looksLike(Chain.ETH, max, "0x8a" + "f".repeat(35) + "567")); assertFalse("only the start", looksLike(Chain.ETH, max, "0x8a1b2" + "f".repeat(35)))
        assertFalse("still being typed", looksLike(Chain.ETH, max, max.dropLast(1))); assertFalse(looksLike(Chain.ETH, max, ""))
        // Most fakes on TRON only match the end, and nobody notices a changed capital.
        assertTrue(looksLike(Chain.TRON, tron, "TX" + "a".repeat(27) + "jLj6t")); assertTrue(looksLike(Chain.TRON, tron, "TX" + "a".repeat(27) + "jlJ6T"))
        assertTrue(looksLike(Chain.BTC, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "bc1qar0" + "x".repeat(30) + "f5mdq")); assertTrue("the long kind too", looksLike(Chain.BTC, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "bc1qar0" + "x".repeat(50) + "f5mdq"))
        assertTrue("another type", looksLike(Chain.ADA, "addr1q" + "a".repeat(92) + "cdefg", "addr1v" + "w".repeat(47) + "cdefg")); assertTrue(looksLike(Chain.BTC, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "bc1par0" + "x".repeat(50) + "f5mdq"))
        for (n in 1..41) assertFalse("still being typed", looksLike(Chain.BTC, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq".take(n)))
        assertFalse("the common start says nothing", looksLike(Chain.BTC, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "bc1qzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"))
    }
    @Test fun addressesOfOneWalletDoNotLookLikeEachOther() {
        val rows = JSONArray(javaClass.getResource("/import-vectors.json")!!.readText())
        val btc = (0 until rows.length()).map(rows::getJSONObject).first { it.getString("address").startsWith("bc1") }.getString("key")
        val ada = "aaaca5e7adc69a03ef1f5c017ed02879e8ca871df028461ed9bf19fb8fa15038b40c44dfd9be08591b62be7f9991c85f812d8196927f3c824d9fcb17d275089e"
        for ((chain, all) in listOf(Chain.BTC to (0..40).map { AddressCodec.btc(btc, 0, it) }, Chain.ADA to (0..40).map { AddressCodec.cardano(ada, 0, it) })) for (a in all) for (b in all) assertFalse("$a $b", looksLike(chain, a, b))
    }
    @Test fun theWarningNamesTheStrongestMatchAndLeavesTheRealOneAlone() {
        val own = Account("a", "主帳戶", Chain.ETH, Chain.ETH.path(0), "k", max, 1)
        assertNull(PortfolioState().check(fake)); assertEquals(KnownAs.SENT, PortfolioState(transfers = listOf(sent(max))).check(fake)?.source)
        assertEquals(KnownAs.RECEIVED, PortfolioState(receipts = mapOf("a" to paid(max))).check(fake)?.source); assertEquals(KnownAddress(max, KnownAs.OWN, "主帳戶"), PortfolioState(listOf(own)).check(fake))
        val book = PortfolioState(contacts = listOf(contact(max)), transfers = listOf(sent(max)), receipts = mapOf("a" to paid(fake)))
        assertEquals(KnownAddress(max, KnownAs.CONTACT, "MAX"), book.check(fake.uppercase().replace("0X", "0x")))
        assertNull("a fake in the history must not make the saved address suspicious", book.check(max)); assertNull("another chain", book.check(fake, Chain.TRON))
        // Without the address book nobody can say which of the two is real.
        assertEquals(KnownAs.RECEIVED, book.copy(contacts = emptyList()).check(max)?.source)
        // Paying a fake once does not make it trusted, and neither does saving it.
        assertEquals("MAX", book.copy(transfers = listOf(sent(fake))).check(fake)?.name); assertEquals("MAX", book.copy(contacts = listOf(contact(max), contact(fake, name = "MAX 2"))).check(fake)?.name)
    }
    @Test fun refusalsAreExplainedInEveryLanguage() {
        for (language in listOf("zh-TW", "zh-CN", "en")) Strings(language).let { s ->
            assertEquals(s["bookTwice"], s.explain("Address is already saved")); assertEquals(s["bookNameUsed"], s.explain("Contact name is already used"))
            for (source in KnownAs.entries) assertNotEquals("known" + source.name, s["known" + source.name])
        }
    }
}
