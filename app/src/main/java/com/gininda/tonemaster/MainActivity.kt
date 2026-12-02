package com.gininda.tonemaster

import android.media.MediaPlayer
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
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
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    private var midiInput: AndroidMidiInput? = null
    private var loopPlayer: MediaPlayer? = null
    private var padSoundPool: SoundPool? = null

    override fun onStart() {
        super.onStart()
        midiInput = AndroidMidiInput(this).also { it.start() }
    }

    override fun onStop() {
        midiInput?.close()
        midiInput = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeEngine.start()
        padSoundPool = SoundPool.Builder().setMaxStreams(20).setAudioAttributes(AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
        val initialSamples = E500SampleInstaller.loadInstalled(this)
        setContent {
            ToneMasterTheme {
                var page by remember { mutableStateOf("KEYS") }
                var sampleStatus by remember { mutableStateOf(if (initialSamples > 0) initialSamples.toString() + " SAMPLES READY • OFFLINE" else "NO PACK LOADED") }
                var loopStatus by remember { mutableStateOf("No loop imported") }
                var loopReady by remember { mutableStateOf(false) }
                var loopPlaying by remember { mutableStateOf(false) }
                val padFiles = remember { mutableStateListOf<File>() }
                val padSoundIds = remember { mutableStateListOf<Int>() }
                val loopLibrary = remember { mutableStateListOf<File>() }
                var bpm by remember { mutableFloatStateOf(120f) }
                var octave by remember { mutableIntStateOf(0) }
                var master by remember { mutableFloatStateOf(85f) }
                var sustain by remember { mutableStateOf(false) }
                var keyboardMode by remember { mutableStateOf("SINGLE") }
                var modWheel by remember { mutableFloatStateOf(0f) }
                var pitchBend by remember { mutableFloatStateOf(0f) }
                var effects by remember { mutableStateOf(setOf("VIBRATO")) }
                var vib by remember { mutableFloatStateOf(25f) }
                var trem by remember { mutableFloatStateOf(0f) }
                var chorus by remember { mutableFloatStateOf(20f) }
                var reverb by remember { mutableFloatStateOf(18f) }
                var delay by remember { mutableFloatStateOf(0f) }

                val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                    if (uris.isNotEmpty()) {
                        sampleStatus = "IMPORTING " + uris.size + " PACK(S)..."
                        Thread {
                            var total = 0
                            uris.forEach { uri -> total += try { E500SampleInstaller.install(this@MainActivity, uri) } catch (_: Exception) { 0 } }
                            runOnUiThread { sampleStatus = if (total > 0) total.toString() + " SAMPLES LOADED • " + uris.size + " PACK(S)" else "IMPORT FAILED — CHECK ZIP" }
                        }.start()
                    }
                }
                val loopPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                    if (uris.isNotEmpty()) {
                        loopReady = false
                        loopPlaying = false
                        loopStatus = "IMPORTING LOOPS..."
                        Thread {
                            val imported = uris.mapNotNull { uri -> try { copyLoop(uri) } catch (_: Exception) { null } }
                            runOnUiThread {
                                loopLibrary.addAll(imported)
                                val file = imported.firstOrNull()
                                if (file == null) loopStatus = "IMPORT FAILED"
                                else prepareLoop(file, { loopReady = true; loopPlaying = false; loopStatus = file.name + " • " + loopLibrary.size + " LOOPS IN LIBRARY" }, { loopReady = false; loopStatus = "UNSUPPORTED AUDIO FILE" })
                            }
                        }.start()
                    }
                }
                val padPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                    val availableSlots = (20 - padFiles.size).coerceAtLeast(0)
                    val selectedUris = uris.take(availableSlots)
                    if (selectedUris.isNotEmpty()) {
                        Thread {
                            val imported = selectedUris.mapNotNull { uri -> try { copyPadSample(uri) } catch (_: Exception) { null } }
                            runOnUiThread {
                                imported.forEach { file ->
                                    val soundId = padSoundPool?.load(file.absolutePath, 1) ?: 0
                                    if (soundId != 0) { padFiles.add(file); padSoundIds.add(soundId) }
                                }
                            }
                        }.start()
                    }
                }


                Column(Modifier.fillMaxSize().background(TM.Bg)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("TONE", color = TM.Text, fontSize = 25.sp, fontWeight = FontWeight.Black)
                        Text("MASTER", color = TM.Orange, fontSize = 25.sp, fontWeight = FontWeight.Black)
                        Spacer(Modifier.weight(1f))
                        Column(horizontalAlignment = Alignment.End) {
                            Text("V3 WORKSTATION", color = TM.Orange, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(if (NativeEngine.loaded) "NATIVE ENGINE READY" else "ENGINE OFFLINE", color = TM.Muted, fontSize = 9.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).background(TM.Panel, RoundedCornerShape(14.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("KEYS", "BEATS", "SOUNDS", "STUDIO").forEach { tab ->
                            Box(Modifier.weight(1f).background(if (page == tab) TM.Orange else Color.Transparent, RoundedCornerShape(9.dp)).clickable { page = tab }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                                Text(tab, color = if (page == tab) TM.Bg else TM.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    when (page) {
                        "KEYS" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TitleBlock("PERFORMANCE KEYBOARD", "NATIVE LOW-LATENCY AUDIO • ANDROID MIDI")
                            Column(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(15.dp)).padding(14.dp)) {
                                Text("CURRENT INSTRUMENT", color = TM.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Text("E500 FRETLESS", color = TM.Text, fontSize = 24.sp, fontWeight = FontWeight.Black)
                                Text(sampleStatus, color = TM.Orange, fontSize = 10.sp)
                                Button(onClick = { zipPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("IMPORT INSTRUMENT ZIP") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                ControlBox("OCT −", "−") { octave = (octave - 1).coerceAtLeast(-2) }
                                ControlBox("OCTAVE", octave.toString()) {}
                                ControlBox("OCT +", "+") { octave = (octave + 1).coerceAtMost(2) }
                                ControlBox("SUSTAIN", if (sustain) "ON" else "OFF", sustain) { sustain = !sustain }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf("SINGLE", "SPLIT", "DUAL", "LAYERS").forEach { mode ->
                                    ControlBox(mode, if (keyboardMode == mode) "ON" else "OFF", keyboardMode == mode) { keyboardMode = mode }
                                }
                            }
                            Column(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(12.dp)).padding(12.dp)) {
                                Text("MODULATION WHEEL  " + modWheel.toInt(), color = TM.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Slider(value = modWheel, onValueChange = { modWheel = it; NativeEngine.setPerformanceControls(pitchBend / 50f, modWheel / 127f) }, valueRange = 0f..127f)
                                Text("PITCH BEND  " + pitchBend.toInt(), color = TM.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Slider(value = pitchBend, onValueChange = { pitchBend = it; NativeEngine.setPerformanceControls(pitchBend / 50f, modWheel / 127f) }, valueRange = -100f..100f)
                            }
                            Column(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("MASTER VOLUME  " + master.toInt() + "%", color = TM.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Button(onClick = { master = (master - 5f).coerceAtLeast(0f); NativeEngine.setModulation(if ("VIBRATO" in effects) 1f else 0f, if ("TREMOLO" in effects) 1f else 0f, master / 100f) }, modifier = Modifier.weight(1f)) { Text("−  VOLUME") }
                                    Button(onClick = { master = (master + 5f).coerceAtMost(100f); NativeEngine.setModulation(if ("VIBRATO" in effects) 1f else 0f, if ("TREMOLO" in effects) 1f else 0f, master / 100f) }, modifier = Modifier.weight(1f)) { Text("+  VOLUME") }
                                }
                            }
                            PianoKeyboard(Modifier.fillMaxWidth().height(190.dp), octave)
                            Text("Touch the keys or connect a USB/Bluetooth MIDI keyboard.", color = TM.Muted, fontSize = 10.sp)
                        }
                        "BEATS" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TitleBlock("BEAT STATION", "20 PERFORMANCE PADS • IMPORT YOUR OWN LOOPS")
                            Column(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(15.dp)).padding(14.dp)) {
                                Text("LOOP PLAYER", color = TM.Orange, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(loopStatus, color = TM.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { loopPicker.launch(arrayOf("audio/*")) }, colors = ButtonDefaults.buttonColors(containerColor = TM.Orange, contentColor = TM.Bg)) { Text("IMPORT LOOP") }
                                    Button(enabled = loopReady, onClick = {
                                        val p = loopPlayer
                                        if (p != null) {
                                            if (p.isPlaying) { p.pause(); loopPlaying = false } else { p.start(); loopPlaying = true }
                                        }
                                    }) { Text(if (loopPlaying) "PAUSE" else "PLAY") }
                                    OutlinedButton(enabled = loopReady, onClick = { loopPlayer?.pause(); loopPlayer?.seekTo(0); loopPlaying = false }) { Text("STOP") }
                                }
                                if (loopLibrary.isNotEmpty()) {
                                    Text("LOOP LIBRARY • " + loopLibrary.size + " FILES", color = TM.Orange, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    loopLibrary.forEach { file ->
                                        Text("▶  " + file.name, color = if (loopStatus.startsWith(file.name)) TM.Orange else TM.Text, fontSize = 10.sp,
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                loopPlaying = false
                                                prepareLoop(file, { loopReady = true; loopPlaying = false; loopStatus = file.name + " • " + loopLibrary.size + " LOOPS IN LIBRARY" }, { loopReady = false; loopStatus = "UNSUPPORTED AUDIO FILE" })
                                            }.padding(vertical = 5.dp))
                                    }
                                }
                                Text("PROJECT TEMPO  " + bpm.toInt() + " BPM", color = TM.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Slider(value = bpm, onValueChange = { bpm = it }, valueRange = 40f..240f)
                                Text("Loop playback uses the original audio speed. BPM is the project tempo reference.", color = TM.Muted, fontSize = 10.sp)
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("20 BEAT PADS", color = TM.Orange, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Button(onClick = { padPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) }) { Text("IMPORT SAMPLES") }
                            }
                            Text("LOADED SAMPLES: " + padFiles.size + " / 20", color = TM.Muted, fontSize = 10.sp)
                            (0 until 4).forEach { r ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    (0 until 5).forEach { c ->
                                        val n = r * 5 + c + 1
                                        Box(Modifier.weight(1f).aspectRatio(1f).background(TM.Panel, RoundedCornerShape(12.dp)).border(1.dp, TM.Orange.copy(alpha = .4f), RoundedCornerShape(12.dp)).clickable { if (n <= padSoundIds.size) padSoundPool?.play(padSoundIds[n - 1], 1f, 1f, 1, 0, 1f) }.padding(6.dp), contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(n.toString().padStart(2, '0'), color = TM.Text, fontSize = 20.sp, fontWeight = FontWeight.Black)
                                                Text(if (n <= padFiles.size) padFiles[n - 1].name.take(10) else "EMPTY", color = TM.Muted, fontSize = 8.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            Text("Tap any loaded pad to trigger its imported sample. Import up to 20 WAV/audio files in one batch.", color = TM.Muted, fontSize = 10.sp)
                        }
                        "SOUNDS" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TitleBlock("SOUND DESIGN", "MODULATION • SPACE • MOVEMENT")
                            Button(onClick = {
                                effects = if ("VIBRATO" in effects) effects - "VIBRATO" else effects + "VIBRATO"
                                NativeEngine.setModulation(if ("VIBRATO" in effects) 1f else 0f, if ("TREMOLO" in effects) 1f else 0f, master / 100f)
                            }, modifier = Modifier.fillMaxWidth()) { Text(if ("VIBRATO" in effects) "VIBRATO  •  100% ON" else "VIBRATO  •  OFF") }
                            Button(onClick = {
                                effects = if ("TREMOLO" in effects) effects - "TREMOLO" else effects + "TREMOLO"
                                NativeEngine.setModulation(if ("VIBRATO" in effects) 1f else 0f, if ("TREMOLO" in effects) 1f else 0f, master / 100f)
                            }, modifier = Modifier.fillMaxWidth()) { Text(if ("TREMOLO" in effects) "TREMOLO  •  100% ON" else "TREMOLO  •  OFF") }
                            EffectToggle("CHORUS", "Widen and thicken the tone", effects.contains("CHORUS")) { effects = if (effects.contains("CHORUS")) effects - "CHORUS" else effects + "CHORUS" }
                            EffectAmount("CHORUS MIX", chorus) { chorus = it }
                            EffectToggle("REVERB", "Room and hall ambience", effects.contains("REVERB")) { effects = if (effects.contains("REVERB")) effects - "REVERB" else effects + "REVERB" }
                            EffectAmount("REVERB MIX", reverb) { reverb = it }
                            EffectToggle("DELAY", "Echo repeats", effects.contains("DELAY")) { effects = if (effects.contains("DELAY")) effects - "DELAY" else effects + "DELAY" }
                            EffectAmount("DELAY MIX", delay) { delay = it }
                            Text("Vibrato and tremolo buttons switch full-depth native modulation on and off. Chorus, reverb and delay are not connected yet.", color = TM.Muted, fontSize = 10.sp)
                        }
                        else -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TitleBlock("TONE MASTER STUDIO", "YOUR PERFORMANCE WORKSPACE")
                            listOf("INSTRUMENT LIBRARY" to "Installed sample packs and instruments", "SAMPLE MANAGER" to sampleStatus, "MIDI INPUT" to "Android native MIDI • USB / Bluetooth", "OFFLINE MODE" to "Installed WAV samples stored on this device", "PROJECTS" to "Studio project tools • database later").forEach { (a, b) ->
                                Column(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(12.dp)).clickable { if (a == "SAMPLE MANAGER") zipPicker.launch(arrayOf("*/*")) }.padding(14.dp)) {
                                    Text(a, color = TM.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(b, color = TM.Muted, fontSize = 10.sp)
                                }
                            }
                            Text("ARRANGEMENT TRACKS", color = TM.Orange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            listOf("KEYS", "BASS", "DRUMS", "STRINGS").forEachIndexed { index, track ->
                                Row(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(10.dp)).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(track, color = TM.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(62.dp))
                                    Row(Modifier.weight(1f).height(32.dp).background(TM.Bg, RoundedCornerShape(6.dp)).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        repeat(4) { block ->
                                            Box(Modifier.weight(1f).fillMaxHeight().background(if ((block + index) % 3 == 0) TM.Orange.copy(alpha = .75f) else TM.Orange.copy(alpha = .25f), RoundedCornerShape(4.dp)))
                                        }
                                    }
                                    Text("  M", color = TM.Muted, fontSize = 9.sp)
                                }
                            }
                            Text("Piano roll and multitrack editing are visual layout at this stage; recording and project persistence will be added after the database phase.", color = TM.Muted, fontSize = 10.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth().background(TM.Panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("● NATIVE MIDI", color = TM.Orange, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text("OFFLINE READY • TONE MASTER V3", color = TM.Muted, fontSize = 9.sp)
                    }
                }
            }
        }
    }

    private fun copyPadSample(uri: Uri): File? {
        val dir = File(filesDir, "beat_pads")
        if (!dir.exists()) dir.mkdirs()
        val displayName = "pad_" + System.currentTimeMillis() + "_" + (uri.lastPathSegment?.substringAfterLast('/') ?: "sample.wav").replace(Regex("[^A-Za-z0-9._-]"), "_")
        val output = File(dir, displayName)
        contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(output).use { input.copyTo(it) } } ?: return null
        return output
    }

    private fun copyLoop(uri: Uri): File? {
        val dir = File(filesDir, "loops")
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, "loop_" + System.currentTimeMillis() + ".audio")
        val input = contentResolver.openInputStream(uri) ?: return null
        input.use { source -> FileOutputStream(file).use { sink -> source.copyTo(sink) } }
        return file
    }

    private fun prepareLoop(file: File, ready: () -> Unit, failed: () -> Unit) {
        loopPlayer?.release()
        loopPlayer = MediaPlayer().apply {
            setOnPreparedListener { ready() }
            setOnErrorListener { _, _, _ -> failed(); true }
            try { setDataSource(file.absolutePath); isLooping = true; prepareAsync() }
            catch (_: Exception) { release(); failed() }
        }
    }

    override fun onDestroy() {
        loopPlayer?.release()
        loopPlayer = null
        padSoundPool?.release()
        padSoundPool = null
        NativeEngine.stop()
        super.onDestroy()
    }
}

@Composable
private fun TitleBlock(title: String, subtitle: String) {
    Column {
        Text(title, color = TM.Text, fontSize = 18.sp, fontWeight = FontWeight.Black)
        Text(subtitle, color = TM.Orange, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RowScope.ControlBox(label: String, value: String, active: Boolean = false, action: () -> Unit) {
    Column(Modifier.weight(1f).background(if (active) TM.Orange.copy(alpha = .18f) else TM.Panel, RoundedCornerShape(10.dp))
        .border(1.dp, if (active) TM.Orange else TM.Panel, RoundedCornerShape(10.dp)).clickable(onClick = action).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = if (active) TM.Orange else TM.Text, fontSize = 18.sp, fontWeight = FontWeight.Black)
        Text(label, color = TM.Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EffectToggle(title: String, detail: String, enabled: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(12.dp)).clickable(onClick = action).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TM.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = TM.Muted, fontSize = 10.sp)
        }
        Switch(checked = enabled, onCheckedChange = { action() })
    }
}

@Composable
private fun EffectAmount(label: String, value: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().background(TM.Panel, RoundedCornerShape(12.dp)).padding(horizontal = 13.dp, vertical = 7.dp)) {
        Row {
            Text(label, color = TM.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(value.toInt().toString() + "%", color = TM.Orange, fontSize = 10.sp)
        }
        Slider(value = value, onValueChange = onChange, valueRange = 0f..100f)
    }
}

@Composable
private fun PianoKeyboard(modifier: Modifier = Modifier, octave: Int) {
    val whites = listOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23).map { 60 + it + octave * 12 }
    val offsets = listOf(0.68f, 1.68f, 3.68f, 4.68f, 5.68f, 7.68f, 8.68f, 10.68f, 11.68f, 12.68f)
    val blacks = listOf(61, 63, 66, 68, 70, 73, 75, 78, 80, 82).map { it + octave * 12 }
    BoxWithConstraints(modifier) {
        val width = maxWidth / 14
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            whites.forEach { n -> PianoKey(n, false, Modifier.weight(1f)) }
        }
        offsets.forEachIndexed { i, x -> PianoKey(blacks[i], true, Modifier.offset(x = width * x).width(width * .62f).fillMaxHeight(.62f)) }
    }
}

@Composable
private fun PianoKey(note: Int, black: Boolean, modifier: Modifier = Modifier) {
    val keyColor = if (black) TM.BlackKey else TM.WhiteKey
    Box(modifier.background(keyColor, RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
        .border(1.dp, if (black) Color(0xFF35415A) else Color(0xFFBBC4D4), RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
        .pointerInput(note) {
            detectTapGestures(onPress = {
                NativeEngine.noteOn(note, 105)
                tryAwaitRelease()
                NativeEngine.noteOff(note)
            })
        }, contentAlignment = Alignment.BottomCenter) {
        if (!black) Text(noteName(note), color = Color(0xFF26334B), fontSize = 9.sp, modifier = Modifier.padding(bottom = 7.dp))
    }
}

private fun noteName(note: Int): String {
    val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    return names[Math.floorMod(note, 12)] + (note / 12 - 1)
}
