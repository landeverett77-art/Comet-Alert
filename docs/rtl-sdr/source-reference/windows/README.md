# Windows RTL-SDR adapter

For modern SDR capture, implement the shared API in
`integration/include/rtl_sdr_backend.h` using a supported RTL-SDR userspace
stack and WinUSB-compatible device access. Many SDR setup workflows use
Zadig to bind WinUSB to the dongle's bulk interface.

## Legacy BDA package

The root-level `RTL2832UUSB.sys`, `RTL2832UBDA.sys`, `rtl2832ubda.inf`,
`RTL2832U.cat`, and precompiled PNF file are preserved as the original
Windows driver package. They target the legacy Windows BDA/DVB driver model.
They are not the shared SDR backend and should not be installed alongside a
WinUSB configuration without understanding the device/interface binding.

Changing a device from BDA to WinUSB can affect DVB-TV applications. Driver
installation requires a compatible Windows version, matching architecture,
and valid driver signature/catalog status. Do not bypass signature
enforcement to force installation.
