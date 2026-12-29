# Android RF proximity monitor integration notes

The receive-only proximity engine is implemented in
`app/src/main/java/com/example/cometalert/sdr/embedded/ProximitySignalMonitor.kt`.
It consumes the existing `SdriFrameDecoder.Frame` type and CS16 little-endian
IQ payload; it does not introduce a competing decoder or network client.

## Fixed geographic scope: Kenora, Ontario

- The geofence center is hard-coded to 49.7670, -94.4894 (Kenora).
- The radius is fixed at exactly 30,000 metres (30 km).
- A deterministic Haversine calculation uses the mean Earth radius and
  validates latitude/longitude bounds before checking the boundary.
- The 30 km edge is inclusive; any calculated distance greater than 30,000 m
  is outside the monitored area.
- Callers cannot supply alternate coordinates or change the radius.
- The current device location is still obtained at runtime and must be
  permission-granted; the fixed coordinates define the monitored area, not
  the phone's location.
- No other city or region is supported by this monitor.

## RF evaluation

- Only CS16 frames with a settled retune, no overflow flag, and an exact
  center-frequency match are evaluated.
- RMS IQ power is normalized against signed 16-bit full scale before dBFS
  conversion. This is an energy/squelch trigger, not voice decoding,
  transmitter identification, or proof of a particular source.
- Missing location does not produce an alert.
- Hold-open timing uses monotonic elapsed realtime, not wall-clock time.
- Instantiate one monitor per watch target and call it from a serialized
  stream collector.

## Gateway protocol compatibility gate

The proposed standalone gateway client does not yet match the current API.
The current flow requires per-device capabilities, a short-lived `/v1/session`
lease, a `deviceId` on tune requests, and a WebSocket stream carrying a
four-byte big-endian JSON-header length followed by JSON metadata and IQ data.
The existing Android sidecar decoder reads SDRI v1 frames, so a gateway
envelope adapter must validate and translate frames before RF evaluation.

## Foreground location service requirements

- Add the Play Services Location dependency and runtime permission flow.
- Declare the correct location foreground-service type and
  `FOREGROUND_SERVICE_LOCATION` permission for Android 14+.
- Request background location separately only if the product genuinely
  needs it; otherwise stop location monitoring when the app is no longer
  eligible to access location.
- Request notification permission on Android 13+ and provide a visible
  start/stop control.
- Use a short-lived JWT provider; do not persist a long-lived bearer token
  in a service intent.
- Handle NSD loss, gateway disconnect, lease expiry, cancellation, and
  location staleness with bounded retries and a visible disconnected state.

No live RF, GPS, or hardware test is claimed.
