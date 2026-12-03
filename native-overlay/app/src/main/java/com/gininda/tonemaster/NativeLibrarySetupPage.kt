package com.gininda.tonemaster

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gininda.tonemaster.audio.NativeEngine
import java.io.File
import java.util.concurrent.ExecutorService

@Composable
fun NativeLibrarySetupPage(
    context: Context,
    executor: ExecutorService,
    onReady: () -> Unit,
    onAccount: () -> Unit
) {
    var progress by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("Your tones and beats are installed once and kept in private app storage.") }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(NativeLibraryInstaller.isInstalled(context)) }
    val handler = remember { Handler(Looper.getMainLooper()) }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF080D18)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("TONEMASTER LIBRARY SETUP", color = Color.White, fontSize = 19.sp)
        Text("ONE-TIME DOWNLOAD • OFFLINE AFTER SETUP", color = Color(0xFFFFA04D), fontSize = 10.sp)
        Text(message, color = Color(0xFFB8C5D8), fontSize = 12.sp)
        if (busy) {
            LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
            Text("$progress%", color = Color(0xFF65D6A5), fontSize = 12.sp)
        }
        if (ready) {
            Text("SOUNDS INSTALLED ON THIS DEVICE", color = Color(0xFF65D6A5), fontSize = 13.sp)
            Button(onClick = onReady) { Text("OPEN TONEMASTER") }
        } else {
            Button(enabled = !busy, onClick = {
                val session = TmSession.get(context)
                val token = session?.optString("access_token").orEmpty()
                if (token.isBlank()) {
                    message = "Sign in to your ToneMaster account first."
                    onAccount()
                } else {
                    busy = true
                    progress = 1
                    message = "Checking your account and registering this device…"
                    val device = NativeLicenceManager.deviceId(context)
                    executor.execute {
                        val sync = TmApi.sync(device, token)
                        if (!sync.ok) {
                            handler.post { busy = false; message = "Internet is needed for the first setup. ${sync.error}" }
                        } else {
                            val activation = sync.json.optString("activationCode")
                            if (activation.isNotBlank()) NativeLicenceManager.activate(context, activation)
                            val result = NativeLibraryInstaller.install(context, token, device) { p ->
                                handler.post { progress = p.percent; message = p.message }
                            }
                            handler.post {
                                busy = false
                                ready = result.ok
                                message = result.message
                                if (result.ok) {
                                    NativePackImporter.loadInstalled(context)
                                    val beats = File(context.filesDir, "beats")
                                    (0 until 20).forEach { i ->
                                        val wav = File(beats, "pad_${(i + 1).toString().padStart(2, '0')}.wav")
                                        if (wav.isFile) NativeEngine.loadPad(i, wav.absolutePath)
                                    }
                                    val loop = File(beats, "main_loop.wav")
                                    if (loop.isFile) NativeEngine.loadLoop(loop.absolutePath)
                                }
                            }
                        }
                    }
                }
            }) { Text(if (busy) "INSTALLING…" else "DOWNLOAD TONES AND BEATS") }
            OutlinedButton(enabled = !busy, onClick = onAccount) { Text("SIGN IN / REGISTER") }
            Text("The first download requires internet and enough free storage. Once verified, ToneMaster can open offline without downloading the packs again.", color = Color(0xFF9AA9BE), fontSize = 10.sp)
        }
    }
}
