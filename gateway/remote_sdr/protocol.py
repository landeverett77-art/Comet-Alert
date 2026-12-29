"""Receive-only command policy and live capability data model."""
from __future__ import annotations
import math
from dataclasses import dataclass
from typing import Any

RX_ALLOWLIST = {"GET_CAPABILITIES", "SET_CENTER_FREQ", "SET_SAMPLE_RATE", "SET_GAIN",
                "SET_BW", "START_RX_STREAM", "STOP_RX_STREAM"}
TX_DENYLIST = {"SET_TX_FREQ", "SET_TX_GAIN", "START_TX_STREAM", "WRITE_TX_SAMPLES",
               "ENABLE_BIAS_TEE", "SET_BIAS_TEE", "ENABLE_PA", "SET_PA", "PTT"}
BANDS = {"HF", "VHF", "UHF", "FM", "RF"}
MODULATIONS = {"AM", "NFM", "WFM", "USB", "LSB", "CW"}

class ProtocolError(ValueError): pass
class TxForbidden(ProtocolError): pass

@dataclass(frozen=True)
class GainElement:
    name: str
    minimum_db: float
    maximum_db: float
    step_db: float

@dataclass(frozen=True)
class DeviceCapabilities:
    device_id: str
    driver: str
    hardware: str
    serial: str
    rx_frequency_ranges_hz: tuple[tuple[int, int], ...]
    supported_sample_rates_hz: tuple[int, ...]
    gain_elements: tuple[GainElement, ...]
    antennas: tuple[str, ...]
    has_dc_offset_correction: bool
    has_iq_balance: bool
    supported_modulations: tuple[str, ...] = ("AM", "NFM", "WFM")
    maximum_fft_bins: int = 8192

    @classmethod
    def from_mapping(cls, v: dict[str, Any]) -> "DeviceCapabilities":
        ranges = tuple((int(x[0]), int(x[1])) for x in v["rxFrequencyRangesHz"])
        gains = tuple(GainElement(str(g["name"]), float(g["minDb"]),
                                  float(g["maxDb"]), float(g["stepDb"]))
                      for g in v.get("gainElements", []))
        if not v.get("deviceId") or not ranges or any(lo <= 0 or hi < lo for lo, hi in ranges):
            raise ProtocolError("Backend returned invalid RX frequency ranges.")
        rates = tuple(int(x) for x in v["supportedSampleRatesHz"])
        if not rates or any(x <= 0 for x in rates): raise ProtocolError("Invalid sample rates.")
        if any(g.minimum_db > g.maximum_db or g.step_db <= 0 for g in gains):
            raise ProtocolError("Invalid gain element bounds.")
        bins = int(v.get("maximumFftBins", 8192))
        if not 256 <= bins <= 65536: raise ProtocolError("Invalid FFT limit.")
        mods = tuple(str(x).upper() for x in v.get("supportedModulations", []))
        if not set(mods) <= MODULATIONS: raise ProtocolError("Unknown modulation.")
        return cls(str(v["deviceId"]), str(v["driver"]), str(v["hardware"]),
                   str(v.get("serial", "")), ranges, rates, gains,
                   tuple(map(str, v.get("antennas", []))),
                   bool(v.get("hasDcOffsetCorrection", False)),
                   bool(v.get("hasIqBalance", False)), mods, bins)

    def as_dict(self) -> dict[str, Any]:
        return {"deviceId": self.device_id, "driver": self.driver, "hardware": self.hardware,
                "serial": self.serial, "rxFrequencyRangesHz": [list(x) for x in self.rx_frequency_ranges_hz],
                "supportedSampleRatesHz": list(self.supported_sample_rates_hz),
                "gainElements": [{"name":g.name,"minDb":g.minimum_db,"maxDb":g.maximum_db,
                                  "stepDb":g.step_db} for g in self.gain_elements],
                "antennas": list(self.antennas),
                "hasDcOffsetCorrection": self.has_dc_offset_correction,
                "hasIqBalance": self.has_iq_balance,
                "txSupported": False, "receiveOnlyEnforced": True,
                "supportedModulations": list(self.supported_modulations),
                "maximumFftBins": self.maximum_fft_bins}

def command_name(message: dict[str, Any]) -> str:
    raw = str(message.get("command", message.get("type", ""))).upper()
    aliases = {"RX.TUNE":"SET_CENTER_FREQ","RX.START":"START_RX_STREAM",
               "RX.STOP":"STOP_RX_STREAM","HELLO":"HELLO"}
    return aliases.get(raw, raw)

def validate_command(message: Any, devices: dict[str, DeviceCapabilities],
                     allowed: set[str]) -> tuple[str, dict[str, Any]]:
    if not isinstance(message, dict): raise ProtocolError("Command must be a JSON object.")
    command = command_name(message)
    if command in TX_DENYLIST or command.startswith("TX_") or command.startswith("SET_TX"):
        raise TxForbidden("TX_NOT_PERMITTED")
    if command not in RX_ALLOWLIST and command != "HELLO":
        raise ProtocolError("COMMAND_NOT_ALLOWED")
    if command == "HELLO": return command, message
    device_id = str(message.get("deviceId", ""))
    if not device_id or device_id not in allowed: raise ProtocolError("DEVICE_FORBIDDEN")
    if device_id not in devices: raise ProtocolError("DEVICE_UNAVAILABLE")
    cap = devices[device_id]
    out = {"deviceId": device_id}
    if command == "SET_CENTER_FREQ":
        freq = int(message.get("centerFreqHz", message.get("frequencyHz", 0)))
        if not any(lo <= freq <= hi for lo, hi in cap.rx_frequency_ranges_hz):
            raise ProtocolError("FREQUENCY_OUT_OF_RANGE")
        out["centerFreqHz"] = freq
    elif command == "SET_SAMPLE_RATE":
        rate = int(message.get("sampleRateHz", 0))
        if rate not in cap.supported_sample_rates_hz: raise ProtocolError("SAMPLE_RATE_UNSUPPORTED")
        out["sampleRateHz"] = rate
    elif command == "SET_GAIN":
        name, value = str(message.get("gainElement", "")), float(message.get("gainDb", float("nan")))
        gain = next((g for g in cap.gain_elements if g.name == name), None)
        if gain is None or not math.isfinite(value) or not gain.minimum_db <= value <= gain.maximum_db:
            raise ProtocolError("GAIN_OUT_OF_RANGE")
        out.update(gainElement=name, gainDb=value)
    elif command == "SET_BW":
        value = int(message.get("bandwidthHz", 0))
        if value <= 0: raise ProtocolError("BANDWIDTH_INVALID")
        out["bandwidthHz"] = value
    return command, out
