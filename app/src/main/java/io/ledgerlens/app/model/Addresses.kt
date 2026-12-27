package io.ledgerlens.app.model

/**
 * One spelling per address. QR codes often carry bech32 in capitals, which is the same address, while providers answer in lower case.
 * Base58 (1…, 3…, T…) is case-sensitive and stays as it is. The engine already returns Cardano addresses in one spelling.
 */
fun normalizeAddress(chain: Chain, address: String) =
    if (chain == Chain.ETH || chain == Chain.BTC && address.startsWith("bc1", ignoreCase = true)) address.lowercase() else address

/** Versions before 0.10.0 stored watched addresses as typed. In capitals their payments never matched, so those empty logs are dropped and read again. */
fun PortfolioState.withNormalizedAddresses(): PortfolioState {
    val changed = accounts.filter { it.watchOnly && it.address != normalizeAddress(it.chain, it.address) }.map { it.id }.toSet()
    return if (changed.isEmpty()) this else copy(accounts = accounts.map { if (it.id in changed) it.copy(address = normalizeAddress(it.chain, it.address)) else it }, receipts = receipts - changed)
}

/** Expects a normalized [address]. */
fun PortfolioState.hasAddress(chain: Chain, address: String) = accounts.filter { it.chain == chain }.any { a ->
    a.address == address || a.canRotateReceivingAddress && (0..a.receiveIndex).any { a.receivingAddress(it).address == address }
}
fun PortfolioState.watchedCopies(account: Account) = accounts.filter { it.watchOnly && it.chain == account.chain && it.address == account.address }.map { it.id }.toSet()
/** Other accounts that hold the very same address, for example a watched copy of a Ledger account. */
fun PortfolioState.sameAddress(a: Account): List<Account> = accounts.filter { it.id != a.id && it.chain == a.chain && it.address == a.address }
