package com.gininda.tonemaster

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gininda.tonemaster.audio.NativeEngine
import com.gininda.tonemaster.midi.AndroidMidiInput
import com.gininda.tonemaster.ui.theme.TM
import com.gininda.tonemaster.ui.theme.ToneMasterTheme

class MainActivity : ComponentActivity() {
    private var midiInput: AndroidMidiInput? = null
    override fun onStart() { super.onStart(); midiInput = AndroidMidiInput(this).also { it.start() } }
    override fun onStop() { midiInput?.close(); midiInput = null; super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeEngine.start()
        val installedSamples = E500SampleInstaller.loadInstalled(this)
        setContent {
            ToneMasterTheme {
                var sampleStatus by remember { mutableStateOf(if (installedSamples > 0) "$installedSamples SAMPLES READY • OFFLINE" else "NOT INSTALLED") }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        sampleStatus = "IMPORTING E500..."
                        Thread {
                            val count = try { E500SampleInstaller.install(this@MainActivity, uri) } catch (_: Exception) { 0 }
                            runOnUiThread { sampleStatus = if (count > 0) "$count SAMPLES READY • OFFLINE" else "IMPORT FAILED — CHECK ZIP" }
                        }.start()
                    }
                }
                Column(
                    Modifier.fillMaxSize().background(TM.Bg).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("TONE", color = TM.Text, fontSize = 30.sp, fontWeight = FontWeight.Black)
                        Text("MASTER", color = TM.Orange, fontSize = 30.sp, fontWeight = FontWeight.Black)
                        Spacer(Modifier.weight(1f))
                        Text("V3  •  NATIVE PLAY TEST", color = TM.Muted, fontSize = 12.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusPanel("ENGINE", if (NativeEngine.loaded) "OBOE READY" else "ENGINE ERROR")
                        StatusPanel("SOUND", sampleStatus)
                        StatusPanel("MODE", "USB MIDI + TOUCH")
                    }
                    Button(onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) {
                        Text("IMPORT E500 FRETLESS ZIP")
                    }
                    Text("Select the original E500 sample ZIP once. Samples are copied into app storage for offline playback.",
                        color = TM.Muted, fontSize = 11.sp)
                    Text("PLAYABLE KEYBOARD  ·  TWO OCTAVES", color = TM.Orange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    PianoKeyboard(Modifier.fillMaxWidth().weight(1f))
                    Text("Oboe low-latency audio • Android USB MIDI • E500 WAV sample playback",
                        color = TM.Muted, fontSize = 11.sp)
                }
            }
        }
    }
    override fun onDestroy() { NativeEngine.stop(); super.onDestroy() }
}

@Composable
private fun RowScope.StatusPanel(title: String, value: String) {
    Column(Modifier.weight(1f).background(TM.Panel, RoundedCornerShape(8.dp)).padding(10.dp)) {
        Text(title, color = TM.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(value, color = TM.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PianoKeyboard(modifier: Modifier = Modifier) {
    val whiteSemitones = listOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23)
    val whiteNotes = whiteSemitones.map { 60 + it }
    val blackOffsets = listOf(0.68f, 1.68f, 3.68f, 4.68f, 5.68f, 7.68f, 8.68f, 10.68f, 11.68f, 12.68f)
    val blackNotes = listOf(61, 63, 66, 68, 70, 73, 75, 78, 80, 82)
    BoxWithConstraints(modifier) {
        val whiteWidth = maxWidth / 14
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            whiteNotes.forEach { note -> PianoKey(note, false, Modifier.weight(1f)) }
        }
        blackOffsets.forEachIndexed { index, offset ->
            PianoKey(blackNotes[index], true, Modifier.offset(x = whiteWidth * offset).width(whiteWidth * 0.62f).fillMaxHeight(0.62f))
        }
    }
}

@Composable
private fun PianoKey(note: Int, black: Boolean, modifier: Modifier = Modifier) {
    val keyColor = if (black) TM.BlackKey else TM.WhiteKey
    Box(
        modifier.background(keyColor, RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
            .border(1.dp, if (black) Color(0xFF35415A) else Color(0xFFBBC4D4), RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
            .pointerInput(note) {
                detectTapGestures(onPress = {
                    NativeEngine.noteOn(note, 105)
                    tryAwaitRelease()
                    NativeEngine.noteOff(note)
                })
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        if (!black) Text(noteName(note), color = Color(0xFF26334B), fontSize = 9.sp, modifier = Modifier.padding(bottom = 7.dp))
    }
}
private fun noteName(note: Int): String {
    val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    return names[note % 12] + (note / 12 - 1)
}
