package com.gininda.tonemaster

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.ExecutorService

@Composable
fun NativeCloudPage(context: Context, executor: ExecutorService, onStatus: (String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<NativeCloudSession?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Connect your ToneMaster account. Audio playback works offline.") }
    var accountSummary by remember { mutableStateOf("") }
    var deviceSummary by remember { mutableStateOf("") }
    var catalogueSummary by remember { mutableStateOf("") }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    LaunchedEffect(Unit) {
        busy = true
        executor.execute {
            val restored = NativeCloudClient.restoreSession(context)
            mainHandler.post {
                session = restored
                busy = false
                message = if (restored == null) "Sign in or create an account. Your keyboard stays available offline."
                    else "Signed in as " + restored.email
            }
        }
    }

    fun runCloud(action: () -> NativeCloudResult, onSuccess: (NativeCloudResult) -> Unit) {
        if (busy) return
        busy = true
        message = "Contacting ToneMaster cloud…"
        executor.execute {
            val result = action()
            mainHandler.post {
                busy = false
                if (result.ok) onSuccess(result) else {
                    message = result.message
                    onStatus(result.message)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF080D18)).verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("TONEMASTER ACCOUNT", color = Color.White, fontSize = 18.sp)
        Text("ONLINE ACCOUNT AND LICENCE SYNC", color = Color(0xFFFFA04D), fontSize = 9.sp)
        Text(message, color = Color(0xFFB8C5D8), fontSize = 11.sp)
        if (!NativeCloudClient.isConfigured()) {
            Text("Cloud services are not configured in this APK. Local keyboard and installed sounds remain available.",
                color = Color(0xFFFFC17D), fontSize = 11.sp)
        } else if (session == null) {
            OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email address") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && email.contains("@") && password.isNotBlank(), onClick = {
                    runCloud({ NativeCloudClient.signIn(context, email, password) }) {
                        session = NativeCloudSessionStore.load(context)
                        password = ""
                        message = "Signed in. Your ToneMaster account is connected."
                        onStatus("ACCOUNT SIGNED IN")
                    }
                }) { Text("SIGN IN") }
                OutlinedButton(enabled = !busy && email.contains("@") && password.length >= 8, onClick = {
                    runCloud({ NativeCloudClient.signUp(context, email, password) }) {
                        val saved = NativeCloudSessionStore.load(context)
                        session = saved
                        password = ""
                        message = if (saved == null) "Account created. Check your email to confirm, then sign in."
                            else "Account created and signed in."
                        onStatus("ACCOUNT REGISTRATION REQUEST SENT")
                    }
                }) { Text("REGISTER") }
            }
        } else {
            Text("SIGNED IN", color = Color(0xFF65D6A5), fontSize = 11.sp)
            Text(session?.email.orEmpty(), color = Color.White, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    runCloud({ NativeCloudClient.syncDevice(context) }) { result ->
                        val data = result.data ?: org.json.JSONObject()
                        deviceSummary = "Device: " + NativeLicenceManager.deviceId(context) +
                            "\nLicence: " + data.optString("licenseStatus", "unknown")
                        message = "Device sync completed."
                        onStatus("DEVICE SYNC COMPLETE")
                    }
                }) { Text("SYNC DEVICE") }
                OutlinedButton(enabled = !busy, onClick = {
                    runCloud({ NativeCloudClient.customerAccount(context) }) { result ->
                        accountSummary = result.data?.toString(2) ?: "Account loaded."
                        message = "Account details refreshed."
                    }
                }) { Text("REFRESH ACCOUNT") }
            }
            OutlinedButton(enabled = !busy, onClick = {
                runCloud({ NativeCloudClient.catalogue(context) }) { result ->
                    catalogueSummary = result.data?.toString(2) ?: "Catalogue loaded."
                    message = "Published catalogue refreshed."
                }
            }) { Text("BROWSE PUBLISHED PACKS") }
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                executor.execute {
                    NativeCloudClient.signOut(context)
                    mainHandler.post {
                        session = null
                        accountSummary = ""
                        deviceSummary = ""
                        catalogueSummary = ""
                        busy = false
                        message = "Signed out. Offline performance is still available."
                        onStatus("ACCOUNT SIGNED OUT")
                    }
                }
            }) { Text("SIGN OUT") }
            if (deviceSummary.isNotBlank()) Text(deviceSummary, color = Color(0xFF8DE8D1), fontSize = 11.sp)
            if (accountSummary.isNotBlank()) Text(accountSummary, color = Color(0xFFB8C5D8), fontSize = 9.sp)
            if (catalogueSummary.isNotBlank()) Text(catalogueSummary, color = Color(0xFFB8C5D8), fontSize = 9.sp)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Cloud login, purchases and downloads never block the local audio engine.", color = Color(0xFF8796AC), fontSize = 10.sp)
    }
}
