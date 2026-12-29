# Android RF proximity monitor integration notes

The first receive-only proximity engine is implemented in
`app/src/main/java/com/example/cometalert/sdr/embedded/ProximitySignalMonitor.kt`.
It consumes the existing `SdriFrameDecoder.Frame` type and CS16 little-endian
IQ payload; it does not introduce a competing decoder or network client.

## Safety and correctness properties

- A watch target must be explicitly configured. There is no default city,
  coordinate, frequency, or radius.
- Coordinates, frequency, radius, and dBFS threshold are validated.
- Only CS16 frames with a settled retune, no overflow flag, and an exact
  center-frequency match are evaluated.
- RMS IQ power is normalized against signed 16-bit full scale before dBFS
  conversion. This is an energy/squelch trigger, not voice decoding,
  transmitter identification, or proof of a particular source.
- The geofence is checked before RF alerting. Missing location does not
  produce an alert.
- Hold-open timing uses monotonic elapsed realtime, not wall-clock time.
- Instantiate one monitor per watch target and call it from a serialized
  stream collector.

## Gateway protocol compatibility gate

The submitted `GatewayDiscoveryAndClient.kt` is not a drop-in match for the
current gateway API and should not replace the existing pinned
`GatewayDiscovery` / `GatewayHttpClient` implementation.

Current server contract:

1. `GET /v1/capabilities` returns a `devices` array plus
   `txSupported=false` and `receiveOnlyEnforced=true`; frequency ranges
   are nested per device, not a top-level `rxFrequencyRangesHz` list.
2. `POST /v1/session` is required before streaming. It returns a short-lived
   `leaseId` and negotiated sample format.
3. `POST /v1/rx/tune` requires `deviceId` and accepts the server's
   `centerFreqHz`, `sampleRateHz`, `gainElement/gainDb`, and
   `bandwidthHz` contract. The proposed client omits `deviceId`.
4. `GET /v1/rx/stream` requires `leaseId`. The current WebSocket binary
   message is a four-byte big-endian JSON-header length, JSON metadata, then
   IQ payload. It is not a raw 44-byte SDRI frame.
5. The Android `SdriFrameDecoder` currently decodes the sidecar SDRI v1
   frame, not that gateway envelope. The gateway adapter must explicitly
   translate the gateway envelope and validate its metadata before the
   proximity engine receives frames.

## Foreground location service requirements

Do not start a continuous GPS/SDR service with hard-coded coordinates or
silently assume background location permission. Before adding the service:

- Add the Play Services Location dependency and runtime permission flow.
- Declare the correct location foreground-service type and
  `FOREGROUND_SERVICE_LOCATION` permission for Android 14+.
- Request background location separately only if the product genuinely
  needs location while the app is backgrounded, and explain that use to the
  user. Otherwise stop location monitoring when the app is no longer eligible.
- Request notification permission on Android 13+ and provide a user-visible
  start/stop control.
- Use an explicit user-selected target and JWT provider; never put a long-lived
  bearer token in a persistent service intent.
- Handle NSD loss, gateway disconnect, lease expiry, cancellation, and
  location staleness with bounded retries and a visible disconnected state.

The proximity engine is ready for unit/integration coverage. End-to-end service
work remains blocked on implementing the gateway lease/envelope adapter and
the app's permission/provisioning UX; no live RF, location, or hardware test is
claimed.
