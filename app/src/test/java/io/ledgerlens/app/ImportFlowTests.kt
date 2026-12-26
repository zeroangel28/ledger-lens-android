package io.ledgerlens.app

import io.ledgerlens.app.crypto.*
import io.ledgerlens.app.data.EncryptedStore
import io.ledgerlens.app.ledger.*
import io.ledgerlens.app.model.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Account import against a simulated Ledger. Expected keys and addresses come from bitcoinjs-lib, ethers and
 * cardano-serialization-lib (not from this app), using the public "abandon ... about" test phrase. Never fund it.
 */
class ImportFlowTests {
    private val vectors = JSONArray(javaClass.getResource("/import-vectors.json")!!.readText()).let { a -> (0 until a.length()).map(a::getJSONObject) }
    private fun vector(chain: Chain, index: Int) = vectors.first { it.getString("chain") == chain.name && it.getInt("index") == index }
    private val ok = byteArrayOf(0x90.toByte(), 0)

    /** Answers public-key commands only, and records whether the device was asked to display something. */
    private inner class FakeLedger(val row: JSONObject, val status: String? = null, val cardanoMajor: Int = 7, val address: String = row.optString("device")) : LedgerTransport {
        val sent = mutableListOf<String>(); var displayed = false
        override fun close() {}
        override suspend fun exchange(apdu: ByteArray): ByteArray {
            ReadOnlyPolicy.validate(apdu); sent += apdu.hex()
            status?.let { return it.unhex() }
            val key = row.getString("key"); val ins = apdu[1].toInt() and 255
            return when (Chain.valueOf(row.getString("chain"))) {
                Chain.BTC -> { displayed = apdu[5] == 1.toByte(); key.toByteArray() + ok }
                Chain.ETH, Chain.TRON -> { displayed = apdu[2] == 1.toByte(); byteArrayOf(65) + key.unhex() + byteArrayOf(address.length.toByte()) + address.toByteArray() + ok }
                Chain.ADA -> when {
                    ins == 0 -> byteArrayOf(cardanoMajor.toByte(), 1, 0, 0) + ok
                    ins == 0x10 -> key.unhex() + ok
                    apdu[2] == 1.toByte() -> address.unhex() + ok
                    else -> { displayed = true; ok }
                }
            }
        }
    }
    private fun failure(block: suspend () -> Unit): String {
        try { runBlocking { block() } } catch (e: Exception) { return e.message.orEmpty() }
        throw AssertionError("Expected import to fail")
    }

    @Test fun everyChainAndAccountIndexMatchesIndependentLibraries() = runBlocking {
        for (chain in Chain.entries) for (index in listOf(0, 1, 7)) {
            val row = vector(chain, index); val device = FakeLedger(row)
            val account = PublicKeyReader.read(SerializedTransport(device), chain, index, "")
            assertEquals("$chain #$index", row.getString("address"), account.address)
            assertEquals(chain.path(index), account.path)
            assertEquals("${chain.title} ${index + 1}", account.name)
            assertTrue("$chain must be shown on the device", device.displayed)
            val path = PublicKeyReader.encodePath(chain.path(index)).hex()
            assertTrue("$chain path sent to device", device.sent.any { it.contains(path) })
        }
    }
    @Test fun secondReceivingAddressMatchesIndependentLibraries() = runBlocking {
        for (chain in listOf(Chain.BTC, Chain.ADA)) for (index in listOf(0, 1, 7)) {
            val row = vector(chain, index)
            val account = PublicKeyReader.read(FakeLedger(row), chain, index, "Savings")
            assertEquals("Savings", account.name)
            assertEquals(row.getString("next"), account.receivingAddress(1).address)
        }
    }
    @Test fun importedAccountsSurviveRestart() = runBlocking {
        val accounts = Chain.entries.map { PublicKeyReader.read(FakeLedger(vector(it, 0)), it, 0, "") }
        assertEquals(4, accounts.map { it.id }.toSet().size)
        val state = PortfolioState(accounts, accounts.associate { it.id to AccountSnapshot(listOf(nativePlaceholder(it)), at = 0, complete = false) })
        val loaded = EncryptedStore.decode(EncryptedStore.encode(state))
        assertEquals(accounts, loaded.accounts); assertFalse(loaded.assets.any { it.balanceKnown })
    }
    @Test fun wrongLedgerAppCannotCreateAnAccount() {
        // The Ethereum and TRON apps share the same command bytes, so only the address check separates them.
        assertTrue(failure { PublicKeyReader.read(FakeLedger(vector(Chain.ETH, 0)), Chain.TRON, 0, "") }.contains("do not match"))
        assertTrue(failure { PublicKeyReader.read(FakeLedger(vector(Chain.TRON, 0)), Chain.ETH, 0, "") }.contains("do not match"))
    }
    @Test fun mismatchedDeviceAddressIsRejected() {
        for (chain in listOf(Chain.ETH, Chain.TRON, Chain.ADA)) {
            val other = vector(chain, 1).getString("device")
            assertTrue(failure { PublicKeyReader.read(FakeLedger(vector(chain, 0), address = other), chain, 0, "") }.contains("match"))
        }
    }
    @Test fun rejectionLockAndMissingAppFailOnEveryChain() {
        for (chain in Chain.entries) for (status in listOf("6985", "5515", "6e00", "6d00"))
            assertTrue(failure { PublicKeyReader.read(FakeLedger(vector(chain, 0), status), chain, 0, "") }.contains(status.uppercase()))
    }
    @Test fun unsupportedCardanoAppAndInvalidIndexAreRejected() {
        for (major in listOf(6, 9)) assertTrue(failure { PublicKeyReader.read(FakeLedger(vector(Chain.ADA, 0), cardanoMajor = major), Chain.ADA, 0, "") }.contains("unsupported"))
        for (index in listOf(-1, 1001)) for (chain in Chain.entries) {
            val device = FakeLedger(vector(chain, 0)); failure { PublicKeyReader.read(device, chain, index, "") }
            assertTrue(device.sent.isEmpty())
        }
    }
}
