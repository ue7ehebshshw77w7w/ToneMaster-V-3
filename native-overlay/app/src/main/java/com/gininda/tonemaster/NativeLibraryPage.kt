package com.gininda.tonemaster

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NativeLibraryPage(context: Context, onStatus: (String) -> Unit) {
    var packs by remember { mutableStateOf(NativePackImporter.installedPacks(context)) }
    var beatFolders by remember { mutableStateOf(NativeBeatImporter.installedFolders(context)) }
    Column(Modifier.fillMaxSize().background(Color(0xFF070A10)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("SAMPLE LIBRARY", color = Color.White, fontSize = 17.sp)
                Text("INSTALLED OFFLINE INSTRUMENT PACKS", color = Color(0xFF59C9FF), fontSize = 9.sp)
            }
            OutlinedButton(onClick = { packs = NativePackImporter.installedPacks(context); beatFolders = NativeBeatImporter.installedFolders(context) }) { Text("REFRESH") }
        }
        if (packs.isEmpty()) {
            Text("No instrument packs installed yet. Import a WAV or ZIP pack from the Mixer page.", color = Color(0xFF9AA9BE), fontSize = 11.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(packs, key = { it.id }) { pack ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121D2B))) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(pack.name, color = Color.White, fontSize = 12.sp)
                                Text("${pack.sampleCount} WAV samples • ${pack.sizeBytes / (1024 * 1024)} MB", color = Color(0xFF9AA9BE), fontSize = 9.sp)
                            }
                            TextButton(onClick = {
                                val removed = NativePackImporter.deletePack(context, pack.id)
                                packs = NativePackImporter.installedPacks(context)
                                onStatus(if (removed) "PACK REMOVED. RESTART APP TO RELEASE LOADED SAMPLES." else "COULD NOT REMOVE PACK")
                            }) { Text("REMOVE", color = Color(0xFFFF8A80), fontSize = 9.sp) }
                        }
                    }
                }
            }
        }
        Text("BEAT PACKS", color = Color.White, fontSize = 13.sp)
        if (beatFolders.isEmpty()) {
            Text("No numbered loop folders installed.", color = Color(0xFF9AA9BE), fontSize = 10.sp)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(beatFolders, key = { it.id }) { folder ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121D2B))) {
                        Row(Modifier.fillMaxWidth().padding(9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(folder.id, color = Color.White, fontSize = 11.sp)
                                Text("${folder.loopCount} loops • ${folder.sizeBytes / (1024 * 1024)} MB", color = Color(0xFF9AA9BE), fontSize = 9.sp)
                            }
                            TextButton(onClick = {
                                val removed = NativeBeatImporter.deleteFolder(context, folder.id)
                                beatFolders = NativeBeatImporter.installedFolders(context)
                                onStatus(if (removed) "BEAT PACK REMOVED" else "COULD NOT REMOVE BEAT PACK")
                            }) { Text("REMOVE", color = Color(0xFFFF8A80), fontSize = 9.sp) }
                        }
                    }
                }
            }
        }
    }
}
