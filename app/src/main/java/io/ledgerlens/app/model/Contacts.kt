package io.ledgerlens.app.model

/** A recipient the user saved. Only the name can be changed later: another address is another contact. */
data class Contact(val id: String, val name: String, val chain: Chain, val address: String, val addedAt: Long = System.currentTimeMillis())
enum class KnownAs { CONTACT, OWN, SENT, RECEIVED }
data class KnownAddress(val address: String, val source: KnownAs, val name: String? = null)

fun PortfolioState.contact(chain: Chain, address: String): Contact? = normalizeAddress(chain, address.trim()).let { wanted -> contacts.find { it.chain == chain && it.address == wanted } }

/** Every address of a kind starts the same way, so this part says nothing about who it belongs to. */
private fun fixedPart(chain: Chain, address: String) = when (chain) {
    Chain.ETH -> 2
    Chain.TRON -> 1
    Chain.ADA -> 6
    Chain.BTC -> if (address.startsWith("bc1")) 4 else 1
}
/** While an address is still being typed, its start is the same as that of the right one. */
private fun whole(chain: Chain, address: String) = when (chain) {
    Chain.ETH -> address.length == 42
    Chain.TRON -> address.length == 34
    Chain.ADA -> address.length == 58 || address.length == 103
    Chain.BTC -> if (address.startsWith("bc1")) address.length == 42 || address.length == 62 else address.length in 26..35
}
/**
 * Fake addresses are made to match where people look: a few characters at the start and at the end. By chance this happens
 * about once in millions of pairs. Capitals are ignored, because people do not notice them either.
 */
internal fun looksLike(chain: Chain, a: String, b: String): Boolean {
    if (a == b || !whole(chain, a) || !whole(chain, b)) return false
    val head = a.drop(fixedPart(chain, a)).commonPrefixWith(b.drop(fixedPart(chain, b)), ignoreCase = true).length; val tail = a.commonSuffixWith(b, ignoreCase = true).length
    return tail >= 5 || head >= 6 || tail >= 3 && head + tail >= 6
}

/** Strongest source first. Payments can come from anyone, also from the makers of fake addresses, so they come last. */
fun PortfolioState.knownAddresses(chain: Chain): List<KnownAddress> {
    val own = accounts.filter { it.chain == chain && !it.watchOnly }
    return (contacts.filter { it.chain == chain }.map { KnownAddress(it.address, KnownAs.CONTACT, it.name) } +
        // The first and the current one. Working out every issued address would take seconds.
        own.flatMap { a -> listOf(a.address to a.name) + if (a.canRotateReceivingAddress && a.receiveIndex > 0) listOfNotNull(runCatching { a.receivingAddress().address to a.name }.getOrNull()) else emptyList() }
            .map { (address, name) -> KnownAddress(normalizeAddress(chain, address), KnownAs.OWN, name) } +
        transfers.filter { it.chain == chain }.map { KnownAddress(normalizeAddress(chain, it.recipient), KnownAs.SENT) } +
        receipts.values.flatMap { it.rows }.filter { it.chain == chain && it.sender != null }.map { KnownAddress(normalizeAddress(chain, it.sender!!), KnownAs.RECEIVED) })
        .distinctBy { it.address }
}

/**
 * A known address that [typed] could be mistaken for. A saved or own address is only compared with other saved or own ones:
 * fakes that arrive later in the history must not make the real one look suspicious.
 */
fun List<KnownAddress>.lookalike(chain: Chain, typed: String): KnownAddress? {
    val address = normalizeAddress(chain, typed.trim())
    fun KnownAddress.trusted() = source == KnownAs.CONTACT || source == KnownAs.OWN
    val rows = if (any { it.address == address && it.trusted() }) filter { it.trusted() } else this
    return rows.firstOrNull { looksLike(chain, it.address, address) }
}
