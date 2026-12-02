package com.gininda.tonemaster.audio

/** Kotlin bridge to the Oboe real-time audio engine. */
object NativeEngine {
    val loaded: Boolean = try { System.loadLibrary("tonemaster"); true } catch (_: UnsatisfiedLinkError) { false }
    external fun nativeVersion(): String
    external fun nativeStart(): Boolean
    external fun nativeLoadSample(midiNote: Int, absolutePath: String): Boolean
    external fun nativeLoadPad(pad: Int, absolutePath: String): Boolean
    external fun nativeLoadLoop(absolutePath: String): Boolean
    external fun nativeSetLoopPlaying(playing: Boolean)
    external fun nativeTriggerPad(pad: Int)
    external fun nativeNoteOn(midiNote: Int, velocity: Int)
    external fun nativeNoteOff(midiNote: Int)
    external fun nativeSetModulation(vibrato: Float, tremolo: Float, master: Float)
    external fun nativeSetSustain(enabled: Boolean)
    external fun nativeSetPerformanceControls(pitchBendSemitones: Float, modWheelAmount: Float)
    external fun nativeStop()
    fun version(): String = if (loaded) nativeVersion() else "Native audio library unavailable"
    fun start(): Boolean = loaded && nativeStart()
    fun loadSample(note: Int, path: String): Boolean = loaded && nativeLoadSample(note, path)
    fun loadPad(pad: Int, path: String): Boolean = loaded && nativeLoadPad(pad, path)
    fun triggerPad(pad: Int) { if (loaded) nativeTriggerPad(pad) }
    fun loadLoop(path: String): Boolean = loaded && nativeLoadLoop(path)
    fun setLoopPlaying(playing: Boolean) { if (loaded) nativeSetLoopPlaying(playing) }
    fun noteOn(note: Int, velocity: Int = 100) { if (loaded) nativeNoteOn(note, velocity) }
    fun noteOff(note: Int) { if (loaded) nativeNoteOff(note) }
    fun setSustain(enabled: Boolean) { if (loaded) nativeSetSustain(enabled) }
    fun setModulation(vibrato: Float, tremolo: Float, master: Float) { if (loaded) nativeSetModulation(vibrato, tremolo, master) }
    fun setPerformanceControls(pitchBendSemitones: Float, modWheelAmount: Float) { if (loaded) nativeSetPerformanceControls(pitchBendSemitones, modWheelAmount) }
    fun stop() { if (loaded) nativeStop() }
}
