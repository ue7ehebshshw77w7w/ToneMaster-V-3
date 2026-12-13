# Native tone pack download and offline storage

The native overlay now provides two separate operations:

- `NativePackDownloadManager.downloadAndInstall(...)` downloads an HTTPS ZIP into a temporary file under `cacheDir/pack_downloads`, reports transfer progress, and hands the archive to the installer.
- `NativePackImporter` validates numbered PCM16 mono/stereo WAV samples and installs them under `filesDir/instruments/<pack-name>/note_<midi>.wav`.

The temporary archive is deleted whether installation succeeds or fails. The installed WAV files are in app-private persistent storage, not Android's evictable cache. A replacement is staged and validated before the previous pack directory is swapped out. If validation or the directory swap fails, the previous pack remains in place.

At application startup, call `NativePackImporter.loadInstalled(context)` after the native library is available. It scans the permanent instrument directory and registers each installed WAV with `NativeEngine`; no network connection is needed for playback after installation.

Example call from a lifecycle coroutine or ViewModel:

```kotlin
viewModelScope.launch {
    val result = NativePackDownloadManager.downloadAndInstall(
        context = applicationContext,
        packId = catalogPack.id,
        displayName = catalogPack.name,
        downloadUrl = catalogPack.downloadUrl,
        onProgress = { fraction -> downloadProgress = fraction }
    )
    downloadStatus = result.message
}
```

The caller must supply a real HTTPS download URL from the existing tone catalogue. No catalogue endpoint or URL is hard-coded by this manager.

## Current audio-format limitation

The current Oboe JNI decoder accepts PCM16 WAV with one or two channels. Other WAV encodings are rejected rather than installed as apparently playable tones. The importer maps files named `Marker #1` through `Marker #61` to MIDI notes 24 through 84, and also accepts numbered/note-named files in the supported MIDI range.

## Limits and safety

- HTTPS only; redirects are handled by the platform HTTP connection.
- Maximum compressed download: 512 MiB.
- Maximum unpacked pack: 1 GiB.
- Maximum WAV entry: 128 MiB.
- Maximum WAV entries per ZIP: 5,000.
- ZIP paths are never used as output paths; only validated note numbers determine installed filenames.
- Failed or invalid imports do not replace the previous installed pack.
