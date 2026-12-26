package io.ledgerlens.app

import io.ledgerlens.app.model.TOKENS_UNREAD
import io.ledgerlens.app.ui.Strings
import org.junit.Assert.*
import org.junit.Test

class ExplainTests {
    private val languages = listOf("zh-TW", "zh-CN", "en").map(::Strings)

    @Test fun statusTextsExistInEveryLanguageWithoutAmounts() {
        val keys = listOf("balanceLoading", "tokensLoading", "tokensLoadingShort", "sendWaits", "tokensUnread", "balanceKept", "balanceRetry", "networkDown", "accountBusy",
            "receiptNotChecked", "receiptRetry", "receiptCheckedAt", "receiptLoading", "transferLoading", "transferError", "balanceTime")
        for (key in keys) { val texts = languages.map { it[key] }; assertEquals(key, 3, texts.toSet().size); for (text in texts) { assertNotEquals(key, text); assertTrue(text, text.isNotBlank() && text.none(Char::isDigit)) } }
    }
    @Test fun lostConnectionsAreNotBlamedOnTheProvider() {
        val lost = listOf("failed to connect to api.trongrid.io/203.0.113.1 (port 443) after 10000ms", "Software caused connection abort", "Unable to resolve host \"eth.blockscout.com\": No address associated with hostname",
            "eth.blockscout.com: timeout", "Read timed out", "Connection reset", "unexpected end of stream on https://mempool.space/...", "stream was reset: CANCEL")
        for (s in languages) for (error in lost) assertEquals(s["networkDown"] + "\n" + error, s.explain(error))
        val others = mapOf("Unable to resolve host \"data-api.binance.vision\"" to "binanceUnavailable", "api.trongrid.io: HTTP 429" to "tronBusy", "eth.blockscout.com: HTTP 403" to "blockscoutDown",
            "api.trongrid.io: HTTP 401" to "tronLimited", "Ledger confirmation timed out" to "problemTIMEOUT", "Account balance update in progress" to "accountBusy")
        for (s in languages) for ((error, key) in others) assertTrue(error, s.explain(error).startsWith(s[key]))
        assertEquals("Something new", languages[0].explain("Something new"))
    }
    @Test fun theUnreadMarkerIsNeverShown() {
        for (s in languages) {
            assertEquals(s["tokensUnread"], s.explain(TOKENS_UNREAD))
            for (reason in listOf("api.trongrid.io: HTTP 429", "timeout", "api.trongrid.io: HTTP 500")) {
                val text = s.explain("$reason\n$TOKENS_UNREAD"); assertEquals(s.explain(reason) + "\n" + s["tokensUnread"], text); assertFalse(text.contains(TOKENS_UNREAD))
            }
        }
    }
}
