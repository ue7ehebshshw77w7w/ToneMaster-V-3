package com.gininda.tonemaster

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Named offline loop-bank selector. It loads only the loop the performer selects. */
@Composable
fun NativeBeatBankPanel(context: Context, onBpmChange: (Int) -> Unit, onLoadLoop: (File) -> Unit) {
    var banks by remember { mutableStateOf(NativeBeatImporter.installedFolders(context)) }
    var selectedBankId by remember { mutableStateOf(banks.firstOrNull()?.id.orEmpty()) }
    var menuExpanded by remember { mutableStateOf(false) }
    var selectedLoop by remember { mutableIntStateOf(0) }
    val loops = remember(selectedBankId, banks) { NativeBeatImporter.installedLoops(context, selectedBankId) }
    val filesByNumber = remember(loops) { loops.mapNotNull { file -> NativeBeatImporter.loopNumber(file.name)?.let { it to file } }.toMap() }
    val selectedBank = banks.firstOrNull { it.id == selectedBankId }
    LaunchedEffect(selectedBankId, banks) { selectedBank?.bpm?.let(onBpmChange) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("BEAT BANKS", color = Color.White, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text("Choose a named bank and load one loop at a time", color = Color(0xFF8EA3BA), fontSize = 8.sp)
            }
            TextButton(onClick = {
                banks = NativeBeatImporter.installedFolders(context)
                if (banks.none { it.id == selectedBankId }) selectedBankId = banks.firstOrNull()?.id.orEmpty()
            }) { Text("REFRESH", color = Color(0xFF59C9FF), fontSize = 9.sp) }
        }

        if (banks.isEmpty()) {
            Surface(color = Color(0xFF101A28), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text("NO BEAT BANKS INSTALLED · PUBLISH A BEAT PACK TO YOUR PRIVATE LIBRARY",
                    color = Color(0xFF9AAEC2), fontSize = 8.sp, modifier = Modifier.padding(10.dp))
            }
        } else {
            Box {
                OutlinedButton(onClick = { menuExpanded = true }, modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp), shape = RoundedCornerShape(10.dp)) {
                    Text(selectedBank?.id?.replace('_', ' ') ?: "SELECT BANK", color = Color.White, fontSize = 9.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Text(selectedBank?.bpm?.let { it.toString() + " BPM" } ?: "BPM —", color = Color(0xFF59C9FF), fontSize = 9.sp)
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, modifier = Modifier.heightIn(max = 260.dp)) {
                    banks.forEach { bank ->
                        DropdownMenuItem(text = { Text(bank.id.replace('_', ' '), color = Color.White, fontSize = 10.sp) },
                            onClick = { selectedBankId = bank.id; selectedLoop = 0; bank.bpm?.let(onBpmChange); menuExpanded = false })
                    }
                }
            }

            Text("LOOP SELECT", color = Color(0xFF8EA3BA), fontSize = 8.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            (1..15).chunked(5).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { number ->
                        val file = filesByNumber[number]
                        val available = file != null
                        val selected = selectedLoop == number
                        Surface(modifier = Modifier.weight(1f).height(37.dp),
                            shape = RoundedCornerShape(9.dp),
                            color = when { selected -> Color(0xFF126A9A); available -> Color(0xFF173449); else -> Color(0xFF101722) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, when { selected -> Color(0xFF59C9FF); available -> Color(0xFF28516D); else -> Color(0xFF202A38) }),
                            onClick = { if (file != null) { selectedLoop = number; onLoadLoop(file) } },
                            enabled = available) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(if (available) number.toString() else "—",
                                    color = when { selected -> Color.White; available -> Color(0xFFB6DDF4); else -> Color(0xFF536174) },
                                    fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            Text(loops.size.toString() + " LOOPS AVAILABLE  ·  " + (selectedBank?.bpm?.let { it.toString() + " BPM" } ?: "TEMPO NOT TAGGED"),
                color = Color(0xFF8DE8D1), fontSize = 8.sp)
        }
    }
}
