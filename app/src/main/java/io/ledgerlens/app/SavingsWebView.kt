package io.ledgerlens.app

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.ledgerlens.app.model.PortfolioState
import io.ledgerlens.app.model.QuoteState
import io.ledgerlens.app.ui.Strings
import org.json.JSONObject
import java.math.RoundingMode

internal const val SAVINGS_URL = "https://appassets.androidplatform.net/savings/dashboard.html"
private const val HOME_URL = "$SAVINGS_URL?view=home"

@SuppressLint("SetJavaScriptEnabled")
internal fun savingsWebView(context: Context, page: String, onReady: (WebView) -> Unit): WebView =
    WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (url == page) onReady(view)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                if (request.url.toString() == page && request.isForMainFrame && request.method == "GET") {
                    return WebResourceResponse("text/html", "UTF-8", context.assets.open("savings/dashboard.html"))
                }
                return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
            }
        }
    }

internal const val SAVINGS_WALLET_EXTRA = "savings_wallet_estimate"

internal fun savingsWalletEstimate(state: PortfolioState): JSONObject {
    val priced = state.assets.filter {
        it.balanceKnown && it.quote != null && it.quote.state != QuoteState.MISSING
    }
    val unpriced = state.assets.any { asset ->
        !asset.balanceKnown || (asset.quantity.signum() > 0 &&
            (asset.quote == null || asset.quote.state == QuoteState.MISSING))
    }
    val emptyWallet = state.assets.isNotEmpty() && state.assets.all { it.balanceKnown && it.quantity.signum() == 0 }
    val amount = if (priced.isEmpty() && !emptyWallet) null else priced.sumOf { it.value }.toPlainString()
    return JSONObject()
        .put("usdt", amount ?: JSONObject.NULL)
        .put("partial", unpriced || !state.valuationComplete)
        .put("stale", priced.any { it.quote?.state == QuoteState.STALE })
}

@Composable
internal fun FinanceHome(state: PortfolioState, modifier: Modifier) {
    val strings = Strings(state.preferences.language)
    val privacy = state.preferences.privacy
    val subtitle = if (state.hasKnownValuation) strings["spot"] else strings["walletEmpty"]
    val amount = when {
        privacy -> "••••"
        !state.hasKnownValuation -> "—"
        else -> state.total.setScale(2, RoundingMode.HALF_UP).toPlainString() + " USDT"
    }
    val payload = JSONObject()
        .put("title", strings[if (state.valuationComplete) "walletEstimate" else "walletPartial"])
        .put("amount", amount)
        .put("subtitle", subtitle)
        .put("crypto", if (privacy) JSONObject.NULL else savingsWalletEstimate(state))
        .put("privacy", privacy)
        .put("privacyMessage", strings["homePrivacy"])
        .toString()
    var readyWeb by remember { mutableStateOf<WebView?>(null) }

    LifecycleResumeEffect(Unit) {
        readyWeb?.evaluateJavascript("window.refreshSavingsPreview()", null)
        onPauseOrDispose {}
    }
    androidx.compose.runtime.LaunchedEffect(readyWeb, payload) {
        readyWeb?.evaluateJavascript("window.updateWalletEstimate($payload)", null)
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            savingsWebView(context, HOME_URL) { web ->
                readyWeb = web
            }.apply {
                loadUrl(HOME_URL)
            }
        },
        onReset = null,
        onRelease = { web ->
            if (readyWeb === web) readyWeb = null
            web.destroy()
        }
    )
}
