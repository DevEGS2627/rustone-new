# RusTone Android — JioAirFiber JIDU6811 port

Target: Samsung Galaxy A23 (ARM64), Android 14 / One UI 6 and Android 15 / One UI 7. Router target reported by the user: JioAirFiber JIDU6811, firmware R3.2.6.

This is an engineering preview, not a validated phone replacement. It contains the Compose provisioning UI, Jio router discovery/pairing client, encrypted credential storage, Android Telecom registration, and a PJSUA2 Android library build pipeline. The current calling bridge initializes PJSUA2, configures a Jio TLS proxy account and attempts outgoing calls. It is experimental and has not been compiled or tested against the actual router. Incoming calls are not yet bridged into Android Telecom, and the Samsung native in-call experience is not complete.

## Build in CI

The combined workflow `.github/workflows/android.yml` builds JFC-pjproject 2.17 for `arm64-v8a`, generates PJSUA2 Java/JNI bindings, includes the resulting `:pjsua2` Android library in the app, builds the debug APK, and uploads it as an Actions artifact. It uses JDK 17, Android NDK 27.2, Android API 35 and OpenSSL 3.3.2.

To build locally, install JDK 17, Android SDK Platform 35, Build Tools 35.0.0, NDK 27.2.12479018, SWIG, make, perl, unzip, and OpenSSL 3.3.2 built for Android arm64. Set `ANDROID_NDK_ROOT`, `OPENSSL_DIR`, and `JAVA_HOME`, then run `scripts/build-jfc-pjproject-android.sh` before `gradle :app:assembleDebug`.

## What is not verified

- The PJSUA2 native artifacts have not been compiled in this environment.
- The Kotlin `SipCallBridge` now uses PJSUA2 for SIP account creation, registration callbacks, outgoing INVITE and media connection. It still needs robust incoming-call-to-Telecom wiring and lifecycle hardening.
- Jio provisioning requests and identity values have not been tested on the physical JIDU6811 R3.2.6 router.
- Incoming-call background behavior, audio routing, Bluetooth, AMR/AMR-WB negotiation and real calls are not verified.

Do not use this preview for emergency calls. Keep JioJoin available as a fallback.
