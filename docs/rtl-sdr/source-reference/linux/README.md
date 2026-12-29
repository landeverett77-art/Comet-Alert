# Linux RTL-SDR adapter

Use `librtlsdr` with libusb for SDR capture and implement the shared contract
in `integration/include/rtl_sdr_backend.h`.

## Setup requirements

- Install a distribution-supported RTL-SDR/librtlsdr package.
- Configure udev rules for supported RTL2832U-family USB IDs and reconnect
  the dongle after changing permissions.
- Ensure the DVB kernel driver does not claim the interface when userspace
  SDR access is required. Use the distribution's documented mechanism; do
  not blindly unload unrelated DVB modules on systems using DVB-T.
- Report permission, busy-device, and unsupported-device errors distinctly.

The archived Windows `.sys`, `.inf`, and `.cat` assets are not used by
Linux. No Linux kernel module or tested adapter is included in this commit.
