# Direct USB Ethernet (RNDIS/NCM) link

This profile is for a Linux embedded board acting as the USB gadget and the
Android handset acting as USB host. Enable exactly one USB Ethernet gadget
function in the board's USB gadget configuration: prefer CDC-NCM when both
ends support it; use RNDIS for Android/board combinations that require it.
The gadget must expose a network interface that Linux names `usb0` (adjust
the networkd Match name if udev assigns another name).

The board uses a static address of `192.168.77.1/24`, configured by
`usb0.network`. Configure the Android USB Ethernet interface with static
address `192.168.77.2`, prefix length 24, and leave gateway/DNS empty for an
isolated point-to-point link. On Android builds that do not expose a static
configuration UI for the USB network, use a DHCP server on the board or a
supported device-management facility; an ordinary unprivileged app cannot
assign an IP address to a system USB network interface. Do not assume the
Android interface name is `usb0`: that name is on the Linux board side.

Enable forwarding only if the design explicitly needs it; direct IQ streaming
between the phone and board does not require IP forwarding or a default route.
Keep the gateway listener on the board's USB-LAN address at TCP 8443 and
continue binding the Soapy sidecar only to 127.0.0.1:18765. For the mDNS
service advertisement, publish the USB-link-reachable hostname/address and
ensure the certificate SAN and Android SPKI pin correspond to that same
endpoint. If mDNS multicast is filtered on the USB link, allow UDP 5353 to
224.0.0.251 and use the gateway's static address as a manual fallback.

Verify after connecting:

```bash
ip -brief address show usb0
ss -lntp | grep -E '(:8443|:18765)'
```

The expected board addresses are `192.168.77.1/24`; the sidecar must show
`127.0.0.1:18765` only. Test HTTPS certificate hostname validation and the
configured SPKI pin from Android before starting IQ streaming.
