"""Adapts the loopback Kotlin sidecar to the public aiohttp gateway contract."""
from __future__ import annotations

import asyncio
import hashlib
from typing import Any, Awaitable, Callable

from adapter_client import IqFrameHeader, SDRI_HEADER_SIZE, SoapyRxAdapterClient

FORMAT_NAMES = {1: "CS16", 2: "CF32", 3: "CU8"}


class SoapySidecarBackend:
    def __init__(self) -> None:
        self.client = SoapyRxAdapterClient()
        self._stream_tasks: dict[str, asyncio.Task] = {}

    async def list_devices(self) -> list[dict[str, Any]]:
        raw = await self.client.get_capabilities()
        identity = raw.get("identity", {})
        stable_id = "soapy-" + hashlib.sha256("|".join(str(identity.get(k, "")) for k in ("driver", "hardware", "serial")).encode()).hexdigest()[:16]
        ranges = raw.get("rxFrequencyRangesHz", [])
        rates = raw.get("supportedSampleRatesHz", [])
        if not ranges or not rates:
            raise ValueError("Sidecar returned incomplete live RX capabilities")
        return [{
            "deviceId": raw.get("deviceId") or stable_id,
            "driver": identity.get("driver", ""),
            "hardware": identity.get("hardware", ""),
            "serial": identity.get("serial", ""),
            "rxFrequencyRangesHz": [[int(r["minHz"]), int(r["maxHz"])] for r in ranges],
            "supportedSampleRatesHz": [int(float(x)) for x in rates],
            "gainElements": [{"name": g["name"], "minDb": g["minDb"],
                              "maxDb": g["maxDb"], "stepDb": g["stepDb"]}
                             for g in raw.get("gainElements", [])],
            "antennas": identity.get("antennas", []),
            "hasDcOffsetCorrection": bool(raw.get("hasDcOffsetCorrection", False)),
            "hasIqBalance": bool(raw.get("hasIqBalance", False)),
            "supportedModulations": raw.get("supportedModulations", ["AM", "NFM", "WFM"]),
            "maximumFftBins": raw.get("maximumFftBins", 8192),
            "txSupported": False,
            "receiveOnlyEnforced": True,
        }]

    async def tune_rx(self, command: dict[str, Any]) -> dict[str, Any]:
        return await self.client.tune_rx(command)

    async def start_rx_iq(self, device_id: str, sample_format: str,
                          callback: Callable[[dict[str, Any], bytes], Awaitable[None]]) -> None:
        if device_id in self._stream_tasks:
            raise RuntimeError("An RX stream is already active for this device")

        async def pump() -> None:
            async for packet in self.client.stream_rx_frames(sample_format):
                header = IqFrameHeader.parse(packet)
                payload = packet[SDRI_HEADER_SIZE:]
                await callback({
                    "sequence": header.sequence,
                    "timestampNs": header.timestamp_ns,
                    "centerFreqHz": header.center_freq_hz,
                    "sampleRateHz": header.sample_rate_hz,
                    "sampleFormat": FORMAT_NAMES[header.sample_format],
                    "overflowOccurred": header.overflow_occurred,
                    "retuneSettled": header.retune_settled,
                }, payload)

        task = asyncio.create_task(pump(), name=f"soapy-rx-{device_id}")
        self._stream_tasks[device_id] = task
        try:
            await asyncio.sleep(0)
        except BaseException:
            task.cancel()
            self._stream_tasks.pop(device_id, None)
            raise

    async def stop_rx_iq(self, device_id: str) -> None:
        task = self._stream_tasks.pop(device_id, None)
        if task:
            task.cancel()
            try:
                await task
            except asyncio.CancelledError:
                pass


def create_backend() -> SoapySidecarBackend:
    return SoapySidecarBackend()
