"""Authenticated loopback client for the Kotlin SoapySDR sidecar."""
from __future__ import annotations

import os
import struct
from dataclasses import dataclass
from typing import Any, AsyncIterator

import aiohttp
import websockets

SDRI_HEADER_STRUCT = struct.Struct(">IBBHQQQQI")
SDRI_MAGIC = 0x53445249
SDRI_HEADER_SIZE = SDRI_HEADER_STRUCT.size
FORMAT_BYTES = {"CS16": 4, "CF32": 8, "CU8": 2}


class TransmitForbiddenError(PermissionError):
    """Raised whenever a transmit command or TX capability is encountered."""


class AdapterUpstreamError(RuntimeError):
    def __init__(self, status_code: int, error_code: str, message: str) -> None:
        super().__init__(f"[{status_code} {error_code}] {message}")
        self.status_code, self.error_code, self.message = status_code, error_code, message


@dataclass(frozen=True)
class IqFrameHeader:
    magic: int
    version: int
    sample_format: int
    flags: int
    sequence: int
    timestamp_ns: int
    center_freq_hz: int
    sample_rate_hz: int
    payload_bytes: int

    @property
    def overflow_occurred(self) -> bool:
        return bool(self.flags & 0x0001)

    @property
    def retune_settled(self) -> bool:
        return bool(self.flags & 0x0002)

    @classmethod
    def parse(cls, packet: bytes) -> "IqFrameHeader":
        if len(packet) < SDRI_HEADER_SIZE:
            raise ValueError("Truncated SDRI frame")
        header = cls(*SDRI_HEADER_STRUCT.unpack_from(packet))
        if header.magic != SDRI_MAGIC or header.version != 1:
            raise ValueError("Invalid SDRI magic or protocol version")
        if len(packet) != SDRI_HEADER_SIZE + header.payload_bytes:
            raise ValueError("SDRI payload length mismatch")
        if header.sample_format not in (1, 2, 3):
            raise ValueError("Unknown SDRI sample format")
        bytes_per_sample = {1: 4, 2: 8, 3: 2}[header.sample_format]
        if header.payload_bytes % bytes_per_sample:
            raise ValueError("IQ payload is not aligned to its sample format")
        if header.center_freq_hz <= 0 or header.sample_rate_hz <= 0:
            raise ValueError("Invalid SDRI frequency metadata")
        return header


class SoapyRxAdapterClient:
    """Strictly receive-only IPC client for the local Kotlin/JVM sidecar."""

    def __init__(self, base_url: str | None = None,
                 internal_token: str | None = None) -> None:
        base_url = base_url or os.environ.get("SDR_ADAPTER_URL", "http://127.0.0.1:18765")
        if not base_url.startswith("http://127.0.0.1:"):
            raise ValueError("Native adapter IPC must use the IPv4 loopback interface")
        self._base_url = base_url.rstrip("/")
        self._ws_base_url = self._base_url.replace("http://", "ws://", 1)
        token = internal_token or os.environ.get("SDR_ADAPTER_TOKEN", "")
        if not token:
            raise ValueError("SDR_ADAPTER_TOKEN must be provided")
        self._headers = {"X-Internal-Adapter-Token": token}

    async def _request(self, method: str, path: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
        timeout = aiohttp.ClientTimeout(total=10)
        async with aiohttp.ClientSession(headers=self._headers, timeout=timeout) as session:
            async with session.request(method, self._base_url + path, json=payload) as resp:
                try:
                    data = await resp.json()
                except Exception:
                    data = {"errorCode": "INVALID_UPSTREAM_RESPONSE", "message": "Sidecar returned non-JSON data"}
                if resp.status != 200:
                    raise AdapterUpstreamError(resp.status, data.get("errorCode", "UNKNOWN"),
                                               data.get("message", "Adapter request failed"))
                if not isinstance(data, dict):
                    raise AdapterUpstreamError(502, "INVALID_UPSTREAM_RESPONSE", "Expected a JSON object")
                return data

    async def get_capabilities(self) -> dict[str, Any]:
        data = await self._request("GET", "/internal/v1/capabilities")
        if data.get("txSupported") is not False or data.get("receiveOnlyEnforced") is not True:
            raise TransmitForbiddenError("Sidecar violated the receive-only capability invariant")
        return data

    async def tune_rx(self, payload: dict[str, Any]) -> dict[str, Any]:
        command = str(payload.get("command", "SET_RX_TUNE")).upper()
        if any(token in command for token in ("TX", "TRANSMIT", "WRITE_SAMPLES", "PA_ENABLE")):
            raise TransmitForbiddenError("Transmit commands are prohibited")
        return await self._request("POST", "/internal/v1/rx/tune", payload)

    async def stream_rx_frames(self, sample_format: str = "CS16") -> AsyncIterator[bytes]:
        fmt = sample_format.upper()
        if fmt not in FORMAT_BYTES:
            raise ValueError(f"Unsupported IQ sample format: {fmt}")
        url = f"{self._ws_base_url}/internal/v1/rx/stream?format={fmt}"
        async with websockets.connect(url, additional_headers=self._headers,
                                      max_size=4 * 1024 * 1024, ping_interval=20) as ws:
            async for message in ws:
                if isinstance(message, bytes):
                    header = IqFrameHeader.parse(message)
                    expected = {"CS16": 1, "CF32": 2, "CU8": 3}[fmt]
                    if header.sample_format != expected:
                        raise ValueError("Sidecar IQ format changed during stream")
                    yield message
