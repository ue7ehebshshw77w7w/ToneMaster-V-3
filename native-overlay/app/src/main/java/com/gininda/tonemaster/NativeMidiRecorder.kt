package com.gininda.tonemaster

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.round

/** Captures keyboard/USB-MIDI note events as editable project data. */
object NativeMidiRecorder {
    private data class Pending(val beat: Double, val velocity: Int)
    private val pending = ConcurrentHashMap<Int, Pending>()
    private val completed = java.util.Collections.synchronizedList(mutableListOf<NativeNoteEvent>())
    @Volatile private var active = false
    @Volatile private var startedAtNs = 0L
    @Volatile private var bpm = 100

    fun start(tempo: Int) {
        pending.clear()
        completed.clear()
        bpm = tempo.coerceIn(40, 240)
        startedAtNs = System.nanoTime()
        active = true
    }

    fun noteOn(note: Int, velocity: Int, channel: Int = 0) {
        if (!active || note !in 0..127 || channel !in 0..15) return
        val beat = (System.nanoTime() - startedAtNs).coerceAtLeast(0L) / 1_000_000_000.0 * bpm / 60.0
        pending[channel * 128 + note] = Pending(beat, velocity.coerceIn(1, 127))
    }

    fun noteOff(note: Int, channel: Int = 0) {
        if (!active || channel !in 0..15) return
        val start = pending.remove(channel * 128 + note) ?: return
        val endBeat = (System.nanoTime() - startedAtNs).coerceAtLeast(0L) / 1_000_000_000.0 * bpm / 60.0
        completed.add(NativeNoteEvent(start.beat, (endBeat - start.beat).coerceAtLeast(0.06), note, start.velocity))
    }

    fun finish(quant: String): List<NativeNoteEvent> {
        active = false
        val endBeat = (System.nanoTime() - startedAtNs).coerceAtLeast(0L) / 1_000_000_000.0 * bpm / 60.0
        pending.entries.toList().forEach { (key, start) ->
            completed.add(NativeNoteEvent(start.beat, (endBeat - start.beat).coerceAtLeast(0.06), key % 128, start.velocity))
        }
        pending.clear()
        val grid = when (quant) { "1/4" -> 1.0; "1/8" -> .5; "1/16" -> .25; "1/32" -> .125; else -> 0.0 }
        return synchronized(completed) {
            completed.map { e ->
                if (grid == 0.0) e else e.copy(beat = round(e.beat / grid) * grid,
                    duration = (round(e.duration / grid) * grid).coerceAtLeast(grid))
            }.sortedBy { it.beat }
        }
    }

    fun isRecording() = active
}
