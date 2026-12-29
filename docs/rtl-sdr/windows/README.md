# Windows RTL-SDR adapter

For modern SDR capture, implement the shared API in
`../include/rtl_sdr_backend.h` using a supported RTL-SDR userspace stack and
WinUSB-compatible device access. Many workflows use Zadig to bind WinUSB to
the dongle's bulk interface.

## Legacy BDA package

The original `RTL2832UUSB.sys`, `RTL2832UBDA.sys`, `rtl2832ubda.inf`,
`RTL2832U.cat`, and PNF files are legacy Windows BDA/DVB assets. They are not
the shared SDR backend and should not be installed alongside a WinUSB setup
without understanding the device/interface binding.

Changing a device from BDA to WinUSB can affect DVB-TV applications. Driver
installation requires a compatible Windows version, matching architecture,
and valid signature/catalog status.
