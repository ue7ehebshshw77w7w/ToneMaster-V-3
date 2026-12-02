# ToneMaster audio bank system

## Prepared content bundle

`ToneMaster_Banks_v1.zip` is prepared outside this repository from the audio archives present in the saved Library. It contains:

- 36 named beat banks and 257 loops from BraTee Beat Parts 1–4 of 6.
- Mono 44.1 kHz PCM16 WAV loops, converted from the supplied MP3 files without time-stretching or pitch-shifting.
- 12 USIZO LWAMI percussion/FX one-shots.
- One Marker #37 WAV retained only as a single-note reference, not treated as a complete keyboard instrument.

Beat Parts 5 and 6 were not present in the saved Library when the bundle was prepared. The nine previously referenced full pitched-tone ZIPs were also unavailable, so this bundle does not claim to include those keyboard instruments.

## Bundle structure

```text
manifest.json
README.md
beats/
  <bank-id>/
    1.wav
    2.wav
    ...
percussion_fx/
  USIZO_LWAMI_FL_Mobile_Samples/
reference_samples/
  marker_37_single_note.wav
```

`manifest.json` records each beat bank's display name, inferred BPM, available loop numbers, durations, audio format and originating archive part. Missing loop positions remain missing rather than being replaced with another audio file.

## Android install path

The private library installer accepts an authenticated catalogue pack with kind `beat`. It extracts the bundle into app-private storage and publishes:

- `filesDir/beats/<bank-id>/loop_N.wav` for each numbered loop.
- `filesDir/beats/pad_01.wav` through the installed percussion one-shots, plus `pad_catalog.json`.
- `filesDir/beats/bank_index.csv` for the bank catalogue.

`NativeBeatImporter` discovers only banks with valid numbered loops. `NativeBeatBankPanel` displays the banks and loop positions 1–15, with unavailable positions disabled. The performance screen loads only the selected loop.

Bank BPM is read from a plausible two- or three-digit suffix in the bank folder name. Selecting a bank updates the quantize/sequencer BPM control. The loop itself is played at its original sample rate; the tempo control does not resample, time-stretch or retune the loop.

The native loop loader stops the active playback on the audio callback before releasing the old PCM buffer, so switching through many loops does not permanently retain every previous loop in memory.

## Publishing and rights

The archive is a prepared upload asset; it is not embedded in the APK and has not yet been published to the private Supabase catalogue. Publish it as one private `beat` pack after confirming the source permissions. The existing Android installer expects the catalogue entry, authenticated signed-download endpoint and matching SHA-256 value.

Do not import these assets from the customer Main App. Publishing, pack management and ownership checks remain owner/admin-side operations.