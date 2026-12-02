package com.gininda.tonemaster.audio

import com.gininda.tonemaster.NativeMidiRecorder

/** Kotlin bridge to the Oboe real-time audio engine. */
object NativeEngine {
    val loaded: Boolean = try { System.loadLibrary("tonemaster"); true } catch (_: UnsatisfiedLinkError) { false }
    external fun nativeVersion(): String
    external fun nativeStart(): Boolean
    external fun nativeLoadSample(midiNote: Int, absolutePath: String): Boolean
    external fun nativeLoadSampleLayer(midiNote: Int, absolutePath: String, layer: Int, velocityMin: Int, velocityMax: Int): Boolean
    external fun nativeLoadSampleLayerForSlot(slot: Int, midiNote: Int, absolutePath: String, layer: Int, velocityMin: Int, velocityMax: Int): Boolean
    external fun nativeSetChannelInstrument(channel: Int, slot: Int)
    external fun nativeSetChannelInstrumentMask(channel: Int, mask: Int)
    external fun nativeSetChannelPerformanceMode(channel: Int, mode: Int, splitPoint: Int)
    external fun nativeSetInstrumentGain(slot: Int, gain: Float)
    external fun nativeSetChannelGain(channel: Int, gain: Float)
    external fun nativeLoadPad(pad: Int, absolutePath: String): Boolean
    external fun nativeLoadLoop(absolutePath: String): Boolean
    external fun nativeSetLoopPlaying(playing: Boolean)
    external fun nativeTriggerPad(pad: Int)
    external fun nativeTriggerPadQuantized(pad: Int, bpm: Int)
    external fun nativeNoteOn(midiNote: Int, velocity: Int)
    external fun nativeNoteOff(midiNote: Int)
    external fun nativeNoteOnChannel(midiNote: Int, velocity: Int, channel: Int)
    external fun nativeNoteOffChannel(midiNote: Int, channel: Int)
    external fun nativeSetSustainChannel(channel: Int, enabled: Boolean)
    external fun nativeSetModulation(vibrato: Float, tremolo: Float, master: Float)
    external fun nativeSetSustain(enabled: Boolean)
    external fun nativeSetPerformanceControls(pitchBendSemitones: Float, modWheelAmount: Float)
    external fun nativeStop()
    fun version(): String = if (loaded) nativeVersion() else "Native audio library unavailable"
    fun start(): Boolean = loaded && nativeStart()
    fun loadSample(note: Int, path: String): Boolean = loaded && nativeLoadSample(note, path)
    fun loadSampleLayer(note: Int, path: String, layer: Int, velocityMin: Int, velocityMax: Int): Boolean =
        loadSampleLayerForSlot(0, note, path, layer, velocityMin, velocityMax)
    fun loadSampleLayerForSlot(slot: Int, note: Int, path: String, layer: Int, velocityMin: Int, velocityMax: Int): Boolean =
        loaded && slot in 0..3 && layer in 0..2 && velocityMin in 1..127 && velocityMax in velocityMin..127 &&
            nativeLoadSampleLayerForSlot(slot, note, path, layer, velocityMin, velocityMax)
    fun setChannelInstrument(channel: Int, slot: Int) {
        if (loaded && channel in 0..15 && slot in 0..3) nativeSetChannelInstrument(channel, slot)
    }
    fun setChannelPerformanceMode(channel: Int, mode: Int, splitPoint: Int) {
        if (loaded && channel in 0..15 && mode in 0..5 && splitPoint in 24..96)
            nativeSetChannelPerformanceMode(channel, mode, splitPoint)
    }
    /** Slot bit 0 = main, bit 1 = layer 2, bit 2 = layer 3, bit 3 = layer 4. */
    fun setChannelInstrumentMask(channel: Int, mask: Int) {
        if (loaded && channel in 0..15 && mask in 0..15) nativeSetChannelInstrumentMask(channel, mask)
    }
    /** Plays all selected instrument slots together for notes on this MIDI channel. */
    fun setChannelInstrumentSlots(channel: Int, vararg slots: Int) {
        val mask = slots.filter { it in 0..3 }.distinct().fold(0) { value, slot -> value or (1 shl slot) }
        if (loaded && channel in 0..15 && mask != 0) nativeSetChannelInstrumentMask(channel, mask)
    }
    /** Convenience routing for the on-screen keyboard, which uses MIDI channel 0. */
    fun setKeyboardInstrumentSlots(vararg slots: Int) = setChannelInstrumentSlots(0, *slots)
    fun setInstrumentGain(slot: Int, gain: Float) {
        if (loaded && slot in 0..3 && gain.isFinite()) nativeSetInstrumentGain(slot, gain.coerceIn(0f, 1f))
    }
    fun setChannelGain(channel: Int, gain: Float) {
        if (loaded && channel in 0..15 && gain.isFinite()) nativeSetChannelGain(channel, gain.coerceIn(0f, 1.5f))
    }
    fun loadPad(pad: Int, path: String): Boolean = loaded && nativeLoadPad(pad, path)
    fun triggerPad(pad: Int) { if (loaded) nativeTriggerPad(pad) }
    fun triggerPadQuantized(pad: Int, bpm: Int) { if (loaded && pad in 0..19 && bpm in 40..240) nativeTriggerPadQuantized(pad, bpm) }
    fun loadLoop(path: String): Boolean = loaded && nativeLoadLoop(path)
    fun setLoopPlaying(playing: Boolean) { if (loaded) nativeSetLoopPlaying(playing) }
    fun noteOn(note: Int, velocity: Int = 100) { if (loaded) nativeNoteOn(note, velocity); NativeMidiRecorder.noteOn(note, velocity) }
    fun noteOff(note: Int) { if (loaded) nativeNoteOff(note); NativeMidiRecorder.noteOff(note) }
    fun noteOnChannel(note: Int, velocity: Int, channel: Int) {
        if (loaded && channel in 0..15) nativeNoteOnChannel(note, velocity, channel)
        if (channel in 0..15) NativeMidiRecorder.noteOn(note, velocity, channel)
    }
    fun noteOffChannel(note: Int, channel: Int) {
        if (loaded && channel in 0..15) nativeNoteOffChannel(note, channel)
        if (channel in 0..15) NativeMidiRecorder.noteOff(note, channel)
    }
    fun setSustainChannel(channel: Int, enabled: Boolean) {
        if (loaded && channel in 0..15) nativeSetSustainChannel(channel, enabled)
    }
    fun setSustain(enabled: Boolean) { if (loaded) nativeSetSustain(enabled) }
    fun setModulation(vibrato: Float, tremolo: Float, master: Float) { if (loaded) nativeSetModulation(vibrato, tremolo, master) }
    fun setPerformanceControls(pitchBendSemitones: Float, modWheelAmount: Float) { if (loaded) nativeSetPerformanceControls(pitchBendSemitones, modWheelAmount) }
    fun stop() { if (loaded) nativeStop() }
}
