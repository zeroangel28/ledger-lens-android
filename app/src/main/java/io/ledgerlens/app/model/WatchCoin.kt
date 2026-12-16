package io.ledgerlens.app.model

import java.math.BigDecimal
import java.math.MathContext

enum class WatchCoin(val label: String) {
    NIGHT("NIGHT"), ADA("ADA"), ETH("ETH"), BTC("BTC"), TRX("TRX (TRON)"), USDT("USDT")
}

data class ReferenceRate(val quotePerBase: BigDecimal, val basePerQuote: BigDecimal, val at: Long)

fun referenceRate(quotes: Map<WatchCoin, Quote>, base: WatchCoin, counter: WatchCoin): ReferenceRate? {
    val baseQuote = quotes[base] ?: return null
    val counterQuote = quotes[counter] ?: return null
    if (baseQuote.state != QuoteState.LIVE || counterQuote.state != QuoteState.LIVE ||
        baseQuote.price.signum() <= 0 || counterQuote.price.signum() <= 0 || baseQuote.at != counterQuote.at
    ) return null
    return ReferenceRate(
        baseQuote.price.divide(counterQuote.price, MathContext.DECIMAL64),
        counterQuote.price.divide(baseQuote.price, MathContext.DECIMAL64),
        baseQuote.at
    )
}
