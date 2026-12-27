package io.ledgerlens.app.model

import org.json.JSONObject
import java.math.BigDecimal

const val NIGHT_UNIT = "0691b2fecca1ac4f53cb6dfb00b7013e561d1f34403b957cbb5af1fa4e49474854"
/** NIGHT has a price and can be sent, so its scale never depends on a token registry. Other tokens without a listed scale have none. */
fun cardanoDecimals(unit: String, listed: Int?) = if (unit.equals(NIGHT_UNIT, ignoreCase = true)) 6 else listed ?: 0
const val ETH_USDT = "0xdac17f958d2ee523a2206206994597c13d831ec7"
const val TRON_USDT = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
fun canTransfer(asset: Asset) = if (asset.contract == null) asset.decimals == asset.chain.decimals && asset.symbol == asset.chain.symbol else asset.decimals == 6 && when (asset.chain) {
    Chain.ETH -> asset.symbol == "USDT" && asset.contract.lowercase() == ETH_USDT
    Chain.TRON -> asset.symbol == "USDT" && asset.contract == TRON_USDT
    Chain.ADA -> asset.symbol == "NIGHT" && asset.contract.lowercase() == NIGHT_UNIT
    else -> false
}
fun accountJson(a: Account) = JSONObject().put("id", a.id).put("chain", a.chain.name).put("path", a.path).put("publicKey", a.publicKey).put("address", a.address)
data class TransferDraft(val assetId: String, val accountId: String, val chain: Chain, val symbol: String, val recipient: String,
    val amount: BigDecimal, val fee: BigDecimal, val extraNative: BigDecimal, val preparedJson: String, val expiresAt: Long)
/**
 * EXPIRED never went through and never can. RELEASED is not on the network either, but nothing rules it out for good:
 * the account may send again, and [io.ledgerlens.app.data.TransferSync.beforeSending] looks for it first.
 */
enum class TransferStatus { SUBMITTING, PENDING, UNKNOWN, CONFIRMED, FAILED, EXPIRED, RELEASED }
/** Sent, but without a final result yet. */
val unresolved = setOf(TransferStatus.SUBMITTING, TransferStatus.PENDING, TransferStatus.UNKNOWN)
data class TransferRecord(val txid: String, val accountId: String, val chain: Chain, val symbol: String, val recipient: String,
    val amount: String, val status: TransferStatus, val createdAt: Long = System.currentTimeMillis(), val balanceUpdateAttempted: Boolean = false, val error: String? = null,
    /** Ethereum: the number of the transaction. Only one transaction per number can ever go through. Dropped when the user unlocks the account. */
    val nonce: Long? = null,
    /** TRON and Cardano: the end of its validity in the time of the chain, in milliseconds. */
    val validUntil: Long? = null)
private const val CARDANO_SLOT_ZERO = 1_591_566_291L
val TransferDraft.nonce get() = JSONObject(preparedJson).optJSONObject("txData")?.optString("nonce")?.toLongOrNull()
val TransferDraft.validUntil get() = JSONObject(preparedJson).let { row -> when (chain) {
    Chain.TRON -> row.optJSONObject("transaction")?.optJSONObject("raw_data")?.optLong("expiration")?.takeIf { it > 0 }
    Chain.ADA -> row.optJSONObject("ledgerRequest")?.optJSONObject("tx")?.optString("ttl")?.toLongOrNull()?.let { (it + CARDANO_SLOT_ZERO) * 1000 }
    else -> null
} }
const val UNLOCK_AFTER = 24 * 3_600_000L
/** These never expire. Where the app cannot rule out a second payment, only the user can unlock the account. */
val TransferRecord.needsUser get() = status == TransferStatus.UNKNOWN && (chain == Chain.BTC || chain == Chain.ETH)
fun TransferRecord.canUnlock(now: Long) = needsUser && now - createdAt >= UNLOCK_AFTER
/** How handing a signed transaction to the network ended. Only the page after sending depends on it: the record stays unresolved unless it was accepted. */
enum class Submission { ACCEPTED, UNCERTAIN, REFUSED }
/** The node answered and declined. Every other failure leaves open whether it took the transaction. */
class SubmissionRefused(message: String) : Exception(message)
fun submissionAfter(e: Exception) = if (e is SubmissionRefused) Submission.REFUSED else Submission.UNCERTAIN
data class TransferUi(val assetId: String? = null, val recipient: String = "", val amount: String = "", val maximum: Boolean = false,
    val draft: TransferDraft? = null,
    /** Earlier transactions counted as not sent when this page was opened. The user may be paying one of them again. */
    val given: Set<String> = emptySet(), val working: Boolean = false, val stage: String? = null, val error: String? = null, val submission: Submission = Submission.ACCEPTED)

/** Address-only QR import; payment amounts and contract calls never execute from a QR. */
fun recipientFromQr(chain: Chain, raw: String): String {
    val text = raw.trim(); require(text.length in 1..600) { "QR address is invalid" }
    if (!text.contains(':')) return text
    val scheme = text.substringBefore(':').lowercase()
    val allowed = when (chain) { Chain.BTC -> "bitcoin"; Chain.ETH -> "ethereum"; Chain.TRON -> "tron"; Chain.ADA -> "cardano" }
    require(scheme == allowed) { "QR code belongs to a different network" }
    var address = text.substringAfter(':').substringBefore('?')
    if (chain == Chain.ETH && address.contains('@')) { require(address.substringAfter('@') == "1") { "Only Ethereum mainnet is supported" }; address = address.substringBefore('@') }
    require(!address.contains('/') && !address.contains('@') && !address.startsWith("pay-")) { "Contract payment QR is unsupported; paste the recipient address" }
    return address
}
