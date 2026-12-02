package com.gininda.tonemaster

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NativeLibraryPage(context: Context, onStatus: (String) -> Unit) {
    var packs by remember { mutableStateOf(NativePackImporter.installedPacks(context)) }
    var beatBanks by remember { mutableStateOf(NativeBeatImporter.installedFolders(context)) }
    fun refresh() {
        packs = NativePackImporter.installedPacks(context)
        beatBanks = NativeBeatImporter.installedFolders(context)
    }
    val toneSamples = packs.sumOf { it.sampleCount }
    val beatLoops = beatBanks.sumOf { it.loopCount }
    val toneBytes = packs.sumOf { it.sizeBytes }
    val beatBytes = beatBanks.sumOf { it.sizeBytes }

    Column(Modifier.fillMaxSize().background(Color(0xFF070A10)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("SOUND LIBRARY", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
                Text("YOUR INSTALLED OFFLINE BANKS", color = Color(0xFF59C9FF), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            OutlinedButton(onClick = { refresh() }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("REFRESH", fontSize = 9.sp)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            SummaryTile("TONE BANKS", packs.size.toString(), toneSamples.toString() + " samples", Modifier.weight(1f))
            SummaryTile("BEAT BANKS", beatBanks.size.toString(), beatLoops.toString() + " loops", Modifier.weight(1f))
            SummaryTile("STORAGE", sizeLabel(toneBytes + beatBytes), "installed audio", Modifier.weight(1f))
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            item {
                LibrarySectionTitle("INSTRUMENT BANKS", "Pitched sounds for Main, Bass and Lead layers")
            }
            if (packs.isEmpty()) {
                item { EmptyLibraryCard("NO INSTRUMENT BANKS YET", "Purchased instrument packs will appear here after secure library installation.") }
            } else {
                items(packs, key = { "tone_" + it.id }) { pack ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111C2A)),
                        shape = RoundedCornerShape(13.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF263A50))) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(color = Color(0xFF123B58), shape = RoundedCornerShape(9.dp)) {
                                Text("TM", color = Color(0xFF72D7FF), fontSize = 10.sp, fontWeight = FontWeight.Black,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(pack.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(pack.sampleCount.toString() + " samples  ·  " + sizeLabel(pack.sizeBytes),
                                    color = Color(0xFF91A5BC), fontSize = 8.sp)
                            }
                            TextButton(onClick = {
                                val removed = NativePackImporter.deletePack(context, pack.id)
                                refresh()
                                onStatus(if (removed) "INSTRUMENT BANK REMOVED · RESTART AUDIO ENGINE TO RELEASE ITS SAMPLES" else "COULD NOT REMOVE INSTRUMENT BANK")
                            }) { Text("REMOVE", color = Color(0xFFFF9292), fontSize = 8.sp) }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(3.dp)); LibrarySectionTitle("BEAT BANKS", "Named loop collections with missing slots kept empty") }
            if (beatBanks.isEmpty()) {
                item { EmptyLibraryCard("NO BEAT BANKS YET", "Your published beat packs appear here after secure library installation.") }
            } else {
                items(beatBanks, key = { "beat_" + it.id }) { bank ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111C2A)),
                        shape = RoundedCornerShape(13.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF263A50))) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(color = Color(0xFF123D43), shape = RoundedCornerShape(9.dp)) {
                                Text("♫", color = Color(0xFF8DE8D1), fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(bank.id.replace('_', ' '), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(bank.loopCount.toString() + " loops" + (bank.bpm?.let { "  ·  " + it + " BPM" } ?: "") + "  ·  " + sizeLabel(bank.sizeBytes),
                                    color = Color(0xFF91A5BC), fontSize = 8.sp)
                            }
                            TextButton(onClick = {
                                val removed = NativeBeatImporter.deleteFolder(context, bank.id)
                                refresh()
                                onStatus(if (removed) "BEAT BANK REMOVED" else "COULD NOT REMOVE BEAT BANK")
                            }) { Text("REMOVE", color = Color(0xFFFF9292), fontSize = 8.sp) }
                        }
                    }
                }
            }
            item {
                Text("BANKS ARE DELIVERED THROUGH THE GININDA MUSIC LIBRARY. THE MAIN APP DOES NOT IMPORT FILES FROM YOUR PHONE.",
                    color = Color(0xFF657A92), fontSize = 8.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun SummaryTile(title: String, value: String, detail: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = Color(0xFF101A28), shape = RoundedCornerShape(11.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF263A50))) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color(0xFF8DA4BD), fontSize = 7.sp, fontWeight = FontWeight.Bold)
            Text(value, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
            Text(detail, color = Color(0xFF59C9FF), fontSize = 7.sp)
        }
    }
}

@Composable
private fun LibrarySectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 4.dp, bottom = 1.dp)) {
        Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp)
        Text(subtitle, color = Color(0xFF8195AC), fontSize = 8.sp)
    }
}

@Composable
private fun EmptyLibraryCard(title: String, description: String) {
    Surface(color = Color(0xFF0E1724), shape = RoundedCornerShape(11.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF243348)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color(0xFF59C9FF), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(description, color = Color(0xFF91A5BC), fontSize = 8.sp)
        }
    }
}

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> bytes.toString() + " B"
}
