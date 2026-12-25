# JioAirFiber / JIDU6811 provisioning notes

Target reported by the user: JIDU6811, firmware `JIO_JIDU6J11_R3.2.6`, Galaxy A23, Android 14/15.

## Implemented in this Android port

`JioProvisioningClient` ports the public JFC-RusTone provisioning flow to Kotlin:

1. Require the active network to be Wi-Fi.
2. Try `jiofiber.local.html`, Android's default IPv4 gateway, `192.168.29.1`, and `192.168.31.1`.
3. Read `http://<router>:8080/request_account` and require a non-empty `msisdn` before treating the host as a Jio voice router.
4. Generate a persistent app-specific device identity and the JFC hostname-derived device MAC value.
5. Request permanent device registration at HTTPS port 8443 using the JFC request parameters and `op_type=add`.
6. Retain the router's session cookie in memory and verify the user-entered OTP against that same router.
7. Request permanent SIP provisioning, parse the `<parm name="..." value="..."/>` XML fields, and save the resulting credentials encrypted with an Android Keystore AES-GCM key.

The TLS certificate exception is deliberately scoped to a host that resolves to a private/loopback IP and to the current Wi-Fi connection. This is necessary for the self-signed router certificate described by JFC-RusTone. It must not be generalized to public hosts or used for ordinary Internet traffic. HTTP cleartext is enabled because the JFC account-discovery endpoint is HTTP on the local router; all candidate hosts are checked to resolve to a private address before any request.

## Important identity caveat

The JFC desktop code derives the provisioning device identity from the OS hostname, and its pjproject patch emits a matching `+sip.instance`. Android does not expose a stable, user-settable hostname in the same way. This port uses a persistent app-generated identity. The native PJSIP layer must be explicitly configured with the matching RFC 5626 instance ID derived from that identity before registration. Do not assume the desktop host hash will automatically match Android's native hostname.

## Not yet complete

- JIDU6811 R3.2.6 live protocol validation. The model/firmware combination is user-reported; JFC's README describes general JioFiber/AirFiber provisioning, not a certification matrix for this exact firmware.
- JFC-pjproject 2.17 Android NDK build, OpenSSL/TLS linkage, generated PJSUA2 Java/JNI bindings, and explicit `+sip.instance` handoff.
- SIP REGISTER/digest authentication, incoming INVITE delivery, INVITE/ACK/BYE, SDP negotiation, RTP/AMR/PCMA/PCMU audio, audio focus, Bluetooth, and Android Telecom `Connection` state wiring.
- Physical call testing with this router and this Samsung firmware.

The UI intentionally does not report a call as successful while the native engine is absent. Do not use this preview for emergency calls.

## Security

The OTP is entered by the user and sent only to the router's local HTTPS endpoint. SIP credentials are not logged or shown; they are stored using a non-exportable Android Keystore AES key and AES-GCM. The pairing cookie is held only in memory. Clearing app data or reinstalling may require pairing again.

## Source and licensing

Provisioning behavior is ported from the public GPL-3.0 JFC-RusTone source. The JFC-pjproject 2.17 source archive supplied by the user is included under `native/`. Keep all upstream copyright and license notices in any derivative distribution. JFC-RusTone is community software and is not affiliated with or endorsed by Reliance Jio.
