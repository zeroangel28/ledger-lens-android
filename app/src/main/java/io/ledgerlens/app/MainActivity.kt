package io.ledgerlens.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.content.pm.PackageManager
import android.content.Intent
import android.provider.Settings
import android.net.Uri
import android.content.ActivityNotFoundException
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.ledgerlens.app.ui.*
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.ledgerlens.app.model.recipientFromQr

class MainActivity: ComponentActivity() {
    private val model: PortfolioViewModel by viewModels()
    private var afterNotificationPermission: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = afterNotificationPermission; afterNotificationPermission = null
        if (granted) action?.invoke() else model.reportMessage(Strings(model.state.value.preferences.language)["alertBlocked"])
    }
    private fun withNotifications(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            afterNotificationPermission = action; notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else action()
    }
    private val qrScanner = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { raw ->
            val form = model.transfer.value
            val asset = model.state.value.assets.find { it.id == form.assetId }
            if (asset != null) try { model.editTransfer(recipientFromQr(asset.chain, raw), form.amount, form.maximum) }
            catch (e: Exception) { model.reportMessage(e.message ?: "Invalid QR code") }
        }
    }
    private val blePermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.all { it }) model.scanBle()
        else model.reportMessage(Strings(model.state.value.preferences.language)["permission"])
    }
    private val keyguard get() = getSystemService(KeyguardManager::class.java)
    private var authenticating = false
    private var promptOnResume = false
    private val credential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> authenticating = false; if (result.resultCode == RESULT_OK) model.unlock() }
    /** Fingerprint or face, with the phone PIN as fallback. Nothing is stored; Android performs the check. */
    private fun authenticate() {
        if (authenticating || !model.locked.value) return
        val s = Strings(model.state.value.preferences.language)
        if (Build.VERSION.SDK_INT >= 30) {
            authenticating = true
            BiometricPrompt.Builder(this).setTitle(s["lockTitle"]).setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
                .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { authenticating = false; model.unlock() }
                    override fun onAuthenticationError(code: Int, message: CharSequence?) { authenticating = false }
                })
        } else {
            @Suppress("DEPRECATION") val intent = keyguard.createConfirmDeviceCredentialIntent(s["lockTitle"], null)
            if (intent == null) model.unlock() else { authenticating = true; credential.launch(intent) }
        }
    }
    override fun onStart() { super.onStart(); promptOnResume = !authenticating; model.appVisible(SystemClock.elapsedRealtime(), keyguard.isDeviceSecure); model.setForeground(true) }
    override fun onStop() { if (!isChangingConfigurations) model.appHidden(SystemClock.elapsedRealtime()); model.setForeground(false); super.onStop() }
    override fun onResume() { super.onResume(); model.refreshBackgroundHealth(); if (promptOnResume) { promptOnResume = false; authenticate() } }
    private fun openBackgroundSettings(batteryList: Boolean) {
        val intent = if (batteryList) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        try { startActivity(intent) } catch (_: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val devices by model.devices.collectAsStateWithLifecycle()
            val connection by model.connection.collectAsStateWithLifecycle()
            val transfer by model.transfer.collectAsStateWithLifecycle()
            val priceAlerts by model.priceAlerts.collectAsStateWithLifecycle()
            val history by model.history.collectAsStateWithLifecycle()
            val records by model.records.collectAsStateWithLifecycle()
            val backgroundHealth by model.backgroundHealth.collectAsStateWithLifecycle()
            val locked by model.locked.collectAsStateWithLifecycle()
            val wizard by model.wizard.collectAsStateWithLifecycle()
            val sources by model.sources.collectAsStateWithLifecycle()
            val saved = rememberSaveableStateHolder()
            if (Build.VERSION.SDK_INT >= 33) LaunchedEffect(state.preferences.appLock) { setRecentsScreenshotEnabled(!state.preferences.appLock) }
            LensTheme(state.preferences.theme) {
                if (locked) {
                    LockScreen(Strings(state.preferences.language), ::authenticate)
                } else saved.SaveableStateProvider("app") {
                LensApp(state, devices, connection, model::refresh, model::connectUsb, {
                    val permissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                    if (permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) model.scanBle() else blePermissions.launch(permissions)
                }, model::connectBle, model::disconnect, model::updatePreferences, model::toggleHidden, model::removeAccount, model::dismissMessage, onPrices = model::refreshPrices,
                    transfer = transfer, onSend = model::openTransfer, onTransferEdit = model::editTransfer, onTransferClose = model::closeTransfer,
                    onTransferScan = { qrScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(Strings(state.preferences.language)["scanQr"]).setBeepEnabled(false).setOrientationLocked(false)) },
                    onPrepare = model::prepareTransfer, onConfirm = model::confirmTransfer, onVerify = model::verifyAddress, onStatus = model::refreshTransfers, onGenerateReceive = model::generateReceiveAddress,
                    priceAlerts = priceAlerts, onPriceAlerts = { settings -> if (settings.enabled) withNotifications { model.updatePriceAlerts(settings) } else model.updatePriceAlerts(settings) },
                    onTestNotification = { withNotifications(model::testPriceNotification) }, onNotificationSettings = { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) },
                    history = history, onHistory = model::refreshHistory, backgroundHealth = backgroundHealth,
                    onBatterySettings = { openBackgroundSettings(false) }, onBatteryOptimizationSettings = { openBackgroundSettings(true) },
                    onBackgroundTest = { withNotifications(model::scheduleBackgroundTest) },
                    onMarketOpened = model::openMarket, wizard = wizard, sources = sources,
                    features = FeatureActions(model::openWizard, model::closeWizard, model::toggleWizardChain, model::startWizard, model::readWizardChain, model::skipWizardChain, model::watchAddress, model::renameAccount, model::checkSources, model::refreshReceipts, model::unlockTransfer, model::saveContact, model::renameContact, model::deleteContact, model::deleteRecords), records = records)
                }
            }
        }
    }
}
