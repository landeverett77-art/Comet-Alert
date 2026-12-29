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

## External SDS200 Waterfall corroboration (not local hardware acceptance)

The public stevenboyd78/sdsctl repository documents a physical SDS200 LAN observation on scanner firmware 1.26.01: GST status, PWF,OK acknowledgement, and one fresh GWF text record per GWF,1,ON request. Its captured record shape is 240 lowercase hexadecimal values followed by a trailing comma. This is request/response polling, not an unsolicited push stream. The report explicitly leaves the hexadecimal scale uncalibrated and does not establish dBm/RSSI.

The same report lists observed span values from 360 kHz through 17.28 MHz; it does not establish a universal 1–50 MHz span range. It also says the scanner was manually placed in Waterfall mode, so it does not verify mode-enter or mode-exit commands, the paid upgrade key state, or a V_Screen transition caused by remote commands. SDS100 and SDS150 Waterfall operation remain unverified in that report; SDS150 is described as specification-only for the core physical matrix.

This is third-party corroboration, not raw evidence captured from the user's scanners. It may guide parser and polling design, but it does not authorize a production protocol profile or remove the fail-closed gate.

Reference: https://github.com/stevenboyd78/sdsctl/blob/main/docs/daemon-waterfall.md and https://github.com/stevenboyd78/sdsctl/blob/main/docs/advanced-protocol-research.md
## Official command specification clarification

Uniden's SDS Series Remote Command Specification V2.00 is dated 2025-07-07 and covers SDS100, SDS200, and SDS150. V2.00 is the remote-command specification revision; the separate VER response returns the scanner firmware string. Do not interpret the specification revision as a scanner firmware minimum. The specification lists JPM WF_MODE as reserved, so it does not establish a supported remote mode-enter/mode-exit sequence. Its GST section defines WF_MODE values 0 (normal), 1 (Waterfall), and 2 (menu/direct entry), and the PWF/GWF sections define type-1 displayed FFT as 240 values. The specification does not define calibrated dBm/RSSI scale.

Official Uniden V2.00 PDF: https://info.uniden.com/twiki/pub/UnidenMan4/SDS100FirmwareUpdate/SDS_Series_RemoteCommand_Specification_V2_00.pdf
## USB vendor-ID correction

Do not add VID 0x091E to a Uniden attach filter: USB ID references identify 0x091E as Garmin International. Uniden Corporation is listed under VID 0x1965, but the exact SDS100/SDS150/SDS200 product IDs, interface class/subclass/protocol, endpoint layout, and Android CDC-ACM behavior still require captures from the actual scanner units. The current code therefore relies on serial-driver discovery and runtime permission rather than a guessed device filter.

References: https://usb-ids.gowdy.us/read/UD/091e and https://www.usb-ids.gowdy.us/read/VID/1965