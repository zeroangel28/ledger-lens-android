package io.ledgerlens.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.ledgerlens.app.ui.*

class MainActivity: ComponentActivity() {
    private val model: PortfolioViewModel by viewModels()
    private val blePermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.all { it }) model.scanBle()
        else model.reportMessage(Strings(model.state.value.preferences.language)["permission"])
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val devices by model.devices.collectAsStateWithLifecycle()
            val connection by model.connection.collectAsStateWithLifecycle()
            LensTheme(state.preferences.theme) {
                LensApp(state, devices, connection, model::refresh, model::connectUsb, {
                    val permissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                    if (permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) model.scanBle() else blePermissions.launch(permissions)
                }, model::connectBle, model::disconnect, model::importAccount, model::updatePreferences, model::toggleHidden, model::removeAccount, model::dismissMessage)
            }
        }
    }
}
