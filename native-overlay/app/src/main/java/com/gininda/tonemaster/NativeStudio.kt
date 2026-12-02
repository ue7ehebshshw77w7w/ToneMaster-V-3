package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gininda.tonemaster.audio.NativeEngine
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Native, offline project sequencer. Project time is stored in quarter-note beats. */
data class NativeNoteEvent(val beat: Double, val duration: Double, val note: Int, val velocity: Int)
data class NativeProjectTrack(
    val id: String,
    val name: String,
    val slot: Int,
    val channel: Int,
    val isBeat: Boolean = false,
    val pad: Int = 0,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val events: List<NativeNoteEvent> = emptyList()
)
data class NativeProject(
    val name: String = "Untitled project",
    val bpm: Int = 100,
    val bars: Int = 4,
    val quant: String = "1/16",
    val loop: Boolean = true,
    val tracks: List<NativeProjectTrack> = emptyList()
)

object NativeProjectStore {
    private const val PREFS = "tm_native_projects"
    private const val ACTIVE = "active_project"
    private const val LIBRARY = "project_library"

    private fun encode(p: NativeProject): String {
        val tracks = JSONArray()
        p.tracks.forEach { t ->
            val events = JSONArray()
            t.events.forEach { e -> events.put(JSONObject().put("beat", e.beat).put("duration", e.duration)
                .put("note", e.note).put("velocity", e.velocity)) }
            tracks.put(JSONObject().put("id", t.id).put("name", t.name).put("slot", t.slot)
                .put("channel", t.channel).put("beat", t.isBeat).put("pad", t.pad)
                .put("volume", t.volume).put("muted", t.muted).put("solo", t.solo).put("events", events))
        }
        return JSONObject().put("version", 2).put("name", p.name.take(64)).put("bpm", p.bpm)
            .put("bars", p.bars).put("quant", p.quant).put("loop", p.loop).put("tracks", tracks).toString()
    }

    private fun decode(raw: String?): NativeProject {
        if (raw.isNullOrBlank()) return NativeProject()
        return try {
            val o = JSONObject(raw)
            val a = o.optJSONArray("tracks") ?: JSONArray()
            val tracks = (0 until a.length()).mapNotNull { i ->
                val t = a.optJSONObject(i) ?: return@mapNotNull null
                val e = t.optJSONArray("events") ?: JSONArray()
                val isBeatTrack = t.optBoolean("beat")
                val storedChannel = t.optInt("channel").coerceIn(0, 15)
                NativeProjectTrack(
                    id = t.optString("id"), name = t.optString("name", "Track"),
                    slot = t.optInt("slot").coerceIn(0, 3),
                    channel = if (!isBeatTrack && storedChannel == 0) (i % 15) + 1 else storedChannel,
                    isBeat = isBeatTrack, pad = t.optInt("pad").coerceIn(0, 19),
                    volume = t.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1.5f),
                    muted = t.optBoolean("muted"), solo = t.optBoolean("solo"),
                    events = (0 until e.length()).mapNotNull { j ->
                        val n = e.optJSONObject(j) ?: return@mapNotNull null
                        NativeNoteEvent(n.optDouble("beat").coerceAtLeast(0.0),
                            n.optDouble("duration", .25).coerceIn(.03, 64.0),
                            n.optInt("note").coerceIn(0, 127), n.optInt("velocity", 100).coerceIn(1, 127))
                    }
                )
            }
            NativeProject(o.optString("name", "Untitled project").take(64),
                o.optInt("bpm", 100).coerceIn(40, 240), o.optInt("bars", 4).coerceIn(1, 3600),
                o.optString("quant", "1/16").takeIf { it in listOf("off", "1/4", "1/8", "1/16", "1/32") } ?: "1/16",
                o.optBoolean("loop", true), tracks)
        } catch (_: Exception) { NativeProject() }
    }

    fun toJson(project: NativeProject): String = encode(project)

    fun fromJson(raw: String): NativeProject = decode(raw)

    fun load(context: Context): NativeProject {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val active = prefs.getString(ACTIVE, null)
        if (active != null) return decode(active)
        return decode(prefs.getString("legacy_active_project", null))
    }

    fun names(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val library = try { JSONObject(prefs.getString(LIBRARY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val names = (0 until library.length()).map { library.names()?.optString(it).orEmpty() }.filter { it.isNotBlank() }.sorted()
        return names
    }

    fun save(context: Context, p: NativeProject) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val library = try { JSONObject(prefs.getString(LIBRARY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val editor = prefs.edit().putString(ACTIVE, encode(p))
        if (library.has(p.name)) {
            library.put(p.name, encode(p))
            editor.putString(LIBRARY, library.toString())
        }
        editor.apply()
    }

    fun saveAs(context: Context, p: NativeProject, requestedName: String): NativeProject {
        val clean = requestedName.trim().take(48).ifBlank { "Untitled project" }
        val saved = p.copy(name = clean)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val library = try { JSONObject(prefs.getString(LIBRARY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        library.put(clean, encode(saved))
        prefs.edit().putString(LIBRARY, library.toString()).putString(ACTIVE, encode(saved)).apply()
        return saved
    }

    fun open(context: Context, name: String): NativeProject? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val library = try { JSONObject(prefs.getString(LIBRARY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        if (!library.has(name)) return null
        val raw = library.optString(name)
        if (raw.isBlank()) return null
        val project = decode(raw)
        prefs.edit().putString(ACTIVE, raw).apply()
        return project
    }

    fun delete(context: Context, name: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val library = try { JSONObject(prefs.getString(LIBRARY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        library.remove(name)
        val active = decode(prefs.getString(ACTIVE, null))
        val editor = prefs.edit().putString(LIBRARY, library.toString())
        if (active.name == name) editor.remove(ACTIVE)
        editor.apply()
    }
}
/** Schedules note and pad events against a monotonic clock; tempo changes never alter sample pitch. */
class NativeProjectTransport(private val project: () -> NativeProject) {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var task: ScheduledFuture<*>? = null
    private val running = AtomicBoolean(false)
    @Volatile private var startNs = 0L
    @Volatile private var startBeat = 0.0
    private val fired = HashSet<String>()
    private val noteOffs = ArrayList<Triple<Long, Int, Int>>()

    fun play() {
        if (running.getAndSet(true)) return
        val p = project()
        if (p.tracks.isEmpty()) { running.set(false); return }
        startNs = System.nanoTime()
        fired.clear()
        noteOffs.clear()
        task = executor.scheduleAtFixedRate({ tick() }, 0, 5, TimeUnit.MILLISECONDS)
    }

    private fun tick() {
        if (!running.get()) return
        val p = project()
        val beatNs = 60_000_000_000.0 / p.bpm
        val elapsed = (System.nanoTime() - startNs).coerceAtLeast(0L)
        val absoluteBeat = startBeat + elapsed / beatNs
        val songLength = p.bars * 4.0
        if (!p.loop && absoluteBeat >= songLength) { stop(); return }
        val beat = if (p.loop) absoluteBeat % songLength else absoluteBeat
        val loopNo = if (p.loop) (absoluteBeat / songLength).toInt() else 0
        val soloExists = p.tracks.any { it.solo }
        val audible = p.tracks.filter { !it.muted && (!soloExists || it.solo) }
        val now = System.nanoTime()
        val offIter = noteOffs.iterator()
        while (offIter.hasNext()) {
            val item = offIter.next()
            if (now >= item.first) { NativeEngine.noteOffChannel(item.second, item.third); offIter.remove() }
        }
        audible.forEach { track ->
            if (!track.isBeat) NativeEngine.setChannelGain(track.channel, track.volume)
            if (track.isBeat) {
                val bar = (beat / 4.0).toInt()
                val key = "${track.id}:$loopNo:$bar"
                if (beat % 4.0 < .02 && fired.add(key)) NativeEngine.triggerPad(track.pad)
            } else {
                track.events.forEachIndexed { index, ev ->
                    val key = "${track.id}:$loopNo:$index"
                    if (beat >= ev.beat && beat < ev.beat + .02 && fired.add(key)) {
                        NativeEngine.setChannelInstrumentMask(track.channel, 1 shl track.slot)
                        NativeEngine.noteOnChannel(ev.note, ev.velocity, track.channel)
                        val offAt = now + (ev.duration * beatNs).toLong()
                        noteOffs.add(Triple(offAt, ev.note, track.channel))
                    }
                }
            }
        }
        if (fired.size > 20000) fired.clear()
    }

    fun stop() {
        running.set(false)
        task?.cancel(false)
        task = null
        noteOffs.forEach { NativeEngine.noteOffChannel(it.second, it.third) }
        noteOffs.clear()
    }
    fun isPlaying() = running.get()
    fun close() { stop(); executor.shutdownNow() }
}

@Composable
fun NativeStudioPage(context: Context, onStatus: (String) -> Unit) {
    var project by remember { mutableStateOf(NativeProjectStore.load(context)) }
    var playing by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var selectedTrack by remember { mutableIntStateOf(0) }
    var projectName by remember { mutableStateOf(project.name) }
    var projectNames by remember { mutableStateOf(NativeProjectStore.names(context)) }
    var projectMenuOpen by remember { mutableStateOf(false) }
    val transport = remember { NativeProjectTransport { project } }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(NativeProjectStore.toJson(project)) } }
                .onSuccess { onStatus("PROJECT EXPORTED") }.onFailure { onStatus("EXPORT FAILED") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("Cannot read file") }
                .onSuccess { raw -> project = NativeProjectStore.fromJson(raw); projectName = project.name; selectedTrack = 0; NativeProjectStore.save(context, project); onStatus("PROJECT IMPORTED") }
                .onFailure { onStatus("IMPORT FAILED") }
        }
    }
    DisposableEffect(Unit) { onDispose { transport.close() } }

    fun update(next: NativeProject) { project = next; NativeProjectStore.save(context, next) }
    val track = project.tracks.getOrNull(selectedTrack)
    Column(Modifier.fillMaxSize().background(Color(0xFF080D18)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("NATIVE STUDIO", color = Color.White, fontSize = 16.sp)
                Text("PROJECT SEQUENCER • OFFLINE", color = Color(0xFFFFA04D), fontSize = 9.sp)
            }
            Button(onClick = { if (playing) { transport.stop(); playing = false } else { transport.play(); playing = transport.isPlaying() } }) {
                Text(if (playing) "STOP" else "PLAY")
            }
            OutlinedButton(onClick = {
                if (playing) { transport.stop(); playing = false }
                project = NativeProject(name = "Untitled project")
                projectName = project.name
                selectedTrack = 0
                NativeProjectStore.save(context, project)
            }) { Text("NEW") }
            Box {
                OutlinedButton(onClick = { projectMenuOpen = true }) { Text("PROJECTS") }
                DropdownMenu(expanded = projectMenuOpen, onDismissRequest = { projectMenuOpen = false }) {
                    projectNames.forEach { savedName ->
                        DropdownMenuItem(text = { Text(savedName) }, onClick = {
                            NativeProjectStore.open(context, savedName)?.let { project = it; projectName = it.name; selectedTrack = 0 }
                            projectMenuOpen = false
                            onStatus("OPENED " + savedName)
                        })
                    }
                    if (projectNames.isEmpty()) DropdownMenuItem(text = { Text("No saved projects") }, onClick = { projectMenuOpen = false })
                }
            }
            Button(onClick = {
                project = NativeProjectStore.saveAs(context, project, projectName)
                projectName = project.name
                projectNames = NativeProjectStore.names(context)
                onStatus("PROJECT SAVED")
            }) { Text("SAVE") }
            OutlinedButton(onClick = { exportLauncher.launch((projectName.ifBlank { "ToneMaster-project" }) + ".json") }) { Text("EXPORT") }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }) { Text("IMPORT") }
            Button(enabled = recording || (!playing && track != null && !track.isBeat), onClick = {
                if (!recording) { NativeMidiRecorder.start(project.bpm); recording = true; onStatus("RECORDING MIDI PERFORMANCE") }
                else {
                    val events = NativeMidiRecorder.finish(project.quant); recording = false
                    val index = selectedTrack.coerceIn(0, (project.tracks.size - 1).coerceAtLeast(0))
                    val chosen = project.tracks.getOrNull(index)
                    if (chosen != null && !chosen.isBeat) { update(project.copy(tracks = project.tracks.mapIndexed { i, t -> if (i == index) t.copy(events = (t.events + events).sortedBy { it.beat }) else t })); onStatus("${events.size} NOTES RECORDED") }
                    else onStatus("SELECT AN INSTRUMENT TRACK FIRST")
                }
            }) { Text(if (recording) "STOP REC" else "REC") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = projectName, onValueChange = { projectName = it.take(48) },
                label = { Text("Project name") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                if (projectNames.contains(project.name)) {
                    NativeProjectStore.delete(context, project.name)
                    projectNames = NativeProjectStore.names(context)
                    onStatus("PROJECT DELETED")
                } else onStatus("SAVE PROJECT FIRST")
            }) { Text("DELETE", color = Color(0xFFFF8A80)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("BPM ${project.bpm}", color = Color.White, fontSize = 11.sp)
            Slider(value = project.bpm.toFloat(), onValueChange = { update(project.copy(bpm = it.roundToInt().coerceIn(40, 240))) }, valueRange = 40f..240f, modifier = Modifier.weight(1f))
            Text("BARS ${project.bars}", color = Color.White, fontSize = 11.sp)
            Slider(value = project.bars.toFloat(), onValueChange = { update(project.copy(bars = it.roundToInt().coerceIn(1, 64))) }, valueRange = 1f..64f, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("off", "1/4", "1/8", "1/16", "1/32").forEach { q ->
                FilterChip(selected = project.quant == q, onClick = { update(project.copy(quant = q)) }, label = { Text(q, fontSize = 9.sp) })
            }
            FilterChip(selected = project.loop, onClick = { update(project.copy(loop = !project.loop)) }, label = { Text("LOOP", fontSize = 9.sp) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Button(onClick = {
                val n = project.tracks.count { !it.isBeat }
                val channel = (n % 15) + 1
                val t = NativeProjectTrack("inst_${System.nanoTime()}", "Instrument ${n + 1}", n % 4, channel)
                update(project.copy(tracks = project.tracks + t)); selectedTrack = project.tracks.size
            }, enabled = project.tracks.size < 16 && project.tracks.count { !it.isBeat } < 15) { Text("+ INSTRUMENT TRACK", fontSize = 9.sp) }
            Button(onClick = {
                val n = project.tracks.size.coerceAtMost(15)
                val t = NativeProjectTrack("beat_${System.nanoTime()}", "Beat ${n + 1}", 0, n, true, 0)
                update(project.copy(tracks = project.tracks + t)); selectedTrack = project.tracks.size
            }, enabled = project.tracks.size < 16) { Text("+ BEAT TRACK", fontSize = 9.sp) }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(project.tracks.size) { i ->
                val t = project.tracks[i]
                Surface(color = if (i == selectedTrack) Color(0xFF174D5A) else Color(0xFF151F30), shape = RoundedCornerShape(10.dp)) {
                    Row(Modifier.fillMaxWidth().clickable { selectedTrack = i }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, color = Color.White, modifier = Modifier.weight(1f), fontSize = 11.sp)
                        Text(if (t.isBeat) "PAD ${t.pad + 1}" else "SLOT ${t.slot + 1}", color = Color(0xFFFFA04D), fontSize = 9.sp)
                        TextButton(onClick = { update(project.copy(tracks = project.tracks.mapIndexed { ix, old -> if (ix == i) old.copy(muted = !old.muted) else old })) }) { Text(if (t.muted) "MUTED" else "MUTE", fontSize = 8.sp) }
                        TextButton(onClick = { update(project.copy(tracks = project.tracks.mapIndexed { ix, old -> if (ix == i) old.copy(solo = !old.solo) else old })) }) { Text(if (t.solo) "SOLO" else "SOLO", fontSize = 8.sp) }
                        TextButton(onClick = { update(project.copy(tracks = project.tracks.filterIndexed { ix, _ -> ix != i })); selectedTrack = (selectedTrack - 1).coerceAtLeast(0) }) { Text("DEL", fontSize = 8.sp) }
                    }
                }
            }
        }
        if (track != null) {
            Text("EDIT ${track.name}  •  ${if (track.isBeat) "PAD TRACK" else "NOTE TRACK"}", color = Color.White, fontSize = 11.sp)
            if (!track.isBeat) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("VOLUME ${(track.volume * 100).roundToInt()}%", color = Color.White, fontSize = 9.sp)
                    Slider(value = track.volume, onValueChange = { v ->
                        update(project.copy(tracks = project.tracks.mapIndexed { i, t -> if (i == selectedTrack) t.copy(volume = v.coerceIn(0f, 1.5f)) else t }))
                        NativeEngine.setChannelGain(track.channel, v)
                    }, valueRange = 0f..1.5f, modifier = Modifier.weight(1f))
                }
            } else {
                Text("Beat track uses the imported pad level.", color = Color(0xFF8796AC), fontSize = 9.sp)
            }
            if (track.isBeat) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("PAD ${track.pad + 1}", color = Color.White)
                    Slider(value = track.pad.toFloat(), onValueChange = { v -> update(project.copy(tracks = project.tracks.mapIndexed { i, t -> if (i == selectedTrack) t.copy(pad = v.roundToInt().coerceIn(0, 19)) else t })) }, valueRange = 0f..19f, steps = 18)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (0..3).forEach { slot ->
                        FilterChip(selected = track.slot == slot, onClick = { update(project.copy(tracks = project.tracks.mapIndexed { i, t -> if (i == selectedTrack) t.copy(slot = slot) else t })) }, label = { Text("S${slot + 1}", fontSize = 9.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (0..15).forEach { step ->
                        val beat = step / 4.0
                        val on = track.events.any { kotlin.math.abs(it.beat - beat) < .001 }
                        Surface(Modifier.weight(1f).height(48.dp).clickable {
                            val events = track.events.toMutableList()
                            if (on) events.removeAll { kotlin.math.abs(it.beat - beat) < .001 }
                            else events.add(NativeNoteEvent(beat, .24, 60, 100))
                            update(project.copy(tracks = project.tracks.mapIndexed { i, t -> if (i == selectedTrack) t.copy(events = events.sortedBy { it.beat }) else t }))
                        }, color = if (on) Color(0xFF176B9B) else Color(0xFF26364D), shape = RoundedCornerShape(6.dp)) {
                            Box(contentAlignment = Alignment.Center) { Text("${step + 1}", color = Color.White, fontSize = 9.sp) }
                        }
                    }
                }
                Text("Tap steps to add/remove C4 notes. Track events are stored in beats.", color = Color(0xFF8796AC), fontSize = 9.sp)
            }
        } else {
            Text("Add an instrument or beat track to start arranging.", color = Color(0xFF8796AC), fontSize = 10.sp)
        }
    }
}
