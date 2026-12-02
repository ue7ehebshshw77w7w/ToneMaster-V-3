# ToneMaster V16 → Fully Native Android Migration

Target: a native Kotlin/Jetpack Compose Android application. The V16 web app is the functional and visual reference only; it must not ship inside a WebView and must not depend on browser APIs.

## Non-negotiable architecture
- UI: Jetpack Compose native screens and controls.
- MIDI: Android `android.media.midi` API only. No Web MIDI.
- Audio: Oboe/AAudio native C++ engine only. No Web Audio, AudioContext, MediaPlayer or SoundPool for instrument/beat playback.
- Import: Android Storage Access Framework document pickers; ZIP/WAV parsing on-device.
- Persistence: app-private files plus Room/SQLite metadata; imports remain available offline.
- Scheduling: native monotonic/high-resolution audio scheduling; no browser timers for musical events.
- Distribution: Android APK/AAB from the native Gradle project.

## V16 feature parity map
1. Performance keyboard: touch keyboard, external MIDI, sustain, panic/all-notes-off, octave/range, split/dual/layer modes.
2. Instrument library: multi-instrument packs, marker/note mapping, WAV validation, sample preload/cache, integrity checks, offline storage.
3. Mixer and controls: three layers, per-layer volume, master volume, pitch bend and the single full-depth MODULATION on/off control.
4. Beats: beat-pack import, folder/loop selection, tempo, phase-continuous switching, pause/resume, 20 Beat Station pads.
5. Studio: native sequencer, tracks, quantization, recording/takes, project save/load and playback.
6. Settings/licence/help: native settings and local persistence; retain existing product/licensing behaviour where applicable.
7. Import actions: separate Import Tones and Import Beats actions; support ZIP packs and individual WAVs with clear validation/errors.

## Migration sequence and acceptance gates
- Gate A — Native project baseline: clean Gradle project, Compose navigation, storage layer, import pickers; no WebView dependency.
- Gate B — Audio: polyphonic Oboe sampler, WAV PCM/float decoding (including common 16/24/32-bit PCM), per-note sample roots, envelopes/release, voice stealing, sustain, pitch bend, modulation, mixer and effects. Stress-test sustained chords and rapid note changes.
- Gate C — MIDI: hot-plug USB/Bluetooth MIDI input, channels, velocity, sustain, pitch bend, modulation wheel, disconnect cleanup and all-notes-off. Confirm no browser MIDI code exists in shipped app.
- Gate D — Library/import: safe ZIP traversal checks, WAV metadata validation, note/marker mapping, transactional import, offline reload and corruption handling.
- Gate E — Beats/Studio: native beat playback and scheduler, 20 pads, tempo changes without pitch shift, sequencer/recording and project persistence.
- Gate F — parity and release: compare against V16 feature checklist, test on physical Android devices, run automated tests, then produce a verified APK/AAB.

## Current baseline warning
The existing native-overlay branch is a prototype, not V16 parity: its Compose screen is a reduced test UI, its sample installer is E500-specific, and the Oboe decoder currently accepts only PCM16 WAV. The current workflow still unpacks the unrelated M1 archive before applying that overlay. Do not label that APK as the V16 native app or as release-ready.
