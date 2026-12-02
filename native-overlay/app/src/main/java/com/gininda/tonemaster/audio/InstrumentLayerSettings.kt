package com.gininda.tonemaster.audio

import android.content.Context

/**
 * Persists instrument-slot routing and per-slot gain for the native keyboard engine.
 * MIDI channel 0 is the on-screen keyboard. External MIDI channels can be configured separately.
 */
object InstrumentLayerSettings {
    private const val PREFS_NAME = "tonemaster_instrument_layers"
    private const val KEY_CHANNEL_PREFIX = "channel_mask_"
    private const val KEY_GAIN_PREFIX = "slot_gain_"

    fun setActiveSlots(context: Context, channel: Int, slots: Set<Int>): Boolean {
        if (channel !in 0..15 || slots.isEmpty() || slots.any { it !in 0..3 }) return false
        val mask = slots.distinct().fold(0) { result, slot -> result or (1 shl slot) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_CHANNEL_PREFIX + channel, mask).apply()
        NativeEngine.setChannelInstrumentMask(channel, mask)
        return true
    }

    fun setKeyboardSlots(context: Context, vararg slots: Int): Boolean =
        setActiveSlots(context, 0, slots.toSet())

    fun setSlotGain(context: Context, slot: Int, gain: Float): Boolean {
        if (slot !in 0..3 || !gain.isFinite()) return false
        val safeGain = gain.coerceIn(0f, 1f)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_GAIN_PREFIX + slot, safeGain).apply()
        NativeEngine.setInstrumentGain(slot, safeGain)
        return true
    }

    fun getActiveSlots(context: Context, channel: Int = 0): Set<Int> {
        if (channel !in 0..15) return setOf(0)
        val mask = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_CHANNEL_PREFIX + channel, 1)
        return (0..3).filter { (mask and (1 shl it)) != 0 }.toSet().ifEmpty { setOf(0) }
    }

    fun getSlotGain(context: Context, slot: Int): Float {
        if (slot !in 0..3) return 1f
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_GAIN_PREFIX + slot, 1f).coerceIn(0f, 1f)
    }

    /** Call after NativeEngine.start() and after loading the installed sample packs. */
    fun restore(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        for (channel in 0..15) {
            val mask = prefs.getInt(KEY_CHANNEL_PREFIX + channel, 1)
            NativeEngine.setChannelInstrumentMask(channel, mask.coerceIn(0, 15))
        }
        for (slot in 0..3) {
            val gain = prefs.getFloat(KEY_GAIN_PREFIX + slot, 1f)
            NativeEngine.setInstrumentGain(slot, gain.coerceIn(0f, 1f))
        }
    }
}
