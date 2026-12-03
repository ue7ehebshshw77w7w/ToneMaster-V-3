package com.gininda.tonemaster

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NativeLicencePage(context: Context, onStatus: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(NativeLicenceManager.current(context)) }
    val deviceId = remember { NativeLicenceManager.deviceId(context) }
    Column(Modifier.fillMaxSize().background(Color(0xFF080D18)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("TONEMASTER LICENCE", color = Color.White, fontSize = 18.sp)
        Text(if (state.active) "ACTIVATED" else "NOT ACTIVATED", color = if (state.active) Color(0xFF65D6A5) else Color(0xFFFFA04D), fontSize = 12.sp)
        Text(state.message, color = Color(0xFFB8C5D8), fontSize = 11.sp)
        if (state.active) Text("LICENCE TIER: ${state.tier.uppercase()}", color = Color(0xFFFFA04D), fontSize = 12.sp)
        Text("DEVICE ID", color = Color(0xFFFFA04D), fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(deviceId, color = Color.White, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ToneMaster Device ID", deviceId))
                onStatus("DEVICE ID COPIED")
            }) { Text("COPY") }
        }
        OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Paste TM1 licence code") },
            modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                state = NativeLicenceManager.activate(context, code)
                onStatus(state.message)
            }) { Text("ACTIVATE") }
            OutlinedButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ToneMaster licence request", NativeLicenceManager.requestText(context)))
                onStatus("LICENCE REQUEST COPIED")
            }) { Text("COPY REQUEST") }
            if (state.active) TextButton(onClick = {
                NativeLicenceManager.deactivate(context)
                state = NativeLicenceManager.current(context)
                onStatus("LICENCE DEACTIVATED")
            }) { Text("DEACTIVATE") }
        }
        Text("Standard lifetime licence: R400  •  Pro lifetime licence: R600. Licences are tied to this device ID.", color = Color(0xFF9AA9BE), fontSize = 10.sp)
    }
}
