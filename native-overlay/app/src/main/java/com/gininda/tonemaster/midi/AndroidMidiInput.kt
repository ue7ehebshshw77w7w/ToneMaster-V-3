package com.gininda.tonemaster.midi

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import com.gininda.tonemaster.audio.NativeEngine
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

/**
 * USB/Bluetooth MIDI host input. Incoming note messages are forwarded directly
 * to the native Oboe engine; no Web MIDI or network connection is involved.
 */
class AndroidMidiInput(context: Context) : Closeable {
    private val manager = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
    private val handler = Handler(Looper.getMainLooper())
    private val opened = ConcurrentHashMap<String, MidiDevice>()
    private val outputPorts = ConcurrentHashMap<String, MidiDevice.MidiOutputPort>()
    private val heldNotes = ConcurrentHashMap<Int, Int>()

    private val receiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            var i = offset
            val end = offset + count
            while (i < end) {
                val status = msg[i].toInt() and 0xFF
                if (status in 0x80..0xEF && i + 2 < end) {
                    val command = status and 0xF0
                    val note = msg[i + 1].toInt() and 0x7F
                    val velocity = msg[i + 2].toInt() and 0x7F
                    val key = ((status and 0x0F) shl 8) or note
                    when {
                        command == 0x90 && velocity > 0 -> {
                            heldNotes[key] = note
                            NativeEngine.noteOn(note, velocity)
                        }
                        command == 0x80 || (command == 0x90 && velocity == 0) -> {
                            heldNotes.remove(key)
                            NativeEngine.noteOff(note)
                        }
                    }
                    i += 3
                } else {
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
        NativeEngine.start()
        manager.registerDeviceCallback(deviceCallback, handler)
        manager.devices.forEach(::openDevice)
    }

    private fun openDevice(info: MidiDeviceInfo) {
        val outputs = info.ports.filter { it.type == MidiDeviceInfo.PortInfo.TYPE_OUTPUT }
        outputs.forEach { port ->
            val key = "${info.id}:${port.portNumber}"
            if (outputPorts.containsKey(key)) return@forEach
            manager.openDevice(info, { device ->
                if (device == null) return@openDevice
                val output = device.openOutputPort(port.portNumber)
                if (output == null) {
                    device.close()
                    return@openDevice
                }
                output.connect(receiver)
                opened[key] = device
                outputPorts[key] = output
            }, handler)
        }
    }

    private fun closeDevice(id: Int) {
        val prefix = "$id:"
        outputPorts.keys.filter { it.startsWith(prefix) }.forEach { key ->
            outputPorts.remove(key)?.disconnect(receiver)
            opened.remove(key)?.close()
        }
    }

    override fun close() {
        manager.unregisterDeviceCallback(deviceCallback)
        outputPorts.keys.toList().forEach { key ->
            outputPorts.remove(key)?.disconnect(receiver)
            opened.remove(key)?.close()
        }
        heldNotes.values.toSet().forEach(NativeEngine::noteOff)
        heldNotes.clear()
    }
}
