# Multi-band IQ scanner

The Android DSP layer consumes normalized complex IQ frames from a receive-only
wireless SDR gateway through the `RemoteIqSource` interface. A gateway adapter
must supply frames with the actual settled center frequency, sample rate,
sequence, settled flag, and overflow flag from the SDRI header.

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

## Important integration boundary

This commit deliberately defines `RemoteIqSource` rather than pretending the
existing text-command WebSocket client already exposes binary IQ frames.
The authenticated gateway streaming adapter must implement this interface
using the gateway's actual lease/session and binary-frame protocol. Do not
connect to the loopback USB daemon or add Android USB/NDK dongle support.

## Frequency and regulatory notes

A 2.048 MSPS stream covers a nominal 2.048 MHz complex passband centered on
the tuned frequency. Channels outside the settled passband require another
tune window. Only monitor frequencies that are lawful to receive in the
operating jurisdiction; channel allocation, encryption, and access restrictions
still apply.
