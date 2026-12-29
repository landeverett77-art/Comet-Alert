# Remote-SDR reference and integration boundary

## Repository and source findings

The user's `landeverett77-art/Remote-SDR` repository is a public fork of
`F1ATB/Remote-SDR`. Its current `master` tree contains only `README.md` and
`LICENSE`; the actual v5.02 source is distributed as a release ZIP asset,
not as files in that branch.

- User fork: https://github.com/landeverett77-art/Remote-SDR
- Upstream: https://github.com/F1ATB/Remote-SDR
- Source release: https://github.com/F1ATB/Remote-SDR/releases/tag/v5.02s
- Source asset: `v5.02_Remote_SDR_Source_2022_June.zip` (1,630,257 bytes;
  published 2022-06-14)
- Upstream documentation: https://f1atb.fr/remote-sdr-v5-2/

A second source candidate, `F5OEO/Remote-SDR-Tezuka`, contains a substantially
larger 227-entry source tree. Its README explicitly says that this fork is
optimized to run only on the Pluto embedded platform; residual RTL-SDR and
HackRF files in that tree must not be interpreted as supported hardware in
that fork. Its RX flowgraphs are useful as GNU Radio / SoapySDR reference
implementations, not as a drop-in Android library.

## Verified receiver-side implementation details

The Tezuka source contains generated GNU Radio Python receive flowgraphs for
RTL-SDR, HackRF, SDRplay and Pluto. The RTL-SDR flowgraph uses SoapySDR's
`driver=rtlsdr` source and exposes tunable sample rate, center frequency,
gain, fine frequency offset, modulation selection, squelch and filter widths.
The receiver graph produces a 2048-point log-power FFT stream and audio.

The reference server architecture is Linux-hosted:

- GNU Radio flowgraphs publish local TCP streams (the checked-in RTL receive
  flowgraph uses localhost ports 9001 and 9002).
- The Node.js server exposes receiver audio and spectrum routes
  (`/RXaudio` and `/RXspectra`) and uses Socket.IO for control/status.
- The browser client consumes spectrum/audio streams and sends receiver
  tuning and mode parameters over Socket.IO.
- The browser-side receiver mode list includes LSB, USB, AM, NBFM, WBFM,
  CW-LSB and CW-USB. Actual frequency limits depend on the selected SDR and
  its RF front-end.

These are reference protocol observations from the Tezuka fork's checked-in
files, not a verified contract for the separately packaged F1ATB v5.02 source
release. The Tezuka fork is not a supported substitute for the original
multi-device server.

## Comet Alert integration boundary

Remote-SDR is an external Linux SDR processing service, not an Android SDK
library and not a native Android USB driver. Comet Alert should use a small,
versioned, authenticated receive-only gateway between the Android app and
the Linux host. The gateway should normalize device discovery, capability
ranges, receiver state, spectrum frames and audio transport instead of making
the Android UI speak the legacy browser protocol directly.

Recommended staged integration:

1. Define a receive-only transport contract and capability model per SDR.
2. Implement a gateway adapter for the selected Linux GNU Radio / SoapySDR
   receiver backend.
3. Stream timestamped FFT frames and optional audio over an authenticated
   TLS WebSocket (or equivalent bounded streaming transport).
4. Map tune, sample-rate, gain, bandwidth, squelch and demodulation requests
   through validated per-device limits.
5. Add connection lifecycle, reconnect, backpressure, stale-frame detection
   and explicit hardware-not-connected states.
6. Add tests using recorded IQ/FFT fixtures before testing physical hardware.

Keep Comet Alert's existing radio categories exactly HF, VHF, UHF, FM and RF.
Treat the backend's AM, SSB, CW, NBFM and WBFM demodulators as modulation modes,
not as additional band categories. Never advertise a frequency range unless
the connected device and its front-end report that capability.

## Security and scope constraints

The reference Node.js server opens HTTP port 80 and HTTPS port 443, configures
wildcard CORS, and uses a self-signed certificate path. It also contains
transmit-related Socket.IO handlers, TX flowgraphs and transmitter controls.
Do not expose this server directly to the public internet or embed its
legacy server/browser bundle unchanged in the Android application.

A Comet Alert adapter must:
- expose receive-only operations and reject all transmit/TX-mode requests;
- use authenticated, trusted TLS with restricted origins and network access;
- avoid shipping default/shared access keys or self-signed trust bypasses;
- validate frequency, sample rate, gain and bandwidth against device-specific
  capabilities before forwarding commands;
- keep audio and IQ/spectrum processing off the Android main thread.

No transmitter functionality is part of this Comet Alert integration.

## Licensing and implementation status

The Remote-SDR sources identify GNU GPL v3. Preserve the full corresponding
license, copyright notices and source-offer obligations for any copied or
modified GPL-covered files. Review the exact source release and its complete
dependency licenses before redistribution.

Comet Alert currently retains Remote-SDR reference documentation and related
receiver prototypes. This investigation identified usable receiver flowgraph
patterns and the legacy transport shape, but it did not import the upstream
source ZIP, bundle the Tezuka fork, implement a gateway/client, or verify
hardware operation. No native Android RTL-SDR backend or live Remote-SDR
connection is claimed.
