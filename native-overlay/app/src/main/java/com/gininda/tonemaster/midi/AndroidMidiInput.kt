package com.gininda.tonemaster.midi

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import com.gininda.tonemaster.audio.NativeEngine
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

/**
 * Native Android MIDI host input. USB/Bluetooth MIDI notes are forwarded
 * directly to the Oboe engine; this path does not use browser Web MIDI.
 */
class AndroidMidiInput(context: Context) : Closeable {
    private val manager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val handler = Handler(Looper.getMainLooper())
    private val opened = ConcurrentHashMap<String, MidiDevice>()
    private val outputPorts = ConcurrentHashMap<String, MidiOutputPort>()
    private val openingPorts = ConcurrentHashMap.newKeySet<String>()
    private val heldNotes = mutableSetOf<Int>()
    private val sustainedChannels = mutableSetOf<Int>()
    @Volatile private var pitchBendSemitones = 0f
    @Volatile private var modWheel = 0f
    private val noteLock = Any()
    @Volatile private var closed = false

    private val receiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            var i = offset
            val end = offset + count
            while (i < end) {
                val status = msg[i].toInt() and 0xFF
                if (status in 0x80..0xEF) {
                    val command = status and 0xF0
                    val messageLength = if (command == 0xC0 || command == 0xD0) 2 else 3
                    if (i + messageLength > end) break

                    val channel = status and 0x0F
                    val d1 = msg[i + 1].toInt() and 0x7F
                    val d2 = if (messageLength == 3) msg[i + 2].toInt() and 0x7F else 0
                    if (command == 0x80 || command == 0x90) {
                        val note = d1
                        val channelNote = (channel shl 7) or note
                        val isNoteOn = command == 0x90 && d2 > 0
                        synchronized(noteLock) {
                            if (isNoteOn) {
                                val added = heldNotes.add(channelNote)
                                val alreadyPlaying = heldNotes.any { it != channelNote && (it and 0x7F) == note }
                                if (added && !alreadyPlaying) NativeEngine.noteOnChannel(note, d2, channel)
                                else if (!added) NativeEngine.noteOnChannel(note, d2, channel)
                            } else {
                                heldNotes.remove(channelNote)
                                if (heldNotes.none { (it and 0x7F) == note && (it shr 7) == channel }) {
                                    NativeEngine.noteOffChannel(note, channel)
                                }
                            }
                        }
                    } else if (command == 0xB0) {
                        when (d1) {
                            1 -> { modWheel = d2 / 127f; NativeEngine.setPerformanceControls(pitchBendSemitones, modWheel) }
                            64 -> synchronized(noteLock) {
                                val enabled = d2 >= 64
                                if (enabled) sustainedChannels.add(channel) else sustainedChannels.remove(channel)
                                NativeEngine.setSustainChannel(channel, enabled)
                            }
                            120, 123 -> synchronized(noteLock) {
                                sustainedChannels.remove(channel)
                                NativeEngine.setSustainChannel(channel, false)
                                val notes = heldNotes.filter { (it shr 7) == channel }.map { it and 0x7F }.toSet()
                                notes.forEach { NativeEngine.noteOffChannel(it, channel) }
                                heldNotes.removeAll { (it shr 7) == channel }
                            }
                        }
                    } else if (command == 0xE0) {
                        val bend14 = d1 or (d2 shl 7)
                        pitchBendSemitones = ((bend14 - 8192) / 8192f) * 2f
                        NativeEngine.setPerformanceControls(pitchBendSemitones, modWheel)
                    }
                    i += messageLength
                } else {
                    // Ignore system, real-time and stray data bytes.
                    i++
                }
            }
        }
    }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) = openDevice(info)
        override fun onDeviceRemoved(info: MidiDeviceInfo) = closeDevice(info.id)
    }

    fun start() {
        if (closed) return
        NativeEngine.start()
        val midiManager = manager ?: return
        midiManager.registerDeviceCallback(deviceCallback, handler)
        midiManager.devices.forEach(::openDevice)
    }

    private fun openDevice(info: MidiDeviceInfo) {
        val midiManager = manager ?: return
        info.ports.filter { it.type == MidiDeviceInfo.PortInfo.TYPE_OUTPUT }.forEach { port ->
            val key = "${info.id}:${port.portNumber}"
            if (!openingPorts.add(key) || outputPorts.containsKey(key)) return@forEach
            midiManager.openDevice(info, object : MidiManager.OnDeviceOpenedListener {
                override fun onDeviceOpened(device: MidiDevice?) {
                    openingPorts.remove(key)
                    if (device == null) return
                    if (closed) {
                        device.close()
                        return
                    }
                    val output = device.openOutputPort(port.portNumber)
                    if (output == null) {
                        device.close()
                        return
                    }
                    try {
                        output.connect(receiver)
                        opened[key] = device
                        outputPorts[key] = output
                    } catch (_: Exception) {
                        output.close()
                        device.close()
                    }
                }
            }, handler)
        }
    }

    private fun closeDevice(id: Int) {
        val prefix = "$id:"
        openingPorts.removeIf { it.startsWith(prefix) }
        val removedAny = outputPorts.keys.any { it.startsWith(prefix) }
        outputPorts.keys.filter { it.startsWith(prefix) }.forEach { key ->
            outputPorts.remove(key)?.let { port ->
                try { port.disconnect(receiver) } catch (_: Exception) { }
                port.close()
            }
            opened.remove(key)?.close()
        }
        if (removedAny) releaseAllHeldNotes()
    }

    override fun close() {
        if (closed) return
        closed = true
        manager?.unregisterDeviceCallback(deviceCallback)
        outputPorts.keys.toList().forEach { key ->
            outputPorts.remove(key)?.let { port ->
                try { port.disconnect(receiver) } catch (_: Exception) { }
                port.close()
            }
            opened.remove(key)?.close()
        }
        releaseAllHeldNotes()
        openingPorts.clear()
    }

    /**
     * The current receiver is shared by connected MIDI output ports, so a device
     * removal cannot identify which port owned each held note. Clear all held
     * notes on removal/close rather than risk leaving a stuck note sounding.
     */
    private fun releaseAllHeldNotes() {
        synchronized(noteLock) {
            val channels = heldNotes.map { it shr 7 }.toSet() + sustainedChannels
            channels.forEach { channel ->
                NativeEngine.setSustainChannel(channel, false)
                heldNotes.filter { (it shr 7) == channel }
                    .map { it and 0x7F }
                    .toSet()
                    .forEach { NativeEngine.noteOffChannel(it, channel) }
            }
            heldNotes.clear()
            sustainedChannels.clear()
        }
    }
}
