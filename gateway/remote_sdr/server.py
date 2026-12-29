"""TLS-only aiohttp WebSocket gateway. Hardware is supplied by a trusted backend plugin."""
from __future__ import annotations

import importlib
import json
import logging
import os
import ssl
from typing import Any

from aiohttp import WSMsgType, web

from protocol import DeviceCapabilities, ProtocolError, validate_client_message

LOG = logging.getLogger("comet.remote_sdr")


def load_backend() -> Any:
    target = os.environ.get("COMET_SDR_BACKEND", "")
    if ":" not in target:
        raise RuntimeError("COMET_SDR_BACKEND must be module:factory; no hardware backend is bundled.")
    module_name, factory_name = target.split(":", 1)
    factory = getattr(importlib.import_module(module_name), factory_name)
    backend = factory()
    for method in ("list_devices", "tune", "start_receive", "stop_receive"):
        if not callable(getattr(backend, method, None)):
            raise RuntimeError(f"SDR backend is missing required method: {method}")
    return backend


def load_tokens() -> dict[str, set[str]]:
    raw = os.environ.get("COMET_SDR_TOKENS_JSON", "")
    if not raw:
        raise RuntimeError("COMET_SDR_TOKENS_JSON must map bearer tokens to allowed device IDs.")
    parsed = json.loads(raw)
    if not isinstance(parsed, dict) or not parsed:
        raise RuntimeError("COMET_SDR_TOKENS_JSON must be a non-empty object.")
    return {str(token): set(map(str, ids)) for token, ids in parsed.items()
            if isinstance(ids, list) and ids}


async def capabilities(backend: Any) -> dict[str, DeviceCapabilities]:
    raw_devices = await backend.list_devices()
    result: dict[str, DeviceCapabilities] = {}
    for item in raw_devices:
        cap = DeviceCapabilities.from_mapping(item)
        if cap.device_id in result:
            raise RuntimeError("Backend reported duplicate device IDs.")
        result[cap.device_id] = cap
    return result


async def websocket_handler(request: web.Request) -> web.WebSocketResponse:
    token = request.headers.get("Authorization", "")
    if not token.startswith("Bearer "):
        raise web.HTTPUnauthorized(text="Bearer token required.")
    token = token[7:].strip()
    allowed = request.app["tokens"].get(token)
    if not allowed:
        raise web.HTTPUnauthorized(text="Invalid bearer token.")
    origin = request.headers.get("Origin", "")
    # Native Android clients may omit Origin; browsers must present an allowlisted origin.
    if origin and origin not in request.app["origins"]:
        raise web.HTTPForbidden(text="Origin is not allowed.")
    if request.headers.get("Sec-WebSocket-Protocol") != "comet-alert-rx-v1":
        raise web.HTTPBadRequest(text="Required WebSocket subprotocol missing.")

    ws = web.WebSocketResponse(protocols=("comet-alert-rx-v1",), heartbeat=25,
                               max_msg_size=16 * 1024)
    await ws.prepare(request)
    backend = request.app["backend"]
    active: set[str] = set()
    try:
        current = await capabilities(backend)
        for device_id in sorted(allowed):
            if device_id in current:
                await ws.send_json(current[device_id].as_message())
        async for frame in ws:
            if frame.type == WSMsgType.TEXT:
                try:
                    message = json.loads(frame.data)
                    kind, command = validate_client_message(message, current, allowed)
                    if kind == "hello":
                        await ws.send_json({"type": "rx.state", "state": "ready"})
                    elif kind == "rx.tune":
                        await backend.tune(command)
                        await ws.send_json({"type": "rx.state", "deviceId": command["deviceId"],
                                            "state": "tuned"})
                    elif kind == "rx.start":
                        device_id = command["deviceId"]
                        if device_id not in active:
                            await backend.start_receive(device_id, ws.send_json)
                            active.add(device_id)
                        await ws.send_json({"type": "rx.state", "deviceId": device_id,
                                            "state": "receiving"})
                    elif kind == "rx.stop":
                        device_id = command["deviceId"]
                        if device_id in active:
                            await backend.stop_receive(device_id)
                            active.discard(device_id)
                        await ws.send_json({"type": "rx.state", "deviceId": device_id,
                                            "state": "stopped"})
                except (json.JSONDecodeError, ProtocolError, KeyError, TypeError, ValueError) as exc:
                    await ws.send_json({"type": "error", "code": "invalid_request",
                                        "message": str(exc)})
                except Exception:
                    LOG.exception("SDR backend operation failed")
                    await ws.send_json({"type": "error", "code": "backend_error",
                                        "message": "Receiver backend operation failed."})
            elif frame.type == WSMsgType.ERROR:
                LOG.warning("WebSocket error: %s", ws.exception())
    finally:
        for device_id in tuple(active):
            try:
                await backend.stop_receive(device_id)
            except Exception:
                LOG.exception("Failed to stop receiver during disconnect")
    return ws


def create_app() -> web.Application:
    app = web.Application()
    app["backend"] = load_backend()
    app["tokens"] = load_tokens()
    origins = {item.strip() for item in os.environ.get("COMET_SDR_ALLOWED_ORIGINS", "").split(",")
               if item.strip()}
    if not origins:
        raise RuntimeError("COMET_SDR_ALLOWED_ORIGINS must contain explicit trusted origins.")
    app["origins"] = origins
    app.router.add_get("/v1/rx", websocket_handler)
    return app


def main() -> None:
    logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO"))
    cert = os.environ.get("COMET_SDR_TLS_CERT", "")
    key = os.environ.get("COMET_SDR_TLS_KEY", "")
    if not cert or not key:
        raise RuntimeError("TLS certificate and key are required; plaintext serving is disabled.")
    context = ssl.create_default_context(ssl.Purpose.CLIENT_AUTH)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(cert, key)
    web.run_app(create_app(), host=os.environ.get("COMET_SDR_BIND", "0.0.0.0"),
                port=int(os.environ.get("COMET_SDR_PORT", "8765")), ssl_context=context)


if __name__ == "__main__":
    main()
