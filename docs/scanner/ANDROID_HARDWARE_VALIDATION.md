# SDS Waterfall and Android hardware validation

## Safety and evidence policy

Waterfall is fail-closed until a per-model protocol profile is populated from raw scanner or Sentinel v2.00+ traces. The application must not infer command tokens, parameter order, range limits, paid-key state, sweep encoding, or unsolicited/polled behavior.

A protocol profile must identify the exact model, scanner firmware, paid Waterfall key activation evidence, raw trace reference, command/response bytes, and measured parameter bounds. Never copy one model's values to another model without its own trace evidence.

## Required per-model protocol capture

| Item | SDS100 | SDS150 | SDS200 |
|---|---|---|---|
| Firmware VER response >= 2.00 | Not verified | Not verified | Not verified |
| Paid Waterfall key active | Not verified | Not verified | Not verified |
| Enter/exit tokens | Not verified | Not verified | Not verified |
| GSI/PSI V_Screen transition | Not verified | Not verified | Not verified |
| Span values and units | Not verified | Not verified | Not verified |
| Center frequency RF limits | Not verified | Not verified | Not verified |
| Step/gain/marker arguments | Not verified | Not verified | Not verified |
| Sweep bin count and scale | Not verified | Not verified | Not verified |
| Unsolicited vs polled frames | Not verified | Not verified | Not verified |
| ERR response when key absent | Not verified | Not verified | Not verified |

No model-specific UHF/SHF coverage claim is made for SDS150 pending a verified manufacturer band plan and scanner trace.

## Android hardware matrix

| Test | Current implementation / status |
|---|---|
| USB attach VID/PID and CDC-ACM descriptors | Capture from each physical unit required; no VID/PID allow-list inferred |
| Cold plug-in and scanner reboot permission flow | Runtime permission code exists; physical test pending |
| Android USB attach intent filter | Not implemented; verify descriptors first |
| SAF document-tree .hpd/.cfg read/write | Current UI only imports a selected document read-only; tree transaction not implemented |
| Atomic write and backup/rollback through DocumentFile | Not implemented |
| Wi-Fi Network-bound UDP socket | Not implemented |
| MulticastLock | Not implemented; add only if discovery requires multicast |
| RTSP/RTP playback through AudioTrack/ExoPlayer | Not implemented; current path decodes and records WAV |
| Foreground media/connected-device service | Not implemented |
| RTSP keepalive and >15-minute soak | Not implemented |
| Wi-Fi toggle / scanner unplug reconnect | Not implemented |
| Real-device Android test matrix | Pending physical hardware |

## Capture template

For every model, record: model string from MDL, raw VER response, raw GSI/PSI XML before/after mode entry, every command and complete response, scanner key/license display state, firmware build, center/span/step/gain/marker values, packet timestamps and lengths, frame payload, and exit/scan restoration trace. Redact serial numbers, account identifiers, and credentials before committing logs.

## Release gate

Do not mark Waterfall verified or enable its command adapter until the protocol profile is backed by per-model traces and the Android hardware matrix has been run. CI/unit tests are not substitutes for physical scanner validation.
