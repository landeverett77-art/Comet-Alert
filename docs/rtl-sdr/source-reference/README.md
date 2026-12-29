# RTL2832U USB driver and SDR integration

This repository preserves the original legacy Windows RTL2832U BDA driver
package and provides a platform-neutral integration contract for modern
software-defined radio applications.

## Repository contents

- `RTL2832UUSB.sys`, `RTL2832UBDA.sys`, `rtl2832ubda.inf`,
  `RTL2832U.cat`, and `rtl2832ubda.PNF`: original Windows driver assets
  (driver version 86.001.1012.2010, dated 2010-10-12).
- `integration/include/rtl_sdr_backend.h`: shared C API for device discovery,
  tuning, gain, sample-rate control, IQ reads, and cancellation.
- `integration/README.md`: architecture, compatibility notes, and status.
- `android/README.md`, `linux/README.md`, `windows/README.md`: platform
  adapter requirements.

## Platform compatibility

| Platform | Modern SDR capture path | Legacy BDA files |
| --- | --- | --- |
| Windows | WinUSB + compatible RTL-SDR userspace library | Windows only; legacy DVB/BDA use |
| Linux | libusb + librtlsdr, with udev permissions | Not supported |
| Android | USB Host permission + Android-compatible native USB/librtlsdr bridge | Not supported |

**Do not install or package the Windows `.sys` driver files on Android or
Linux.** They are Windows kernel drivers, not portable RTL-SDR libraries.
For Windows SDR capture, WinUSB is commonly used; switching a dongle from BDA
to WinUSB can affect DVB-TV software using that device.

## Radio application scope

The backend contract is modulation-agnostic and can support higher-level
applications for FM, RF, HF, VHF, and UHF, subject to the tuner hardware,
antenna, supported frequency range, demodulator, and local regulations.
Digital modes and services require appropriate decoders and are not provided
by the USB driver itself.

## Status

The shared API contract and platform integration guides are present. Native
Android, Linux, and WinUSB adapters are not yet implemented or build-verified.
The original Windows driver binaries are preserved unchanged as historical
compatibility assets.

See [integration documentation](integration/README.md) to continue.
