# Comet Alert receive-only SDR gateway

This service is the server-side protocol and authorization boundary for the
Android receive-only SDR client. It does not bundle the legacy Remote-SDR
Socket.IO server and contains no transmit/PTT command path.

## Status

The WebSocket service, bearer-token/device allowlist, TLS startup requirement,
origin allowlist, strict request validation and protocol unit tests are added.
A real hardware backend is **not** bundled or claimed. Deployment requires a
trusted backend plugin implementing the interface below and physical hardware
validation. Until then, no SDR device is reported and tuning cannot occur.

## Run

Python 3.10+ is required.

```sh
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
export COMET_SDR_BACKEND='your_backend_module:create_backend'
export COMET_SDR_TOKENS_JSON='{"replace-with-long-random-token":["rtl-01"]}'
export COMET_SDR_ALLOWED_ORIGINS='https://app.example.invalid'
export COMET_SDR_TLS_CERT='/etc/comet-alert/tls/fullchain.pem'
export COMET_SDR_TLS_KEY='/etc/comet-alert/tls/privkey.pem'
python server.py
```

The service listens on port 8765 by default at `/v1/rx`. TLS 1.2 or newer
is mandatory; startup fails without a certificate and key. Use individual,
high-entropy bearer tokens and restrict the origin list to trusted clients.
Do not commit tokens, private keys or device credentials.

## Backend plugin interface

The configured factory returns an object with these asynchronous methods:

- `list_devices() -> list[dict]`: return only live, detected devices with
  authoritative capability fields matching `device.capabilities`.
- `tune(command: dict) -> None`: apply a validated receive tune.
- `start_receive(device_id: str, send_json) -> None`: begin receive and
  publish `rx.spectrum` frames through the supplied async send callback.
- `stop_receive(device_id: str) -> None`: stop receive and release resources.

The gateway independently validates every command against the current
capabilities and the token's device allowlist. The plugin must not expose
transmit methods through this interface. Its spectrum callback must emit
bounded frames with deviceId, timestampEpochMs, centerFrequencyHz,
sampleRateHz and binsDb; FFT bin count must not exceed the reported maximum.

## Tests

```sh
python -m unittest discover -s . -p 'test_*.py' -v
```

Tests exercise the pure protocol validator and fail-closed receive-only policy.
They do not verify a physical SDR, RF performance, TLS deployment or a
hardware backend.
