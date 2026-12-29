# Comet Alert receive-only SDR gateway contract v1

This contract is the boundary between the Android application and a trusted
Linux-hosted SDR receiver. It is intentionally independent of the legacy
Remote-SDR Socket.IO protocol. A server adapter is still required; this
document and the Android client do not claim a live backend is deployed.

## Transport and security

- Use WebSocket over trusted TLS only: `wss://` (or an `https://` URL that
  OkHttp upgrades to WebSocket).
- Authenticate with an individual bearer token in the HTTP upgrade request.
- The gateway must validate token scope, device access, origin and rate limits.
- Never disable certificate validation or trust arbitrary/self-signed
  certificates in the Android client.
- Keep receiver processing and stream buffering on the Linux host.
- This contract has no transmit operation. Unknown message types, including
  transmit-related types, must be rejected by the server.

The client sends a hello message after connection:

```json
{"type":"hello","protocol":"comet-alert-rx/1"}
```

## Server-to-client messages

The server must publish device capabilities before enabling tuning. Capability
values are authoritative for the attached device and its current front-end.

```json
{
  "type":"device.capabilities",
  "deviceId":"rtl-01",
  "minimumFrequencyHz":24000000,
  "maximumFrequencyHz":1766000000,
  "sampleRatesHz":[1024000,2048000],
  "supportedModulations":["AM","NFM","WFM"],
  "maximumFftBins":8192
}
```

Spectrum frames use linear bin ordering and dB values:

```json
{
  "type":"rx.spectrum",
  "deviceId":"rtl-01",
  "timestampEpochMs":1798500000000,
  "centerFrequencyHz":100100000,
  "sampleRateHz":2048000,
  "binsDb":[-92.0,-90.5,-88.2]
}
```

The server should also publish `rx.state`, `device.status` and structured
`error` messages. Frames must carry timestamps; clients should mark data
stale when frames stop arriving rather than displaying old spectrum as live.

## Client-to-server receive commands

Tune:

```json
{
  "type":"rx.tune",
  "deviceId":"rtl-01",
  "band":"FM",
  "frequencyHz":100100000,
  "sampleRateHz":2048000,
  "modulation":"WFM",
  "bandwidthHz":180000,
  "gainDb":24.0,
  "squelchDb":-70.0
}
```

Start and stop receiver streaming:

```json
{"type":"rx.start","deviceId":"rtl-01"}
{"type":"rx.stop","deviceId":"rtl-01"}
```

Optional tune fields may be omitted. The server must independently validate
all requested values against current device capabilities; client-side
validation is defense in depth, not an authorization boundary.

## Application rules

- Preserve radio band categories exactly: HF, VHF, UHF, FM and RF.
- AM, NFM, WFM, USB, LSB and CW are modulation names, not band categories.
- Never infer device support from a model label or a generic SDR product page.
- Do not show gain, bandwidth, sample rate, modulation or frequency ranges
  unless reported by the connected backend.
- No capability response means tuning is unavailable.
- Disconnect, authorization failure, unsupported capability and stale frames
  must have distinct UI states.
- No TX, PTT, transmit power or transmitter configuration is part of this API.

## Implementation status

The Android-side typed contract, TLS WebSocket transport and capability
validator are implemented in this branch. Unit tests cover capability range,
sample-rate, modulation, device identity, bandwidth and plaintext-transport
rejection. The Linux gateway adapter, server-side authorization and live SDR
hardware validation remain outstanding.
