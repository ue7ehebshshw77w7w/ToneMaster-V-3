package com.gininda.tonemaster

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gininda.tonemaster.audio.InstrumentLayerSettings
import com.gininda.tonemaster.audio.NativeEngine
import com.gininda.tonemaster.midi.AndroidMidiInput
import com.gininda.tonemaster.ui.theme.TM
import com.gininda.tonemaster.ui.theme.ToneMasterTheme
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val statusState = mutableStateOf("Preparing native audio engine…")
    private var midiInput: AndroidMidiInput? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ToneMasterTheme {
                var status by remember { statusState }
                var activeSlots by remember { mutableStateOf(InstrumentLayerSettings.getActiveSlots(this)) }
                val gains = remember {
                    mutableStateListOf<Float>().apply {
                        repeat(4) { add(InstrumentLayerSettings.getSlotGain(this@MainActivity, it)) }
                    }
                }
                var importingSlot by remember { mutableStateOf(0) }

                val importLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    if (uri != null) {
                        val chosenSlot = importingSlot
                        status = "Importing pack into Slot ${chosenSlot + 1}…"
                        ioExecutor.execute {
                            val report = NativePackImporter.import(
                                context = this@MainActivity,
                                uri = uri,
                                displayName = "Instrument",
                                targetSlot = chosenSlot
                            )
                            runOnUiThread {
                                status = report.message
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxSize().background(TM.Bg).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("TONE", color = TM.Text, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                            Text("MASTER  /  INSTRUMENT LAYERS", color = TM.Orange, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(status, color = TM.Muted, fontSize = 11.sp, maxLines = 2, modifier = Modifier.weight(1f).padding(start = 18.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        repeat(4) { slot ->
                            Card(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = TM.Card)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text("SLOT 0${slot + 1}", color = TM.Orange, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        when (slot) {
                                            0 -> "MAIN"
                                            1 -> "BASS"
                                            2 -> "LEAD"
                                            else -> "LAYER 4"
                                        },
                                        color = TM.Text,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = slot in activeSlots,
                                            onCheckedChange = { checked ->
                                                val next = if (checked) activeSlots + slot else activeSlots - slot
                                                if (next.isEmpty()) {
                                                    status = "Keep at least one keyboard layer active"
                                                } else if (InstrumentLayerSettings.setKeyboardSlots(this@MainActivity, *next.sorted().toIntArray())) {
                                                    activeSlots = next
                                                    status = "Keyboard layers updated"
                                                }
                                            }
                                        )
                                        Text("PLAY", color = if (slot in activeSlots) TM.Blue else TM.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Text("VOLUME", color = TM.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Slider(
                                        value = gains[slot],
                                        onValueChange = { value ->
                                            gains[slot] = value
                                            NativeEngine.setInstrumentGain(slot, value)
                                        },
                                        onValueChangeFinished = {
                                            InstrumentLayerSettings.setSlotGain(this@MainActivity, slot, gains[slot])
                                        }
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    Button(
                                        onClick = {
                                            importingSlot = slot
                                            importLauncher.launch(arrayOf("*/*"))
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(13.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = TM.Blue, contentColor = Color.White)
                                    ) {
                                        Text("IMPORT PACK", fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        "Enable multiple slots to stack instruments. Import a WAV or ZIP sample pack into each slot. Your layer and volume settings are saved on this device.",
                        color = TM.Muted,
                        fontSize = 10.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        ioExecutor.execute {
            val started = NativeEngine.start()
            val bundledE500Ready = started && BundledE500Installer.ensureInstalled(this)
            val loaded = if (started) NativePackImporter.loadInstalled(this) else 0
            InstrumentLayerSettings.restore(this)
            runOnUiThread {
                if (started) {
                    midiInput = AndroidMidiInput(this).also { it.start() }
                }
                val engineStatus = if (started) "AUDIO READY · MIDI SCANNING" else "NATIVE AUDIO UNAVAILABLE"
                val packStatus = when {
                    bundledE500Ready && loaded > 0 -> " · E500 READY · $loaded samples loaded"
                    !bundledE500Ready -> " · E500 pack missing from APK"
                    else -> " · Import an instrument pack"
                }
                statusState.value = engineStatus + packStatus
            }
        }
    }

    override fun onDestroy() {
        midiInput?.close()
        midiInput = null
        ioExecutor.shutdown()
        super.onDestroy()
    }
}
