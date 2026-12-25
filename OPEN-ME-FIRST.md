# Read this first — RusTone JioAirFiber Android port

This is a development preview for Samsung Galaxy A23 / Android 14–15 and JioAirFiber JIDU6811 R3.2.6. It is **not a tested release APK**.

## What is now in the source

- Jio Wi-Fi gateway discovery and local voice-line lookup.
- Permanent OTP pairing request/verification and encrypted local SIP credential storage.
- A combined CI workflow that builds OpenSSL, AMR-NB/AMR-WB, JFC-pjproject 2.17, PJSUA2 JNI for `arm64-v8a`, and the Android debug APK.
- A Kotlin PJSUA2 bridge that configures the Jio TLS proxy, digest credentials, Jio instance Contact parameter, IMS headers, codec priorities, registration callbacks, outgoing INVITE and audio media routing.

## What is still not verified / complete

- The combined Android native + APK workflow has not been run from this environment; no APK is included.
- The Jio provisioning sequence has not been tested on the physical JIDU6811 R3.2.6 router.
- Real SIP registration, AMR/AMR-WB negotiation, two-way audio and actual calls have not been tested.
- Incoming calls are surfaced to the open app only; incoming-call handoff to Android Telecom / Samsung Phone and reliable background reception are still unfinished.
- Samsung's exact in-call UI is not verified.

## Safe first test

1. Build the APK using the combined `.github/workflows/android.yml` workflow.
2. Install it on the Galaxy A23 and connect to the JioAirFiber Wi-Fi.
3. Use **Find JioAirFiber voice line** first. Check the displayed router host and status.
4. Do not share your OTP, phone number, serial number, SIP username or password in chat.
5. Only proceed with OTP if the router discovery response clearly identifies your fixed voice line.
6. Keep JioJoin available as a fallback. Do not use this preview for emergency calls.
