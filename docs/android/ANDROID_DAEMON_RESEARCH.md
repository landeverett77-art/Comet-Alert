# Android daemon and agent source evaluation

This note records the evaluation of the two Android repositories supplied for the Comet Alert embedded SDR work. It is an architecture/source-selection record, not a claim that either repository has been copied into the APK or tested on the Ahlo2 device.

## Decision

Keep Comet Alert's existing application-owned `SdrDaemonService`, USB host permission flow, session token, loopback IPC, and receive-only SDR adapter as the production SDR path.

Do **not** replace that path with the legacy `daemon_service` Binder service. Do **not** embed the general-purpose `adbox-agent` into the SDR process. The two projects solve different problems and carry capabilities that are not needed for receive-only SDR.

## 1. `bl4ck3gg/uia2-mcp` is archived

Repository: https://github.com/bl4ck3gg/uia2-mcp

Its current README says the project moved to https://github.com/bl4ck3gg/adbox-mcp, under `agent/`. The old repository is retained for history and its MIT-licensed source, but should not be used as the active integration target.

### Current successor inspected

Repository: https://github.com/bl4ck3gg/adbox-mcp

Agent source: https://github.com/bl4ck3gg/adbox-mcp/tree/main/agent

The successor's agent module is an Android application with `minSdk 24`, `targetSdk 35`, Java 17 source compatibility, and no declared third-party runtime dependencies in its agent Gradle file. Its build also includes source from the project's scrcpy tree.

The archived README describes a wider device agent with UI automation, a reflection evaluator capable of reaching hidden APIs, a VPN service, and a packet bridge. These are not SDR requirements. Importing the whole agent would unnecessarily expand Comet Alert's privileges, attack surface, APK responsibilities, and maintenance burden.

### Reuse boundary

Potential future use is a separate, explicitly user-authorized device diagnostics / UI automation feature, isolated from the SDR daemon and not enabled as a background control channel by default. Any reuse must be reviewed against the current successor's license and source files before copying code. No agent code is included in this PR.

## 2. `13xiaobang/daemon_service` is a platform daemon example

Repository: https://github.com/13xiaobang/daemon_service

License: Apache-2.0.

The README's build instructions require copying the project into an Android platform tree and building with `mm -B`. Its makefiles link platform components including `libbinder`, `libutils`, `libcutils`, `libnativehelper`, and Android logging libraries. It installs binaries and libraries under system paths such as `/system/bin`, `/system/lib`, and `/system/framework`.

The implementation registers a Binder service named `daemonsub.manager` through the platform service manager and joins the Binder thread pool. This is a system-image / platform-build pattern, not an ordinary third-party APK service that can be assumed to work on a locked, non-rooted retail device.

### Reuse boundary

Use it only as a conceptual reference for native process separation, callback interfaces, and Binder lifecycle. Do not import its service registration, system-path installation, or platform-linked binaries into the Comet Alert APK. Comet Alert must remain compatible with the Android application sandbox and public SDK APIs unless a separately approved device-owner / custom-ROM deployment is established.

## 3. Required Comet Alert architecture

The production path remains:

1. Android USB host API obtains explicit user-granted permission and retains the `UsbDeviceConnection`.
2. The app-owned foreground `SdrDaemonService` runs in its dedicated process.
3. A driver-specific JNI layer wraps the already-authorized USB file descriptor for libusb and binds only to the selected SDR driver.
4. The native SoapySDR adapter exposes RX capabilities, validated tuning, and IQ reads only.
5. The internal IPC endpoint binds to loopback and requires the per-session random token.
6. The gateway remains authenticated and TLS-protected; it independently enforces receive-only policy and validates device capabilities.

The JNI/driver layer is still hardware-specific. Stock SoapySDR drivers must not be assumed to accept an Android USB file descriptor. The bootstrap therefore continues to require explicit driver and JNI source inputs.

## 4. Security and scope requirements

- No TX, PTT, PA, or bias-tee operations in the Android adapter or its IPC protocol.
- No general-purpose shell, hidden-API reflection, VPN, or packet-forwarding capability in the SDR daemon.
- No externally reachable unauthenticated daemon socket; internal IPC is loopback-only and token-protected.
- Keep USB permission user-mediated and close the connection/descriptor on service shutdown.
- Keep UI automation, if ever added, as a separate opt-in diagnostics component with its own permission and user-visible lifecycle.
- Do not claim hardware validation until the chosen SDR, Android USB path, JNI bridge, and native driver have been exercised on a physical device.

## Source links

- Archived UI automation project: https://github.com/bl4ck3gg/uia2-mcp
- Maintained successor agent: https://github.com/bl4ck3gg/adbox-mcp/tree/main/agent
- Legacy platform Binder daemon: https://github.com/13xiaobang/daemon_service
- Comet Alert native SDR adapter: https://github.com/landeverett77-art/Comet-Alert/tree/integration/soapy-native-adapter-ipc/sdr-native-adapter
- Comet Alert Android embedded SDR runtime: https://github.com/landeverett77-art/Comet-Alert/tree/integration/android-embedded-sdr-runtime/app/src/main/java/com/example/cometalert/sdr/embedded
