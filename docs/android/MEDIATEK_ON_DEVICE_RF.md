# MediaTek on-device RF backends

Comet Alert can expose two on-device telemetry paths without an external SDR dongle:

1. **FM broadcast receiver** — optional, firmware-dependent, receive-only.
2. **LTE/5G modem telemetry** — Android TelephonyManager cell measurements.

These are not broadband SDR receivers. They do not provide arbitrary 24 MHz–1.7 GHz IQ samples, spectrum sweeps, or general-purpose HF/VHF/UHF reception.

## FM receiver

`MediaTekFmHardwareSource` is a guarded best-effort bridge to the vendor
`com.mediatek.fmradio.FmRadioNative` JNI class. It checks for the required
methods and reports unavailable if the class or API is absent. It does not
open `/dev/fm` directly and does not bypass SELinux, Unix device permissions,
hidden-API enforcement, or vendor service ownership.

The FM implementation must be treated as unavailable unless the target
firmware exposes the JNI class and grants this application access. Many
production builds restrict this interface to a preinstalled FM app or a
platform-signed/system-privileged package. A class lookup alone is not proof
that the tuner can be opened.

The source reports `readRssi()` as `rssiRaw`. Do not display it as dBm until
the exact tuner/driver calibration is established. RDS program service and
radio text are optional. Only FM RX operations are exposed; no transmitter
operations are called.

The frequency range is limited to 76–108 MHz. The vendor JNI frequency
argument is MHz as a float; channel raster and supported band limits remain
firmware-specific.

## LTE and 5G NR modem telemetry

`MediaTekModemSignalSource` uses Android's public
`TelephonyManager.requestCellInfoUpdate` API on API 29+ and requires runtime
`ACCESS_FINE_LOCATION` permission. The app already declares this permission;
the user must still grant it at runtime.

Reported fields:
- LTE: EARFCN, PCI, RSRP, and RSSNR normalized from 0.1 dB units to dB.
- NR: NR-ARFCN, PCI, SS-RSRP, and SS-SINR.
- Registered/serving state and the framework cell timestamp.

Android and the modem can rate-limit updates. The configured interval is a
request cadence, not a guarantee of fresh readings. Empty results and
unavailable values remain empty/null; they are never replaced with zeroes.

The API returns Android telephony cell measurements, not raw modem IQ or
arbitrary frequency scanning. Access to neighboring-cell data and exact
measurement availability varies by Android version, carrier, modem firmware,
and permission state.

## Target-device validation

Before enabling either backend by default, record on the actual Ahlo2 firmware:
- SoC and modem platform identifiers from the device build;
- whether the vendor FM JNI class and `libfmjni.so` are present;
- whether FM open/power-up succeeds under the app's actual UID;
- FM frequency raster and raw RSSI calibration;
- LTE/NR cell data availability and timestamp freshness with runtime location permission.

Do not infer MT6620/MT6625/MT6631/MT6635 presence from the Dimensity family name.
Do not label either backend as a broadband SDR or claim hardware support until
the target device has been exercised successfully.
