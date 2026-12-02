package io.ledgerlens.app.model

import java.math.BigDecimal
import java.math.MathContext

enum class WatchCoin(val label: String) {
    NIGHT("NIGHT"), ADA("ADA"), ETH("ETH"), BTC("BTC"), TRX("TRX (TRON)"), USDT("USDT")
}

data class AdaNightRate(val nightPerAda: BigDecimal, val adaPerNight: BigDecimal, val at: Long)

fun adaNightRate(quotes: Map<WatchCoin, Quote>): AdaNightRate? {
    val ada = quotes[WatchCoin.ADA] ?: return null
    val night = quotes[WatchCoin.NIGHT] ?: return null
    if (ada.state != QuoteState.LIVE || night.state != QuoteState.LIVE ||
        ada.price.signum() <= 0 || night.price.signum() <= 0 || ada.at != night.at
    ) return null
    return AdaNightRate(
        ada.price.divide(night.price, MathContext.DECIMAL64),
        night.price.divide(ada.price, MathContext.DECIMAL64),
        ada.at
    )
}
