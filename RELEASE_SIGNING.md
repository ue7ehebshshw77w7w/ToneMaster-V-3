# ToneMaster V3 release signing

The GitHub Android workflow now supports a real owner-controlled Android signing key. Until configured, it deliberately falls back to the Android debug key and labels the output as a debug-signed test artifact. Do not distribute that fallback as the final production release.

## Create and protect the keystore
Generate one private keystore using Android Studio's Generate Signed Bundle/APK flow or keytool. Example on a trusted computer:

    keytool -genkeypair -v -keystore tonemaster-release.jks -keyalg RSA -keysize 4096 -validity 10000 -alias tonemaster

Use a strong unique password. Keep at least two secure offline backups. Never commit the keystore, upload it to a public repository, send it in chat, or place its passwords in source code. Losing the keystore can prevent updates to the installed app.

## Configure GitHub Actions secrets
In the repository, open Settings → Secrets and variables → Actions → New repository secret. Add:
- TM_RELEASE_KEYSTORE_BASE64: base64-encoded contents of tonemaster-release.jks
- TM_RELEASE_STORE_PASSWORD: keystore password
- TM_RELEASE_KEY_ALIAS: tonemaster (or the alias selected during generation)
- TM_RELEASE_KEY_PASSWORD: key password

To create the Base64 value on Linux/macOS:

    base64 -w 0 tonemaster-release.jks

On macOS, if -w is unsupported:

    base64 tonemaster-release.jks | tr -d '\n'

Do not paste secret values into chat or commit them. GitHub masks configured secrets in workflow logs.

## Release process
1. Configure all four secrets before starting a production release.
2. Push/dispatch the Android workflow.
3. Confirm the workflow reports production signing rather than debug fallback.
4. Download and install the APK on a test Android device; verify package ID, version code, app launch, MIDI, audio and upgrade installation.
5. Preserve the same keystore for every future update.
6. Only publish after device testing and legal/licensing checks are complete.

The Android workflow can prove that the package builds and is signed. It cannot replace physical-device audio, USB MIDI, performance, payment, or upgrade testing.
