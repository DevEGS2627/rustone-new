# Build status

The Android project now contains a PJSUA2/JFC-pjproject call bridge and a combined CI pipeline that builds the ARM64 native dependencies (OpenSSL, OpenCORE AMR-NB/WB, VisualOn AMR-WB encoder, JFC-pjproject 2.17 and PJSUA2 JNI) before assembling the APK.

Validation performed in this workspace: shell syntax check for the native build script, YAML parse for workflow files, XML parse for Android manifests/resources, and Kotlin syntax compilation of the PJSUA2 bridge against API-shaped stubs.

Not performed: actual Android Gradle build, NDK native build, APK signing, router provisioning test, SIP registration test, two-way audio test, incoming Telecom test or Samsung device test. The workspace does not have Android SDK/NDK/Gradle installed and cannot reach external build downloads.

Therefore this is a materially advanced development source package, **not a completed or verified calling application**.
