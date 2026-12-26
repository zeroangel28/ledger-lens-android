package io.ledgerlens.app.model

import java.math.BigDecimal
import java.math.RoundingMode

/** Staking rows are display-only: this prefix can never be a chain contract, so they are never transferable. */
const val STAKING_PREFIX = "staking:"
const val STAKING_REWARD = "staking:reward"
const val STAKING_FROZEN = "staking:frozen"
const val STAKING_UNFREEZING = "staking:unfreezing"
val Asset.isStaking get() = contract?.startsWith(STAKING_PREFIX) == true
fun stakingAsset(a: Account, kind: String, amount: BigDecimal) =
    Asset("${a.id}:$kind", a.id, a.chain, a.chain.symbol, a.chain.title, amount, kind, a.chain.decimals)

enum class LedgerProblem { REJECTED, LOCKED, WRONG_APP, APP_VERSION, NO_DEVICE, TIMEOUT, DUPLICATE, OTHER }
private val statusCode = Regex("(?:Ledger status |\\b0x)([0-9a-fA-F]{4})\\b")

/** Translates device status words into something a person can act on. Null means this is not a Ledger problem. */
fun ledgerProblem(message: String): LedgerProblem? {
    when (statusCode.find(message)?.groupValues?.get(1)?.uppercase()) {
        "6985", "5501", "6E09" -> return LedgerProblem.REJECTED
        "5515", "6982", "6804", "6E11" -> return LedgerProblem.LOCKED
        "6E00", "6E01", "6D00", "6D02", "6511" -> return LedgerProblem.WRONG_APP
    }
    fun has(vararg text: String) = text.any { message.contains(it) }
    return when {
        has("Public key and device address do not match", "Cardano address derivation does not match Ledger") -> LedgerProblem.WRONG_APP
        has("Cardano app version unsupported") -> LedgerProblem.APP_VERSION
        has("Account already imported") -> LedgerProblem.DUPLICATE
        has("Ledger confirmation timed out") -> LedgerProblem.TIMEOUT
        has("No Ledger USB device found", "No Ledger Flex found", "Connect Ledger first", "USB write failed", "USB permission denied", "Ledger BLE", "BLE write", "Cannot open Ledger", "Ledger is busy") -> LedgerProblem.NO_DEVICE
        else -> null
    }
}

enum class WizardStep { CONNECT, CHAINS, DEVICE, DONE }
/** Pure import progress; the ViewModel supplies device results. */
data class ImportWizard(
    val step: WizardStep = WizardStep.CONNECT, val chains: List<Chain> = listOf(Chain.BTC, Chain.ETH), val accountIndex: Int = 0,
    val position: Int = 0, val imported: List<String> = emptyList(), val working: Boolean = false,
    val problem: LedgerProblem? = null, val detail: String? = null
) {
    val chain get() = chains.getOrNull(position)
    fun connected() = if (step == WizardStep.CONNECT) copy(step = WizardStep.CHAINS) else this
    fun toggle(c: Chain) = if (step != WizardStep.CHAINS) this else copy(chains = Chain.entries.filter { (it in chains) != (it == c) })
    fun start(index: Int) = if (step != WizardStep.CHAINS || chains.isEmpty() || index !in 0..1000) this else copy(step = WizardStep.DEVICE, accountIndex = index, position = 0, imported = emptyList(), problem = null, detail = null)
    fun reading() = copy(working = true, problem = null, detail = null)
    fun succeeded(accountId: String) = copy(imported = imported + accountId).next()
    fun skipped() = if (working) this else next()
    fun failed(message: String) = copy(working = false, problem = ledgerProblem(message) ?: LedgerProblem.OTHER, detail = message)
    private fun next() = if (step != WizardStep.DEVICE) this else copy(position = position + 1, working = false, problem = null, detail = null,
        step = if (position + 1 >= chains.size) WizardStep.DONE else WizardStep.DEVICE)
}

enum class SourceStatus { OK, BAD_KEY, BLOCKED, LIMITED, UNREACHABLE }
data class SourceResult(val label: String, val provider: String, val status: SourceStatus)
data class SourceReport(val results: List<SourceResult> = emptyList(), val running: Boolean = false, val at: Long = 0)

val LOCK_GRACE_MINUTES = listOf(0, 1, 5, 30)
/** Monotonic clock values; null means the app has not been left since the last unlock. */
fun shouldLock(enabled: Boolean, leftAt: Long?, now: Long, graceMinutes: Int) =
    enabled && leftAt != null && (now < leftAt || now - leftAt >= graceMinutes * 60_000L)

fun formatTwd(usdt: BigDecimal, rate: Quote): String = "NT$ " + "%,d".format(java.util.Locale.US, (usdt * rate.price).setScale(0, RoundingMode.HALF_UP).toBigInteger())
