# Comet Alert receive-only SDR gateway

## Security model
The control plane is TLS 1.3 only. Every protected HTTP/WebSocket route requires
a short-lived JWT signed with HS256, with issuer, audience, expiry, subject and
the `sdr:rx` scope. The token's `device_ids` claim scopes device access.
Authentication middleware runs before backend construction or device enumeration.
Production deployments should use a high-entropy secret from a secret manager;
mTLS can be added at the TLS terminator as an additional identity factor.

Every command is default-deny. Only the RX allowlist is accepted. TX, PTT,
power-amplifier and bias-tee commands are rejected and structured security
events include client ID, peer IP, UTC timestamp, path and bounded rejected
payload. Rejected commands never reach the backend interface.


## Self-signed LAN TLS certificate (development / bench use)

Create a private key and certificate on the gateway host. The certificate SAN
must match the exact DNS name or IP address Android uses to connect; the
example below makes the LAN IP explicit rather than assuming a fixed address.

```bash
sudo install -d -m 0750 -o root -g comet-sdr /etc/comet-alert
sudo sh -c 'umask 077; openssl req -x509 -newkey rsa:3072 -nodes -days 365 \
  -keyout /etc/comet-alert/gateway.key \
  -out /etc/comet-alert/gateway.crt \
  -subj "/CN=$(hostname).local" \
  -addext "subjectAltName=DNS:$(hostname).local,IP:192.168.1.100"'
sudo chown root:comet-sdr /etc/comet-alert/gateway.key /etc/comet-alert/gateway.crt
sudo chmod 0640 /etc/comet-alert/gateway.key
sudo chmod 0644 /etc/comet-alert/gateway.crt
```

Replace `192.168.1.100` with the gateway's reserved LAN address before
creating the certificate. If clients connect through another DNS name, add
that name to `subjectAltName` as another `DNS:` entry. Do not rely on the
Common Name alone; modern TLS hostname verification uses SAN. Keep the private
key readable only by the gateway service account and never commit either file.

Configure the service with:

```bash
export COMET_SDR_TLS_CERT=/etc/comet-alert/gateway.crt
export COMET_SDR_TLS_KEY=/etc/comet-alert/gateway.key
```

A self-signed certificate is not automatically trusted by Android. Install or
provision trust for the certificate through the device's approved trust
workflow, or use a private CA / managed certificate deployment. Do not disable
TLS hostname or certificate verification in the Android client. This
self-signed leaf certificate is intended for controlled bench/LAN deployments;
rotate it before expiry.

## API
- `GET /v1/capabilities`: authenticated live driver enumeration.
- `POST /v1/session`: authenticated RX lease; JSON `deviceId`, optional
  `ttlSeconds` (10–300) and `sampleFormat` (CS16 or CF32).
- `POST /v1/rx/tune`: validated center frequency, sample rate, gain and
  bandwidth operations (backend adapter applies only RX controls).
- `GET /v1/rx/stream?leaseId=...`: authenticated WSS binary IQ stream.
- `/v1/tx/*`: always 403 `TX_NOT_PERMITTED`.

IQ binary packets are a 4-byte network-order JSON-header length, UTF-8 JSON
header (sequence, timestampNs, centerFreqHz, sampleRateHz, sampleFormat and
droppedFrames), then raw interleaved IQ bytes. The backend callback must supply
the sequence/timestamp and raw CS16 or CF32 payload. Slow clients are bounded
by a send timeout and increment a drop counter.

## Hardware adapter boundary
Set `COMET_SDR_BACKEND=module:factory`. The factory is called lazily only
after JWT authentication. The adapter must enumerate live hardware descriptors
and implement `list_devices`, `tune_rx`, `start_rx_iq` and `stop_rx_iq`.
It must open only RX channels (for SoapySDR, use `SOAPY_SDR_RX` for every
device/stream operation), never call TX setup APIs, never allocate TX stream
descriptors, and never expose TX methods. Capability ranges, sample rates,
gain elements, antenna names and correction flags must come from live driver
queries. The gateway does not synthesize missing hardware capabilities.

**No physical adapter is bundled yet.** Until a driver adapter is implemented
and hardware-tested, this gateway is an authenticated control-plane framework,
not a verified live SDR receiver. Device-specific bias-tee policy must remain
disabled unless its safe RX behavior is proven; this API exposes no power flags.

## Run and tests
Python 3.10+. Configure `COMET_SDR_JWT_KEY`, `COMET_SDR_BACKEND`,
`COMET_SDR_TLS_CERT`, `COMET_SDR_TLS_KEY`, and optional issuer/audience.
TLS minimum is 1.3. Install requirements and run:
`python -m unittest discover -s . -p 'test_*.py' -v`.
Tests cover JWT scope, device allowlists, live capability shape, RX bounds and
TX command denial. They do not prove hardware isolation or physical RF behavior.
