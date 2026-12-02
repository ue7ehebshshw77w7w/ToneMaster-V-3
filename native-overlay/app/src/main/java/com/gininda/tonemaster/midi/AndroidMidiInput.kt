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

                    if (command == 0x80 || command == 0x90) {
                        val note = msg[i + 1].toInt() and 0x7F
                        val velocity = msg[i + 2].toInt() and 0x7F
                        val channelNote = ((status and 0x0F) shl 7) or note
                        val isNoteOn = command == 0x90 && velocity > 0
                        synchronized(noteLock) {
                            if (isNoteOn) {
                                val added = heldNotes.add(channelNote)
                                val alreadyPlaying = heldNotes.any {
                                    it != channelNote && (it and 0x7F) == note
                                }
                                if (added && !alreadyPlaying) {
                                    NativeEngine.noteOn(note, velocity)
                                } else if (!added) {
                                    NativeEngine.noteOn(note, velocity)
                                }
                            } else {
                                heldNotes.remove(channelNote)
                                if (heldNotes.none { (it and 0x7F) == note }) {
                                    NativeEngine.noteOff(note)
                                }
                            }
                        }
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
        outputPorts.keys.filter { it.startsWith(prefix) }.forEach { key ->
            outputPorts.remove(key)?.let { port ->
                try { port.disconnect(receiver) } catch (_: Exception) { }
                port.close()
            }
            opened.remove(key)?.close()
        }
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
        synchronized(noteLock) {
            heldNotes.map { it and 0x7F }.toSet().forEach(NativeEngine::noteOff)
            heldNotes.clear()
        }
        openingPorts.clear()
    }
}
