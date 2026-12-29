# Native SoapySDR sidecar integration

The Python gateway connects to a Kotlin/JVM sidecar over IPv4 loopback only
(127.0.0.1:18765). The sidecar is responsible for native SoapySDR access and
must expose only RX operations. The shared SDR_ADAPTER_TOKEN is required on
every internal HTTP/WebSocket request and must be unique, high entropy, and
stored in a root-owned mode-0600 environment file.

## Python gateway

Set COMET_SDR_BACKEND=soapy_backend:create_backend and set SDR_ADAPTER_TOKEN
to the same secret as the sidecar. The sidecar URL defaults to
http://127.0.0.1:18765.

The gateway verifies txSupported=false and receiveOnlyEnforced=true, validates
tune bounds again, and parses the 44-byte SDRI header before repacking IQ
frames into the public gateway's existing length-prefixed JSON framing.

## Native sidecar deployment

Install the Kotlin/JVM distribution under
/opt/comet-alert/sdr-native-adapter, install the systemd unit from deploy/,
and create /etc/comet-alert/sdr-adapter.env from the example template.
Restrict the environment file to root (mode 0600), and provision the
comet-sdr account with only the required SDR device permissions.

The sidecar must bind explicitly to 127.0.0.1; do not expose port 18765 on a
LAN interface. Do not reuse the public gateway JWT as the internal token.

## Frame contract

SDRI uses network byte order and a fixed 44-byte header:
magic (uint32), version (uint8), sample format (uint8), flags (uint16),
sequence, timestampNs, centerFreqHz, sampleRateHz (four uint64 fields), and
payloadBytes (uint32). Payload alignment is enforced for CS16, CF32, and CU8.
Flag bit 0 indicates hardware overflow; bit 1 indicates retune settled.

No physical SDR hardware validation is claimed by this integration.


## Selecting the native receiver backend

The JVM sidecar selects one receive-only backend with `SDR_BACKEND`:

- `soapysdr` (default): uses `SDR_DEVICE_ARGS` and libSoapySDR.
- `rtlsdr`: uses the direct librtlsdr binding. Select a device with
  `RTLSDR_DEVICE_INDEX` (default `0`) or the stable USB serial
  `RTLSDR_SERIAL`. When both are set, the serial filter takes precedence.

The RTL-SDR adapter advertises tuner-specific frequency ranges, supported
sample-rate presets/ranges, discrete tuner gain, and CU8/CS16 receive formats.
CS16 output is signed little-endian IQ derived from librtlsdr's unsigned
interleaved CU8 stream. The adapter exposes no transmit, PTT, PA, or bias-tee
operations.

Install a compatible native `librtlsdr` shared library for the sidecar's
runtime architecture. This JVM backend is not itself an Android USB driver:
Android USB file-descriptor ownership and a target-device native build remain
separate integration and validation tasks.

The librtlsdr synchronous read call is blocking. The current adapter validates
the caller's timeout argument but cannot enforce a per-read deadline through
`rtlsdr_read_sync`; run it on the dedicated adapter worker and close the
adapter through its lifecycle owner to release the device. A partial read is
reported as a partial sample count and is not falsely labeled as a hardware
overflow.

No physical RTL-SDR hardware validation is claimed by CI.
