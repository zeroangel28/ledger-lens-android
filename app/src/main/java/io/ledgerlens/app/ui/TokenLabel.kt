package io.ledgerlens.app.ui

/** Characters that count as letters but draw nothing. */
private const val BLANK_LETTERS = "\u115F\u1160\u2800\u3164\uFFA0"
/** Contracts choose their own names, and some consist only of characters that cannot be seen. */
internal fun isUnnamed(symbol: String) = symbol.all { it.isWhitespace() || it in BLANK_LETTERS || it.category in listOf(CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.NON_SPACING_MARK) }
internal fun tokenLabel(symbol: String, s: Strings) = if (isUnnamed(symbol)) s["tokenUnnamed"] else symbol
/** Without a name the contract is the only thing that tells such tokens apart. */
internal fun unnamedContract(symbol: String, contract: String?) = contract?.takeIf { isUnnamed(symbol) }?.let { if (it.length <= 14) it else it.take(6) + "…" + it.takeLast(4) }
