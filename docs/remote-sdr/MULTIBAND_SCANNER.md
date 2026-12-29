# Multi-band IQ scanner

The Android DSP layer consumes normalized complex IQ frames from a receive-only
wireless SDR gateway through the `RemoteIqSource` interface.

## Emergency scan preset

`northwesternOntarioEmergencyScanBank()` is intentionally a single-channel preset:
CB Channel 9 at 27.065 MHz, AM demodulation, −46 dBFS squelch, priority 0.
It does not include CB Channel 19, Marine Channel 16, or Weatheradio WX1.

## Scan controls and receiver scope

The emergency preset is a one-channel preset (CB Channel 9 only); it does
not constrain the general dashboard scan control or the scanner's configurable
channel list. General RF scanning must be supplied the full configured channel
set, and the wireless SDR source scans its supported passband windows. The
MediaTek FM receiver is a separate narrowband 76–108 MHz input and modem
telemetry is status data, not an RF/IQ receiver.

The dashboard's existing Scan/Pause control currently operates Bluetooth LE
proximity discovery only. Its scan lifecycle is independent of the selected
HF/VHF/UHF/FM/RF display category, but it does not itself start the RF scanner.
The SDS200 controls are a separate receiver integration. Do not label BLE
discovery or modem telemetry as broadband RF scanning. A unified multi-input
RF scan button still requires wiring the dashboard to the RF scanner and
coordinating each receiver's actual capabilities and availability.

## Processing

- Channels are grouped into passband windows and tuned with the injected
  `RemoteIqSource.tune` operation. The scanner requests 2.048 MSPS and waits
  for settled, non-overflow frames before evaluating channels.
- Per-channel squelch measurement mixes the requested offset to baseband and
  estimates low-frequency complex energy. It is a coarse activity estimator,
  not a substitute for the channel-select filter.
- The locked channel is retained for a two-second tail before hopping resumes.
- `IqAudioPlayer` performs NCO frequency translation, a mode-specific FIR
  low-pass, quadrature FM discrimination or AM envelope detection, and
  resampling to mono PCM for Android AudioTrack.
- LTE/NR telemetry is monitored independently. The MediaTek FM source remains
  an optional 76–108 MHz receiver and is not used as a substitute for VHF/UHF
  broadband reception.

## Wireless gateway adapter

`RemoteGatewayIqSource` implements the interface using the gateway's HTTPS
control API and WSS IQ stream:

1. It creates an authenticated `POST /v1/session` RX lease for the configured
   device and CS16 (default) or CF32 sample format.
2. It sends authenticated `POST /v1/rx/tune` requests with the device ID,
   center frequency and sample rate.
3. It connects to `/v1/rx/stream?leaseId=...` using the
   `comet-alert-rx-iq-v1` WebSocket subprotocol.
4. It validates the four-byte big-endian header length, JSON metadata and
   payload size; decodes little-endian CS16 or CF32 samples into normalized
   interleaved float IQ; and rejects invalid/non-finite frames.
5. It marks frames unsettled for the configured tune-settle interval and marks
   overflow when the gateway's cumulative `droppedFrames` counter increases.

The adapter requires an HTTPS base URL and a caller-owned OkHttp client with
normal hostname verification and an explicitly configured trust policy (for
example, the deployment's private CA or certificate pinning). It does not
install a permissive trust manager, disable TLS validation, or shut down the
caller's shared OkHttp client. The bearer-token supplier should return a
current short-lived `sdr:rx` token scoped to the configured device.

The current gateway protocol creates leases for 10–300 seconds and does not
expose a lease-renewal endpoint. The adapter renews a lease when a later tune
operation occurs near expiry; an uninterrupted stream is not yet guaranteed
to renew its lease automatically. The gateway server currently validates the
lease at WebSocket connection time. Treat reconnection/lease renewal as an
operational limitation until the server adds explicit renewal and stream
lifecycle tests.

## Important boundaries

This is a wireless gateway path only. Do not connect to the loopback USB daemon
or add Android USB/NDK dongle support. The gateway's binary stream is distinct
from the existing text-command client.

The gateway's current IQ header does not include a hardware-settled flag.
The Android adapter therefore derives a conservative settled flag from the
last successful tune time; this is a client-side settling delay, not proof
that the physical receiver reported lock. Likewise, the gateway's
`droppedFrames` counter indicates transport/backend drops, not necessarily
hardware FIFO overflow.

## Frequency and regulatory notes

A 2.048 MSPS stream covers a nominal 2.048 MHz complex passband centered on
the tuned frequency. Channels outside the settled passband require another
tune window. Only monitor frequencies that are lawful to receive in the
operating jurisdiction; channel allocation, encryption, and access restrictions
still apply.


## Dashboard radio controls

The dashboard uses a shared radio-style digital readout for the selected receiver view: frequency, modulation, band, RX state, and signal-strength bars. Signal bars remain unknown until a receiver supplies measured signal telemetry; the UI does not fabricate an RSSI/S-meter value.

Frequency selection is performed with one rotary tuning dial. Fine tuning is part of the same dial movement; there is no separate fine-tune slider. The separate rotary band selector chooses HF, VHF, UHF, FM, or RF. RF remains profile-dependent, so the frequency dial is disabled until a receiver profile supplies a valid range.

These controls currently stage UI tuning values only. They do not claim that a connected radio has accepted a tune command; backend capability discovery and tune dispatch remain required. The shared display is intended to be reused for wireless SDR and supported radio inputs without implying that BLE proximity or modem telemetry is a broadband RF receiver.
