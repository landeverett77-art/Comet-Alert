# Linux RTL-SDR adapter

Use `librtlsdr` with libusb for SDR capture and implement the shared API in
`../include/rtl_sdr_backend.h`.

- Install a distribution-supported RTL-SDR/librtlsdr package.
- Configure udev rules for supported RTL2832U-family USB IDs; reconnect the
  dongle after changing permissions.
- Ensure a DVB kernel driver does not claim the interface when userspace SDR
  access is required. Follow distribution guidance; do not unload unrelated
  modules blindly.
- Report permission, busy-device, and unsupported-device errors distinctly.

The archived Windows `.sys`, `.inf`, and `.cat` assets are not used by Linux.
No Linux kernel module or tested adapter is included in this reference.
