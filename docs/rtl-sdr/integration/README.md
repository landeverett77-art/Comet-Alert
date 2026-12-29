# RTL-SDR integration contract

The shared header in `../include/rtl_sdr_backend.h` defines the expected
platform-neutral operations: device enumeration, open/close, center-frequency
tuning, sample-rate control, frequency correction, tuner gain, AGC, interleaved
unsigned 8-bit IQ reads, and cancellation.

Each platform adapter must implement this contract using its native USB and
permission lifecycle. The header is not a complete hardware driver.

## Platform adapters

- Android: USB Host permission + Android-compatible libusb/librtlsdr bridge.
- Linux: libusb/librtlsdr, udev permissions, and DVB kernel-driver conflict
  handling where applicable.
- Windows: WinUSB/librtlsdr for modern SDR capture. The legacy BDA driver
  package is a separate compatibility asset.

The interface is modulation-agnostic. Higher-level application workflows can
support FM, RF, HF, VHF, and UHF subject to tuner, antenna, supported frequency
range, decoder availability, and local regulations.

## Status

The shared API contract and platform requirements are documented. Native
Android, Linux, and WinUSB adapters have not yet been implemented or verified.
