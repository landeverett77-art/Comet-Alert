# Comet Alert gateway deployment

Install the adapter and gateway units into `/etc/systemd/system/`. The gateway
unit has a hard `Requires=` and `After=` dependency on the adapter unit and
waits for `network-online.target`. The adapter must bind only to
`127.0.0.1:18765`; verify this with `ss -lntp` before enabling LAN access.

The gateway service uses `/etc/comet-alert/gateway.env` for
`COMET_SDR_JWT_KEY`, `COMET_SDR_BACKEND`, `COMET_SDR_TLS_CERT`,
`COMET_SDR_TLS_KEY`, `COMET_SDR_BIND`, and `COMET_SDR_PORT`. Keep the
environment file root-owned and mode 0640, with the service account granted
read access through its group. Set the public listener to port 8443 and keep
the adapter's listener on loopback port 18765.

After installing the units:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now comet-alert-sdr-adapter.service
sudo systemctl enable --now comet-alert-gateway.service
sudo systemctl status comet-alert-sdr-adapter.service comet-alert-gateway.service
sudo ss -lntp
```

## Firewall

Apply rules to the actual embedded LAN interface (replace `usb0` if the
interface has another name). Allow HTTPS and mDNS only on that interface;
never open the sidecar port on the LAN. Example UFW rules:

```bash
sudo ufw allow in on usb0 to any port 8443 proto tcp
sudo ufw allow in on usb0 to any port 5353 proto udp
sudo ufw deny in on usb0 to any port 18765 proto tcp
```

If UFW is not the active firewall, use the nftables equivalent below. Adapt
the chain name and policy to the host's existing ruleset; do not flush rules.

```nft
iifname "usb0" tcp dport 8443 accept
iifname "usb0" udp dport 5353 ip daddr 224.0.0.251 accept
iifname "usb0" tcp dport 18765 drop
```

The application binds the adapter to loopback; the explicit firewall deny is
defense in depth. Verify with `ss -lntp | grep 18765` that the only listener
is `127.0.0.1:18765`, never `0.0.0.0:18765`.

For the USB gadget deployment, set these values in
`/etc/comet-alert/gateway.env` (adjust the advertised DNS name to the
certificate SAN):

```ini
COMET_SDR_BIND=0.0.0.0
COMET_SDR_PORT=8443
COMET_SDR_ADVERTISE_IP=192.168.77.1
COMET_SDR_ADVERTISE_HOST=comet-sdr-board
COMET_SDR_TLS_CERT=/etc/comet-alert/gateway.crt
COMET_SDR_TLS_KEY=/etc/comet-alert/gateway.key
```

The resulting mDNS hostname is `comet-sdr-board.local`; include that exact
name in the certificate SAN and use it as the Android HTTPS hostname. The
adapter unit's `ExecStartPost` readiness probe waits up to 20 seconds for a
TCP listener on `127.0.0.1:18765`. The gateway's `Requires=` and
`After=` dependency therefore does not complete until the sidecar is
accepting loopback connections. Confirm the listener address with `ss -lntp`;
the readiness probe does not replace that bind-address security check.

