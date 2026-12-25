# RusTone Android — JioAirFiber JIDU6811 port

Target device: Samsung Galaxy A23 (ARM64), Android 14 / One UI 6 and Android 15 / One UI 7.
Target router reported by the user: JioAirFiber JIDU6811, firmware `JIO_JIDU6J11_R3.2.6`.

This repository is an Android port in progress, not a finished softphone. It now contains a real Kotlin implementation of the JFC-RusTone local router discovery and permanent OTP provisioning flow, plus encrypted local credential storage and an Android Telecom integration boundary.

## What works in this source tree

- Native Android/Compose application shell.
- Wi-Fi-only Jio gateway discovery using `jiofiber.local.html`, the active default gateway, and Jio's documented fallback addresses.
- Router voice-line lookup through `/request_account` on port 8080.
- Permanent device registration request and OTP verification through the local router HTTPS service on port 8443.
- JFC hostname-derived device identity parameters.
- SIP XML parsing and encrypted Android Keystore storage of credentials.
- Telecom `PhoneAccount` / `ConnectionService` registration boundary.
- GitHub Actions workflow for an automated debug APK build.

## What is not yet a working feature

- The call button is intentionally marked as pending. `SipCallBridge` is still a stub.
- The uploaded JFC-pjproject 2.17 tree is included under `native/`, but it has not yet been built for Android or linked to Kotlin through PJSUA2/JNI.
- No SIP REGISTER, incoming INVITE, RTP audio, codec negotiation, or real call has been verified.
- Samsung's exact in-call UI and call-account visibility must be tested on the Galaxy A23. Android Telecom provides the integration API; Samsung firmware controls the final UI.
- The exact JIDU6811 R3.2.6 provisioning flow has not yet been tested on the user's router.

Do not use this preview for emergency calls.

## Build the Android shell

Requirements: JDK 17, Android SDK Platform 35, Build Tools 35.0.0, Gradle 8.9.

```bash
cd android
gradle --no-daemon :app:assembleDebug
```

APK output: `android/app/build/outputs/apk/debug/app-debug.apk`.

Alternatively, push the repository to GitHub and run **Actions → Android APK → Run workflow**. The workflow installs JDK/Android SDK/Gradle and uploads a debug APK artifact.

## JFC-pjproject source

The user-provided JFC-pjproject 2.17 source archive is included in `native/JFC-pjproject-jfc-rustone-2.17.zip`. Its Jio-specific `+sip.instance` patch is present in `pjsip/src/pjsua-lib/pjsua_acc.c`. Android support must be built with the 2.17 `configure-android` path (not the newer 2.18-only CMake recipe). See `docs/JIOAIRFIBER-JIDU6811.md` for the required native integration work and identity caveat.

## Samsung integration

The app registers a managed `PhoneAccount` with `CAPABILITY_CALL_PROVIDER` and a `ConnectionService`. This is the supported Android Telecom integration point for a third-party VoIP provider. It does not replace the SIM service or guarantee Samsung's precise in-call screen. Calls must be connected to a real SIP engine before enabling the dial action.

## Privacy and network security

The provisioning client sends requests only to the current Wi-Fi's private router candidates. Jio's local HTTPS endpoint uses a self-signed certificate; the custom trust manager is scoped to private/loopback-resolving hosts and is not used for public Internet endpoints. The local account lookup endpoint is HTTP, so Android cleartext is enabled for this application; keep all requests constrained to the private router as implemented. Credentials are encrypted using Android Keystore AES-GCM and never logged.

## License

The upstream RusTone/JFC-RusTone code is GPL-3.0. The supplied JFC-pjproject source retains its own upstream license and third-party notices. Preserve all notices and comply with codec patent/licensing obligations before distributing binaries.
