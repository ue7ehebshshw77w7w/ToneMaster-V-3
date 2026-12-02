# Native Android MIDI input test

This branch connects Android MIDI host input to the Oboe audio engine.

## Current implementation
- Android MidiManager device callbacks discover MIDI devices.
- Output ports on connected MIDI devices are opened as host input sources.
- MIDI Note On and Note Off messages are forwarded directly to NativeEngine.
- The Compose touch keyboard remains available as a local audio-engine check.
- The Oboe test engine currently produces a 16-voice oscillator tone; sample playback is a separate milestone.

## Device test checklist
1. Install the debug APK on an Android device with USB host/OTG support.
2. Connect a class-compliant USB MIDI keyboard using a data-capable OTG adapter.
3. Confirm Android detects the MIDI device.
4. Play and release keys; confirm notes start and stop.
5. Test chords and repeated notes.
6. Repeat after disconnect/reconnect and after reopening the app.

No latency figure is claimed until measured on physical hardware.
