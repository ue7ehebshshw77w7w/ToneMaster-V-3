package com.gininda.tonemaster

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gininda.tonemaster.audio.InstrumentLayerSettings
import com.gininda.tonemaster.audio.NativeEngine
import com.gininda.tonemaster.midi.AndroidMidiInput
import com.gininda.tonemaster.ui.theme.TM
import com.gininda.tonemaster.ui.theme.ToneMasterTheme
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val statusState = mutableStateOf("Preparing audio engine…")
    private val loadedPadsState = mutableStateOf(setOf<Int>())
    private val loopLoadedState = mutableStateOf(false)
    private var midiInput: AndroidMidiInput? = null
    private val sequencerExecutor = Executors.newSingleThreadScheduledExecutor()
    private var sequencerTask: ScheduledFuture<*>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ToneMasterTheme {
                var status by remember { statusState }
                LaunchedEffect(Unit) {
                    val savedSession = TmSession.get(this@MainActivity)
                    val accessToken = savedSession?.optString("access_token").orEmpty()
                    if (accessToken.isNotBlank()) {
                        ioExecutor.execute {
                            val result = TmApi.sync(NativeLicenceManager.deviceId(this@MainActivity), accessToken)
                            runOnUiThread {
                                if (result.ok) {
                                    val activationCode = result.json.optString("activationCode")
                                    if (activationCode.isNotBlank()) {
                                        val unlocked = NativeLicenceManager.activate(this@MainActivity, activationCode)
                                        status = if (unlocked.active) "TONEMASTER PURCHASE VERIFIED • UNLOCKED" else unlocked.message
                                    } else if (NativeLicenceManager.current(this@MainActivity).active) {
                                        status = "TONEMASTER LICENCE ACTIVE"
                                    }
                                } else {
                                    status = "OFFLINE • CLOUD LICENCE CHECK PENDING"
                                }
                            }
                        }
                    }
                }
                var activeSlots by remember { mutableStateOf(InstrumentLayerSettings.getActiveSlots(this)) }
                var performanceMode by remember { mutableIntStateOf(InstrumentLayerSettings.getPerformanceMode(this)) }
                var splitPoint by remember { mutableIntStateOf(InstrumentLayerSettings.getSplitPoint(this)) }
                val gains = remember { mutableStateListOf<Float>().apply {
                    repeat(4) { add(InstrumentLayerSettings.getSlotGain(this@MainActivity, it)) }
                } }
                var importingSlot by remember { mutableIntStateOf(0) }
                var page by remember { mutableStateOf(if (NativeLibraryInstaller.isInstalled(this@MainActivity)) "KEYBOARD" else "LIBRARY") }
                var octave by remember { mutableIntStateOf(3) }
                var sustain by remember { mutableStateOf(false) }
                var modulation by remember { mutableFloatStateOf(0f) }
                var pitchBend by remember { mutableFloatStateOf(0f) }
                var master by remember { mutableFloatStateOf(0.85f) }
                var selectedPad by remember { mutableIntStateOf(0) }
                var loadedPads by remember { loadedPadsState }
                var loopLoaded by remember { loopLoadedState }
                var loopPlaying by remember { mutableStateOf(false) }
                val sequencePrefs = remember { getSharedPreferences("tm_sequencer", MODE_PRIVATE) }
                val sequenceSteps = remember {
                    val saved = sequencePrefs.getString("pattern_1", null)?.split(",")
                    mutableStateListOf<Boolean>().apply {
                        repeat(16) { index -> add(saved?.getOrNull(index) == "1") }
                    }
                }
                var sequenceBpm by remember {
                    mutableIntStateOf(sequencePrefs.getInt("bpm", 120).coerceIn(60, 180))
                }
                var sequencePlaying by remember { mutableStateOf(false) }
                var beatQuantize by remember { mutableStateOf(true) }

                val padLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                    if (uri != null) {
                        val pad = selectedPad
                        status = "Loading beat pad ${pad + 1}…"
                        ioExecutor.execute {
                            val target = File(File(filesDir, "beats").apply { mkdirs() }, "pad_${(pad + 1).toString().padStart(2, '0')}.wav")
                            var playbackFile: File? = null
                            val copied = try {
                                contentResolver.openInputStream(uri)?.use { input ->
                                    FileOutputStream(target).use { output -> input.copyTo(output) }
                                }
                                val encrypted = NativeBeatImporter.storeEncrypted(this@MainActivity, target)
                                playbackFile = encrypted?.let { NativeBeatImporter.decryptForPlayback(this@MainActivity, it) }
                                playbackFile != null && NativeEngine.loadPad(pad, playbackFile!!.absolutePath)
                            } catch (_: Exception) { false } finally {
                                playbackFile?.takeIf { it.absolutePath.contains("/tm_sample_cache/") }?.delete()
                            }
                            runOnUiThread {
                                if (copied) { loadedPads = loadedPads + pad; status = "PAD ${pad + 1} READY" }
                                else status = "Could not load WAV pad"
                            }
                        }
                    }
                }
                val loopLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                    if (uri != null) {
                        status = "Loading beat loop…"
                        ioExecutor.execute {
                            val target = File(File(filesDir, "beats").apply { mkdirs() }, "main_loop.wav")
                            var playbackFile: File? = null
                            val copied = try {
                                contentResolver.openInputStream(uri)?.use { input ->
                                    FileOutputStream(target).use { output -> input.copyTo(output) }
                                }
                                val encrypted = NativeBeatImporter.storeEncrypted(this@MainActivity, target)
                                playbackFile = encrypted?.let { NativeBeatImporter.decryptForPlayback(this@MainActivity, it) }
                                playbackFile != null && NativeEngine.loadLoop(playbackFile!!.absolutePath)
                            } catch (_: Exception) { false } finally {
                                playbackFile?.takeIf { it.absolutePath.contains("/tm_sample_cache/") }?.delete()
                            }
                            runOnUiThread {
                                loopLoaded = copied
                                status = if (copied) "BEAT LOOP READY" else "Could not load loop WAV"
                            }
                        }
                    }
                }

                val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                    if (uri != null) {
                        val chosen = importingSlot
                        status = "Installing samples into ${slotName(chosen)}…"
                        ioExecutor.execute {
                            val report = NativePackImporter.import(this@MainActivity, uri, "Instrument", chosen)
                            runOnUiThread { status = report.message }
                        }
                    }
                }

                Column(Modifier.fillMaxSize().background(Color(0xFF080D18)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("TONEMASTER", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                            Text("V3  •  OFFLINE MUSIC WORKSTATION", color = Color(0xFFFF9A45), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        Surface(color = Color(0xFF102B35), shape = RoundedCornerShape(30.dp)) {
                            Text(status, color = Color(0xFF8DE8D1), fontSize = 9.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 2)
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("KEYBOARD", "MIXER", "CONTROL", "BEATS", "SEQ", "STUDIO", "LIBRARY", "LICENCE", "ACCOUNT").forEach { item ->
                            Button(onClick = { page = if (!NativeLibraryInstaller.isInstalled(this@MainActivity) && item !in listOf("LIBRARY", "ACCOUNT")) "LIBRARY" else item }, shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = if (page == item) Color(0xFF176B9B) else Color(0xFF182337)),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(item, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("MIDI • USB", color = Color(0xFF8DE8D1), fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterVertically))
                    }

                    when (page) {
                        "KEYBOARD" -> {
                            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("PERFORMANCE KEYBOARD", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        OutlinedButton(onClick = { octave = (octave - 1).coerceAtLeast(0) }, contentPadding = PaddingValues(8.dp)) { Text("− OCT", fontSize = 9.sp) }
                                        Text(" C${octave + 1}", color = Color(0xFFFFA04D), fontSize = 11.sp)
                                        OutlinedButton(onClick = { octave = (octave + 1).coerceAtMost(7) }, contentPadding = PaddingValues(8.dp)) { Text("+ OCT", fontSize = 9.sp) }
                                    }
                                    Row(Modifier.fillMaxWidth().weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        repeat(24) { index ->
                                            val note = (octave * 12 + index).coerceIn(0, 127)
                                            val black = index % 12 in listOf(1, 3, 6, 8, 10)
                                            Surface(
                                                modifier = Modifier.width(43.dp).fillMaxHeight().pointerInput(note) {
                                                    detectTapGestures(onPress = {
                                                        NativeEngine.noteOn(note, 105)
                                                        tryAwaitRelease()
                                                        NativeEngine.noteOff(note)
                                                    })
                                                },
                                                color = if (black) Color(0xFF26364D) else Color(0xFFE8EDF5),
                                                shape = RoundedCornerShape(8.dp),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, if (black) Color(0xFF405675) else Color(0xFFB6C3D3))
                                            ) {
                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                                                    Text(if (index % 12 == 0) "C${note / 12 - 1}" else noteName(note), color = if (black) Color.White else Color(0xFF26364D), fontSize = 9.sp, modifier = Modifier.padding(bottom = 8.dp))
                                                }
                                            }
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Button(onClick = {
                                            sustain = !sustain
                                            NativeEngine.setSustain(sustain)
                                        }, colors = ButtonDefaults.buttonColors(containerColor = if (sustain) Color(0xFFB66A25) else Color(0xFF26364D))) {
                                            Text(if (sustain) "SUSTAIN ON" else "SUSTAIN", fontSize = 10.sp)
                                        }
                                        Text("Touch and hold keys to play", color = Color(0xFF8796AC), fontSize = 10.sp, modifier = Modifier.padding(start = 12.dp))
                                    }
                                }
                                Column(Modifier.width(190.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text("ACTIVE LAYERS", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    repeat(4) { slot ->
                                        Surface(color = Color(0xFF151F30), shape = RoundedCornerShape(12.dp)) {
                                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(checked = slot in activeSlots, onCheckedChange = { checked ->
                                                    val next = if (checked) activeSlots + slot else activeSlots - slot
                                                    if (next.isNotEmpty() && InstrumentLayerSettings.setKeyboardSlots(this@MainActivity, *next.sorted().toIntArray())) activeSlots = next
                                                }, modifier = Modifier.size(32.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text(slotName(slot), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                    Text(if (slot in activeSlots) "ENABLED" else "MUTED", color = Color(0xFF8C9CB2), fontSize = 8.sp)
                                                }
                                            }
                                        }
                                    }
                                    Text("PERFORMANCE MODE", color = Color(0xFFFFA04D), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    val modeNames = listOf("LAYERS", "SINGLE", "DUAL", "SPLIT", "MAIN+DUAL", "MAIN+SPLIT")
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        modeNames.chunked(2).forEachIndexed { rowIndex, names ->
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                names.forEachIndexed { colIndex, name ->
                                                    val modeIndex = rowIndex * 2 + colIndex
                                                    OutlinedButton(onClick = {
                                                        performanceMode = modeIndex
                                                        InstrumentLayerSettings.setPerformanceMode(this@MainActivity, 0, performanceMode, splitPoint)
                                                    }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 3.dp), modifier = Modifier.weight(1f),
                                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (performanceMode == modeIndex) Color(0xFFFFA04D) else Color.White)) {
                                                        Text(name, fontSize = 7.sp, maxLines = 1)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (performanceMode == 3 || performanceMode == 5 || performanceMode == 0) {
                                        Text("SPLIT NOTE: ${noteName(splitPoint)}", color = Color.White, fontSize = 8.sp)
                                        Slider(value = splitPoint.toFloat(), onValueChange = { splitPoint = it.roundToInt() }, valueRange = 24f..96f,
                                            onValueChangeFinished = { InstrumentLayerSettings.setPerformanceMode(this@MainActivity, 0, performanceMode, splitPoint) })
                                    }
                                }
                            }
                        }
                        "MIXER" -> {
                            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("INSTRUMENT MIXER", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                repeat(4) { slot ->
                                    Surface(color = Color(0xFF151F30), shape = RoundedCornerShape(15.dp)) {
                                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.width(100.dp)) {
                                                Text(slotName(slot), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                Text("SLOT 0${slot + 1}", color = Color(0xFFFFA04D), fontSize = 9.sp)
                                            }
                                            Checkbox(checked = slot in activeSlots, onCheckedChange = { checked ->
                                                val next = if (checked) activeSlots + slot else activeSlots - slot
                                                if (next.isNotEmpty() && InstrumentLayerSettings.setKeyboardSlots(this@MainActivity, *next.sorted().toIntArray())) activeSlots = next
                                            })
                                            Slider(value = gains[slot], onValueChange = { value ->
                                                gains[slot] = value
                                                NativeEngine.setInstrumentGain(slot, value)
                                            }, onValueChangeFinished = { InstrumentLayerSettings.setSlotGain(this@MainActivity, slot, gains[slot]) }, modifier = Modifier.weight(1f))
                                            Text("${(gains[slot] * 100).roundToInt()}%", color = Color.White, fontSize = 10.sp)
                                            Text("OWNER-MANAGED LIBRARY", color = Color(0xFF8DE8D1), fontSize = 8.sp)
                                        }
                                    }
                                }
                                Text("Sample packs stay stored offline on this device after import.", color = Color(0xFF8796AC), fontSize = 10.sp)
                            }
                        }
                        "BEATS" -> {
                            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("BEAT STATION", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        Text("20 WAV ONE-SHOT PADS • OFFLINE", color = Color(0xFF8796AC), fontSize = 9.sp)
                                    }
                                    Text("LOOPS FROM YOUR INSTALLED LIBRARY", color = Color(0xFF8DE8D1), fontSize = 8.sp)
                                    Button(onClick = {
                                        if (loopLoaded) {
                                            loopPlaying = !loopPlaying
                                            NativeEngine.setLoopPlaying(loopPlaying)
                                        }
                                    }, enabled = loopLoaded, colors = ButtonDefaults.buttonColors(containerColor = if (loopPlaying) Color(0xFFB66A25) else Color(0xFF176B9B))) {
                                        Text(if (loopPlaying) "STOP LOOP" else "PLAY LOOP", fontSize = 10.sp)
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    FilterChip(
                                        selected = beatQuantize,
                                        onClick = { beatQuantize = !beatQuantize },
                                        label = { Text(if (beatQuantize) "QUANTIZE ON" else "QUANTIZE OFF", fontSize = 9.sp) }
                                    )
                                    Text("NEXT BEAT • $sequenceBpm BPM", color = Color(0xFF8DE8D1), fontSize = 9.sp)
                                }
                                Surface(color = Color(0xFF151F30), shape = RoundedCornerShape(12.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp)) {
                                        Text("PAD GRID TEMPO  $sequenceBpm BPM", color = Color.White, fontSize = 10.sp)
                                        Slider(value = sequenceBpm.toFloat(), onValueChange = {
                                            sequenceBpm = it.toInt()
                                            sequencePrefs.edit().putInt("bpm", sequenceBpm).apply()
                                        }, valueRange = 60f..180f, steps = 119)
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    repeat(5) { column ->
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            repeat(4) { row ->
                                                val pad = row * 5 + column
                                                val ready = pad in loadedPads
                                                Surface(modifier = Modifier.fillMaxWidth().height(65.dp), shape = RoundedCornerShape(13.dp),
                                                    color = if (ready) Color(0xFF174D5A) else Color(0xFF182337),
                                                    onClick = { if (ready) { if (beatQuantize) NativeEngine.triggerPadQuantized(pad, sequenceBpm) else NativeEngine.triggerPad(pad) } }) {
                                                    Column(Modifier.fillMaxSize().padding(7.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                                        Text("PAD ${(pad + 1).toString().padStart(2, '0')}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                        Text(if (ready) "READY • TAP" else "EMPTY", color = if (ready) Color(0xFF8DE8D1) else Color(0xFF8796AC), fontSize = 8.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Selected pad ${selectedPad + 1}", color = Color.White, fontSize = 11.sp)
                                    Text("BEAT PACKS ARE MANAGED BY GININDA MUSIC", color = Color(0xFF8DE8D1), fontSize = 9.sp)
                                    Text("Tap a loaded pad to play it", color = Color(0xFF8796AC), fontSize = 9.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    repeat(20) { pad ->
                                        FilterChip(selected = selectedPad == pad, onClick = { selectedPad = pad }, label = { Text("${pad + 1}", fontSize = 8.sp) })
                                    }
                                }
                                Text(if (beatQuantize) "Pads launch exactly on the next beat grid. Turn quantize off for instant hits. Loop playback stays at original sample speed." else "Pads play immediately. Turn quantize on to launch on the next beat grid.", color = Color(0xFFFFA04D), fontSize = 9.sp)
                            }
                        }
                        "SEQ" -> {
                            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("16-STEP SEQUENCER", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        Text("Each step triggers the matching Beat Station pad", color = Color(0xFF8796AC), fontSize = 9.sp)
                                    }
                                    Button(onClick = {
                                        if (!sequencePlaying) {
                                            val pattern = sequenceSteps.toList().toBooleanArray()
                                            val counter = AtomicInteger(0)
                                            val interval = (60000L / sequenceBpm / 4L).coerceAtLeast(1L)
                                            sequencerTask?.cancel(false)
                                            sequencerTask = sequencerExecutor.scheduleAtFixedRate({
                                                val step = counter.getAndUpdate { (it + 1) % 16 }
                                                if (pattern[step]) NativeEngine.triggerPad(step)
                                            }, 0L, interval, TimeUnit.MILLISECONDS)
                                            sequencePlaying = true
                                        } else {
                                            sequencerTask?.cancel(false)
                                            sequencerTask = null
                                            sequencePlaying = false
                                        }
                                    }, colors = ButtonDefaults.buttonColors(containerColor = if (sequencePlaying) Color(0xFFB66A25) else Color(0xFF176B9B))) {
                                        Text(if (sequencePlaying) "STOP" else "PLAY", fontSize = 11.sp)
                                    }
                                }
                                Surface(color = Color(0xFF151F30), shape = RoundedCornerShape(16.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("TEMPO  $sequenceBpm BPM", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Slider(value = sequenceBpm.toFloat(), onValueChange = {
                                            sequenceBpm = it.toInt()
                                            sequencePrefs.edit().putInt("bpm", sequenceBpm).apply()
                                        }, valueRange = 60f..180f, steps = 119)
                                        Text("16 STEPS • 4 BARS OF 16TH-NOTE EVENTS", color = Color(0xFF8796AC), fontSize = 9.sp)
                                    }
                                }
                                repeat(4) { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        repeat(4) { column ->
                                            val step = row * 4 + column
                                            val enabled = sequenceSteps[step]
                                            Surface(modifier = Modifier.weight(1f).height(70.dp), shape = RoundedCornerShape(12.dp),
                                                color = if (enabled) Color(0xFF176B9B) else Color(0xFF182337),
                                                onClick = {
                                                    sequenceSteps[step] = !sequenceSteps[step]
                                                    sequencePrefs.edit().putString("pattern_1", sequenceSteps.joinToString(",") { if (it) "1" else "0" }).apply()
                                                    if (sequencePlaying) {
                                                        sequencerTask?.cancel(false)
                                                        sequencePlaying = false
                                                    }
                                                }) {
                                                Column(Modifier.fillMaxSize().padding(9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                                    Text("STEP ${step + 1}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                    Text(if (enabled) "PAD ${step + 1} ON" else "OFF", color = if (enabled) Color(0xFFBDEFE3) else Color(0xFF8796AC), fontSize = 9.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        repeat(16) { sequenceSteps[it] = false }
                                        sequencePrefs.edit().putString("pattern_1", sequenceSteps.joinToString(",") { if (it) "1" else "0" }).apply()
                                        sequencerTask?.cancel(false)
                                        sequencerTask = null
                                        sequencePlaying = false
                                    }) { Text("CLEAR PATTERN") }
                                    Text("Load WAVs into matching pads in Beat Station first.", color = Color(0xFFFFA04D), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterVertically))
                                }
                            }
                        }
                        "STUDIO" -> {
                            NativeStudioPage(this@MainActivity) { message -> status = message }
                        }
                        "LIBRARY" -> {
                            NativeLibrarySetupPage(this@MainActivity, ioExecutor, onReady = { page = "KEYBOARD" }, onAccount = { page = "ACCOUNT" })
                        }
                        "LICENCE" -> {
                            NativeLicencePage(this@MainActivity) { message -> status = message }
                        }
                        "ACCOUNT" -> {
                            NativeCloudPage(this@MainActivity, ioExecutor) { message -> status = message }
                        }
                        else -> {
                            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("PERFORMANCE CONTROLS", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Surface(color = Color(0xFF151F30), shape = RoundedCornerShape(16.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("MASTER VOLUME  ${(master * 100).roundToInt()}%", color = Color.White, fontSize = 11.sp)
                                        Slider(value = master, onValueChange = { master = it; NativeEngine.setModulation(0f, 0f, it) })
                                        Text("MOD WHEEL  ${(modulation * 100).roundToInt()}%", color = Color.White, fontSize = 11.sp)
                                        Slider(value = modulation, onValueChange = { modulation = it; NativeEngine.setPerformanceControls(pitchBend, it) })
                                        Text("PITCH BEND  ${pitchBend.roundToInt()} semitones", color = Color.White, fontSize = 11.sp)
                                        Slider(value = pitchBend, onValueChange = { pitchBend = it; NativeEngine.setPerformanceControls(it, modulation) }, valueRange = -12f..12f)
                                        Button(onClick = { pitchBend = 0f; modulation = 0f; NativeEngine.setPerformanceControls(0f, 0f) }) { Text("RESET PERFORMANCE CONTROLS") }
                                        OutlinedButton(
                                            onClick = {
                                                for (channel in 0..15) {
                                                    NativeEngine.setSustainChannel(channel, false)
                                                    for (note in 0..127) NativeEngine.noteOffChannel(note, channel)
                                                }
                                                NativeEngine.setSustain(false)
                                                pitchBend = 0f
                                                modulation = 0f
                                                NativeEngine.setPerformanceControls(0f, 0f)
                                                NativeEngine.setLoopPlaying(false)
                                                loopPlaying = false
                                                status = "ALL NOTES OFF • PERFORMANCE CLEARED"
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFFA04D))
                                        ) { Text("PANIC • ALL NOTES OFF") }
                                    }
                                }
                                Text("USB MIDI input is started automatically when the audio engine is ready.", color = Color(0xFF8796AC), fontSize = 10.sp)
                            }
                        }
                    }
                    Text("GININDA MUSIC  •  TONE ENGINE READY FOR OFFLINE PERFORMANCE", color = Color(0xFF65758D), fontSize = 8.sp)
                }
            }
        }

        ioExecutor.execute {
            val started = NativeEngine.start()
            val bundledE500Ready = started && BundledE500Installer.ensureInstalled(this)
            val loaded = if (started) NativePackImporter.loadInstalled(this) else 0
            InstrumentLayerSettings.restore(this)
            val beatsDirectory = File(filesDir, "beats")
            val restoredPads = if (started && beatsDirectory.isDirectory) (0 until 20).filter { pad ->
                val encrypted = File(beatsDirectory, "pad_${(pad + 1).toString().padStart(2, '0')}.tmenc")
                val legacy = File(beatsDirectory, "pad_${(pad + 1).toString().padStart(2, '0')}.wav")
                val source = if (encrypted.isFile) encrypted else legacy
                val playback = NativeBeatImporter.decryptForPlayback(this@MainActivity, source)
                val loaded = playback != null && playback.isFile && playback.length() > 44L && NativeEngine.loadPad(pad, playback.absolutePath)
                if (playback != null && playback != source && playback.absolutePath.contains("/tm_sample_cache/")) playback.delete()
                if (loaded && source == legacy) NativeBeatImporter.storeEncrypted(this@MainActivity, legacy)
                loaded
            }.toSet() else emptySet()
            val encryptedLoop = File(beatsDirectory, "main_loop.tmenc")
            val legacyLoop = File(beatsDirectory, "main_loop.wav")
            val savedLoop = if (encryptedLoop.isFile) encryptedLoop else legacyLoop
            val loopPlayback = if (started) NativeBeatImporter.decryptForPlayback(this@MainActivity, savedLoop) else null
            val restoredLoop = loopPlayback != null && loopPlayback.isFile && loopPlayback.length() > 44L && NativeEngine.loadLoop(loopPlayback.absolutePath)
            if (loopPlayback != null && loopPlayback != savedLoop && loopPlayback.absolutePath.contains("/tm_sample_cache/")) loopPlayback.delete()
            if (restoredLoop && savedLoop == legacyLoop) NativeBeatImporter.storeEncrypted(this@MainActivity, legacyLoop)
            runOnUiThread {
                loadedPadsState.value = restoredPads
                loopLoadedState.value = restoredLoop
                if (started) midiInput = AndroidMidiInput(this).also { it.start() }
                statusState.value = if (!started) "AUDIO ENGINE UNAVAILABLE" else
                    if (bundledE500Ready && loaded > 0) "AUDIO READY • E500 • $loaded SAMPLES" else "AUDIO READY • $loaded SAMPLES"
            }
        }
    }

    override fun onDestroy() {
        midiInput?.close()
        midiInput = null
        sequencerTask?.cancel(true)
        sequencerExecutor.shutdownNow()
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun slotName(slot: Int) = when (slot) { 0 -> "MAIN"; 1 -> "BASS"; 2 -> "LEAD"; else -> "LAYER 4" }
    private fun noteName(note: Int): String = listOf("C","C#","D","D#","E","F","F#","G","G#","A","A#","B")[note % 12]
}
