package io.ledgerlens.app

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class SavingsActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var pageReady = false
    private val files: SavingsFiles by viewModels()

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                val backup = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = ByteArray(MAX_BYTES + 1)
                        var used = 0
                        while (used < bytes.size) {
                            val count = stream.read(bytes, used, bytes.size - used)
                            if (count < 0) break
                            used += count
                        }
                        require(used <= MAX_BYTES)
                        String(bytes, 0, used, Charsets.UTF_8).removePrefix("\uFEFF")
                    } ?: error("Cannot open selected file")
                }
                files.pendingImport = backup
                deliverImport()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast("無法讀取備份，請選擇有效且小於 512 KB 的 JSON。")
            }
        }
    }
    private val exportFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val payload = files.pendingExport
        files.pendingExport = null
        val uri = result.data?.data ?: return@registerForActivityResult
        if (result.resultCode != RESULT_OK || payload == null) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                        ?: error("Cannot open destination")
                }
                toast("已匯出")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast("無法匯出檔案")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = io.ledgerlens.app.ui.isLensDark(intent.getStringExtra(SAVINGS_THEME_EXTRA), systemDark)
        val page = savingsPage(dark)
        val background = if (dark) android.graphics.Color.rgb(16, 22, 34)
            else android.graphics.Color.rgb(245, 247, 250)
        web = savingsWebView(this, page) {
            pageReady = true
            val snapshot = intent.getStringExtra(SAVINGS_WALLET_EXTRA) ?: "null"
            web.evaluateJavascript("window.setSavingsWallet(JSON.parse(${JSONObject.quote(snapshot)}))", null)
            deliverImport()
        }.apply {
            setBackgroundColor(background)
            addJavascriptInterface(SavingsBridge(), "SavingsApp")
        }
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val content = android.widget.FrameLayout(this).apply {
            setBackgroundColor(background)
            addView(web, android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val safeArea = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                    androidx.core.view.WindowInsetsCompat.Type.ime()
            )
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }
        setContentView(content)
        androidx.core.view.ViewCompat.requestApplyInsets(content)
        androidx.core.view.WindowCompat.getInsetsController(window, content).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        web.loadUrl(page)
    }

    private inner class SavingsBridge {
        @JavascriptInterface
        fun close() = runOnUiThread { finish() }

        @JavascriptInterface
        fun requestImport() = runOnUiThread { importFile.launch(arrayOf("application/json", "text/plain")) }

        @JavascriptInterface
        fun requestReset() = runOnUiThread {
            AlertDialog.Builder(this@SavingsActivity)
                .setMessage("清除存錢設定並恢復空白？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除") { _, _ -> web.evaluateJavascript("window.resetSavings()", null) }
                .show()
        }

        @JavascriptInterface
        fun requestExport(kind: String, payload: String) = runOnUiThread {
            if (files.pendingExport != null || payload.length > MAX_BYTES ||
                payload.toByteArray(Charsets.UTF_8).size > MAX_BYTES
            ) return@runOnUiThread
            val (mime, name) = when (kind) {
                "json" -> "application/json" to "ledger-lens-savings.json"
                "csv" -> "text/csv" to "ledger-lens-savings.csv"
                else -> return@runOnUiThread
            }
            files.pendingExport = payload
            try {
                exportFile.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    putExtra(Intent.EXTRA_TITLE, name)
                })
            } catch (_: android.content.ActivityNotFoundException) {
                files.pendingExport = null
                toast("找不到可儲存檔案的應用程式")
            }
        }
    }

    private fun deliverImport() {
        if (!pageReady) return
        val backup = files.pendingImport ?: return
        files.pendingImport = null
        web.evaluateJavascript("window.importSavingsBackup(${JSONObject.quote(backup).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")})", null)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        web.removeJavascriptInterface("SavingsApp")
        web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val MAX_BYTES = 512 * 1024
    }
}

class SavingsFiles : ViewModel() {
    var pendingExport: String? = null
    var pendingImport: String? = null
}
