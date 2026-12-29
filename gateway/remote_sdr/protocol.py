"""Strict receive-only protocol validation for the Comet Alert SDR gateway."""
from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Any

PROTOCOL = "comet-alert-rx/1"
BANDS = {"HF", "VHF", "UHF", "FM", "RF"}
MODULATIONS = {"AM", "NFM", "WFM", "USB", "LSB", "CW"}
CLIENT_TYPES = {"hello", "rx.tune", "rx.start", "rx.stop"}


class ProtocolError(ValueError):
    pass


@dataclass(frozen=True)
class DeviceCapabilities:
    device_id: str
    minimum_frequency_hz: int
    maximum_frequency_hz: int
    sample_rates_hz: tuple[int, ...]
    supported_modulations: tuple[str, ...]
    maximum_fft_bins: int = 8192

    @classmethod
    def from_mapping(cls, value: dict[str, Any]) -> "DeviceCapabilities":
        caps = cls(
            device_id=str(value["deviceId"]),
            minimum_frequency_hz=int(value["minimumFrequencyHz"]),
            maximum_frequency_hz=int(value["maximumFrequencyHz"]),
            sample_rates_hz=tuple(int(v) for v in value["sampleRatesHz"]),
            supported_modulations=tuple(str(v).upper() for v in value["supportedModulations"]),
            maximum_fft_bins=int(value.get("maximumFftBins", 8192)),
        )
        if not caps.device_id or caps.minimum_frequency_hz <= 0:
            raise ProtocolError("Invalid device capability identity or frequency range.")
        if caps.maximum_frequency_hz < caps.minimum_frequency_hz:
            raise ProtocolError("Invalid device frequency range.")
        if not caps.sample_rates_hz or any(v <= 0 for v in caps.sample_rates_hz):
            raise ProtocolError("Device must report positive sample rates.")
        if not caps.supported_modulations or not set(caps.supported_modulations) <= MODULATIONS:
            raise ProtocolError("Device reported an unknown modulation.")
        if not 256 <= caps.maximum_fft_bins <= 65536:
            raise ProtocolError("Invalid maximum FFT size.")
        return caps

    def as_message(self) -> dict[str, Any]:
        return {
            "type": "device.capabilities",
            "deviceId": self.device_id,
            "minimumFrequencyHz": self.minimum_frequency_hz,
            "maximumFrequencyHz": self.maximum_frequency_hz,
            "sampleRatesHz": list(self.sample_rates_hz),
            "supportedModulations": list(self.supported_modulations),
            "maximumFftBins": self.maximum_fft_bins,
        }


def validate_client_message(message: Any, devices: dict[str, DeviceCapabilities],
                            allowed_device_ids: set[str]) -> tuple[str, dict[str, Any]]:
    if not isinstance(message, dict) or not isinstance(message.get("type"), str):
        raise ProtocolError("Message must be a JSON object with a type.")
    kind = message["type"]
    if kind not in CLIENT_TYPES:
        # Fail closed: TX/PTT and unknown commands are never forwarded to hardware.
        raise ProtocolError("Unsupported command; this gateway is receive-only.")
    if kind == "hello":
        if message.get("protocol") != PROTOCOL:
            raise ProtocolError("Unsupported protocol version.")
        return kind, message

    device_id = message.get("deviceId")
    if not isinstance(device_id, str) or not device_id:
        raise ProtocolError("A deviceId is required.")
    if device_id not in allowed_device_ids:
        raise ProtocolError("Token is not authorized for this SDR device.")
    if device_id not in devices:
        raise ProtocolError("Requested SDR device is not currently available.")
    if kind in {"rx.start", "rx.stop"}:
        return kind, {"deviceId": device_id}

    caps = devices[device_id]
    try:
        frequency = int(message["frequencyHz"])
        sample_rate = int(message["sampleRateHz"])
        band = str(message["band"]).upper()
        modulation = str(message["modulation"]).upper()
    except (KeyError, TypeError, ValueError) as exc:
        raise ProtocolError("Tune request is missing valid required fields.") from exc
    if band not in BANDS:
        raise ProtocolError("Unsupported radio band.")
    if not caps.minimum_frequency_hz <= frequency <= caps.maximum_frequency_hz:
        raise ProtocolError("Frequency is outside current device capabilities.")
    if sample_rate not in caps.sample_rates_hz:
        raise ProtocolError("Sample rate is not supported by this device.")
    if modulation not in caps.supported_modulations:
        raise ProtocolError("Modulation is not supported by this device.")
    result: dict[str, Any] = {
        "deviceId": device_id, "band": band, "frequencyHz": frequency,
        "sampleRateHz": sample_rate, "modulation": modulation,
    }
    for field in ("bandwidthHz",):
        if field in message:
            value = int(message[field])
            if value <= 0 or value > sample_rate:
                raise ProtocolError("Bandwidth must be positive and no greater than sample rate.")
            result[field] = value
    for field in ("gainDb", "squelchDb"):
        if field in message:
            value = float(message[field])
            if not math.isfinite(value):
                raise ProtocolError(f"{field} must be finite.")
            result[field] = value
    return kind, result
