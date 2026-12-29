# RTL-SDR integration layer

This repository preserves a legacy Windows RTL2832U BDA driver package and
adds a platform-neutral integration contract for SDR applications.

## Important distinction

The files `RTL2832UUSB.sys` and `RTL2832UBDA.sys` are legacy Windows kernel
drivers. They are not Android or Linux drivers, and they are not the normal
capture path for modern RTL-SDR applications. Do not package or load these
binaries on mobile or Linux systems.

Modern SDR capture should use a supported RTL-SDR userspace stack, typically
`librtlsdr` with an appropriate USB transport. On Windows this is commonly
WinUSB (often installed for the dongle with Zadig); on Linux it is commonly
libusb with suitable udev permissions; on Android it is USB Host access plus
an Android-compatible native USB/libusb integration.

## Shared contract

The C API in [include/rtl_sdr_backend.h](include/rtl_sdr_backend.h) defines the
common operations expected by an application:

- enumerate devices and identify them by USB IDs and serial;
- open and close a receiver;
- set center frequency, sample rate, tuner gain, and PPM correction;
- read interleaved unsigned 8-bit IQ samples;
- cancel a pending read.

The header is an API contract, not a complete hardware driver. Each platform
adapter must implement it using its native permission and USB lifecycle.

## Platform adapters

- [Android](../android/README.md): Android USB Host permission flow and JNI
  bridge to a compatible native RTL-SDR library.
- [Linux](../linux/README.md): libusb/librtlsdr, udev access, and optional
  kernel DVB driver detachment where supported.
- [Windows](../windows/README.md): WinUSB/librtlsdr for SDR capture. The
  archived BDA package remains a separate legacy TV-tuner compatibility asset.

## Radio application scope

The interface is intentionally frequency- and modulation-agnostic. Higher
layers can build FM, RF, HF, VHF, and UHF workflows, spectrum displays, and
supported digital modes without coupling the UI to a particular USB driver.
Actual frequency coverage and demodulation support depend on the tuner,
antenna, firmware/library, local regulations, and application decoder.

## Implementation status

This initial integration commit adds the shared API contract and platform
integration requirements. It does not claim that native Android, Linux, or
WinUSB adapters have been compiled or validated yet.
