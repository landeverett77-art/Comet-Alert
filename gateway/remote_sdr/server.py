"""Authenticated TLS 1.3 receive-only SDR control plane and framed IQ stream."""
from __future__ import annotations
import asyncio, importlib, json, logging, os, secrets, socket, ssl, struct, time
from datetime import datetime, timezone
from typing import Any
import jwt
from aiohttp import WSMsgType, web
from zeroconf import ServiceInfo
from zeroconf.asyncio import AsyncZeroconf
from protocol import DeviceCapabilities, ProtocolError, TxForbidden, validate_command

LOG = logging.getLogger("comet.remote_sdr")
SESSIONS: dict[str, dict[str, Any]] = {}
SESSION_LOCK = asyncio.Lock()

def audit(event: str, request: web.Request, **details: Any) -> None:
    # Structured security record; payload is bounded to avoid log injection/DoS.
    record = {"event":event,"clientId":request.get("client_id","unknown"),
              "ip":request.remote,"timestamp":datetime.now(timezone.utc).isoformat(),
              **details}
    LOG.warning(json.dumps(record, separators=(",",":"), default=str)[:4096])

def verify_token(token: str, key: str, issuer: str, audience: str) -> dict[str, Any]:
    claims = jwt.decode(token, key, algorithms=["HS256"], issuer=issuer,
                        audience=audience, options={"require":["exp","iat","iss","aud","sub"]})
    scopes = claims.get("scope", "")
    if "sdr:rx" not in (scopes.split() if isinstance(scopes, str) else scopes):
        raise jwt.InvalidTokenError("Required sdr:rx scope missing.")
    return claims

@web.middleware
async def auth_middleware(request: web.Request, handler):
    if request.path == "/healthz": return await handler(request)
    header = request.headers.get("Authorization", "")
    if not header.startswith("Bearer "):
        audit("AUTH_REJECTED", request, reason="missing_bearer")
        raise web.HTTPUnauthorized(text="Bearer token required.")
    try:
        claims = verify_token(header[7:].strip(), request.app["jwt_key"],
                              request.app["jwt_issuer"], request.app["jwt_audience"])
    except jwt.InvalidTokenError as exc:
        audit("AUTH_REJECTED", request, reason=str(exc))
        raise web.HTTPUnauthorized(text="Invalid or insufficiently scoped token.")
    request["claims"] = claims
    request["client_id"] = str(claims["sub"])
    # Crucially, no backend/device enumeration occurs in authentication middleware.
    return await handler(request)

def backend_for(request: web.Request) -> Any:
    if "backend" not in request.app:
        target = request.app["backend_factory"]
        module, factory = target.split(":", 1)
        request.app["backend"] = getattr(importlib.import_module(module), factory)()
    return request.app["backend"]

async def live_devices(request: web.Request) -> dict[str, DeviceCapabilities]:
    backend = backend_for(request)
    raw = await backend.list_devices()  # driver must enumerate RX only
    return {c.device_id:c for c in (DeviceCapabilities.from_mapping(x) for x in raw)}

def allowed_devices(request: web.Request) -> set[str]:
    value = request["claims"].get("device_ids", [])
    return set(map(str, value)) if isinstance(value, list) else set()

async def capabilities_handler(request: web.Request):
    devices = await live_devices(request)
    visible = [c.as_dict() for key,c in devices.items() if key in allowed_devices(request)]
    return web.json_response({"devices":visible,"txSupported":False,"receiveOnlyEnforced":True})

async def session_handler(request: web.Request):
    body = await request.json()
    device_id = str(body.get("deviceId",""))
    if device_id not in allowed_devices(request): raise web.HTTPForbidden(text="DEVICE_FORBIDDEN")
    devices = await live_devices(request)
    if device_id not in devices: raise web.HTTPNotFound(text="DEVICE_UNAVAILABLE")
    fmt = str(body.get("sampleFormat","CS16")).upper()
    if fmt not in {"CS16","CF32"}: raise web.HTTPBadRequest(text="Unsupported IQ sample format.")
    lease_id = secrets.token_urlsafe(24)
    ttl = min(max(int(body.get("ttlSeconds",60)),10),300)
    async with SESSION_LOCK:
        SESSIONS[lease_id] = {"deviceId":device_id,"clientId":request["client_id"],
                              "expires":time.time()+ttl,"sampleFormat":fmt}
    return web.json_response({"leaseId":lease_id,"ttlSeconds":ttl,"sampleFormat":fmt},status=201)

async def tune_handler(request: web.Request):
    body = await request.json()
    devices = await live_devices(request)
    backend = backend_for(request)
    device_id = str(body.get("deviceId",""))
    if device_id not in allowed_devices(request): raise web.HTTPForbidden(text="DEVICE_FORBIDDEN")
    operations = []
    for command, fields in (
        ("SET_CENTER_FREQ", ("centerFreqHz",)),
        ("SET_SAMPLE_RATE", ("sampleRateHz",)),
        ("SET_GAIN", ("gainElement","gainDb")),
        ("SET_BW", ("bandwidthHz",)),
    ):
        if command == "SET_CENTER_FREQ" and "centerFreqHz" not in body:
            continue
        if command != "SET_CENTER_FREQ" and not any(k in body for k in fields):
            continue
        request_data = {"command":command,"deviceId":device_id}
        request_data.update({k:body[k] for k in fields if k in body})
        _, checked = validate_command(request_data,devices,allowed_devices(request))
        operations.append(checked)
    if not operations: raise web.HTTPBadRequest(text="No RX tune settings supplied.")
    for checked in operations:
        await backend.tune_rx(checked)
    return web.json_response({"state":"tuned","deviceId":device_id,
                              "applied":operations})

async def tx_forbidden(request: web.Request):
    try: payload = await request.text()
    except Exception: payload = ""
    audit("TX_FORBIDDEN",request,method=request.method,path=request.path,
          rejectedPayload=payload[:1024],status=403)
    raise web.HTTPForbidden(text="TX_NOT_PERMITTED")

async def rx_stream(request: web.Request):
    lease_id = request.query.get("leaseId","")
    lease = SESSIONS.get(lease_id)
    if not lease or lease["clientId"] != request["client_id"] or lease["expires"] <= time.time():
        raise web.HTTPForbidden(text="RX_LEASE_INVALID")
    ws = web.WebSocketResponse(protocols=("comet-alert-rx-iq-v1",),heartbeat=20,
                               max_msg_size=4096)
    await ws.prepare(request)
    backend = backend_for(request)
    dropped = 0
    async def send_iq(frame: dict[str, Any], payload: bytes):
        nonlocal dropped
        header = json.dumps({**frame,"leaseId":lease_id,"droppedFrames":dropped},
                            separators=(",",":")).encode()
        packet = struct.pack("!I",len(header))+header+payload
        try: await asyncio.wait_for(ws.send_bytes(packet),timeout=0.5)
        except (asyncio.TimeoutError,ConnectionError):
            dropped += 1
    try:
        await backend.start_rx_iq(lease["deviceId"],lease["sampleFormat"],send_iq)
        async for msg in ws:
            if msg.type == WSMsgType.TEXT:
                try:
                    data=json.loads(msg.data)
                    cmd=str(data.get("command","")).upper()
                    if cmd in {"STOP_RX_STREAM","STOP_RX"}:
                        break
                    if cmd in {"START_TX_STREAM","WRITE_TX_SAMPLES","SET_TX_FREQ","SET_TX_GAIN","PTT","ENABLE_PA","ENABLE_BIAS_TEE"} or cmd.startswith("TX_"):
                        audit("TX_FORBIDDEN",request,rejectedPayload=msg.data[:1024],status=403)
                        await ws.send_json({"type":"error","code":"TX_NOT_PERMITTED","status":403})
                    else:
                        await ws.send_json({"type":"error","code":"COMMAND_NOT_ALLOWED","status":403})
                except json.JSONDecodeError:
                    await ws.send_json({"type":"error","code":"INVALID_JSON"})
            elif msg.type == WSMsgType.ERROR: break
    finally:
        await backend.stop_rx_iq(lease["deviceId"])
        await ws.close()
    return ws

def _advertise_ip() -> str:
    configured = os.environ.get("COMET_SDR_ADVERTISE_IP")
    if configured:
        return configured
    # On multi-homed hosts set COMET_SDR_ADVERTISE_IP explicitly (e.g. usb0).
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
        try:
            probe.connect(("10.255.255.255", 1))
            return probe.getsockname()[0]
        except OSError:
            return "127.0.0.1"


async def mdns_start(app: web.Application) -> None:
    hostname = os.environ.get("COMET_SDR_ADVERTISE_HOST", socket.gethostname()).split(".")[0]
    port = int(os.environ.get("COMET_SDR_PORT", "8443"))
    address = _advertise_ip()
    zeroconf = AsyncZeroconf()
    info = ServiceInfo(
        type_="_comet-sdr._tcp.local.",
        name=f"CometAlert-{hostname}._comet-sdr._tcp.local.",
        addresses=[socket.inet_aton(address)],
        port=port,
        properties={
            "hardware": os.environ.get("COMET_SDR_HARDWARE", "embedded-sdr"),
            "hostname": f"{hostname}.local",
            "txSupported": "false",
            "receiveOnlyEnforced": "true",
        },
        server=f"{hostname}.local.",
    )
    await zeroconf.async_register_service(info)
    app["mdns_client"] = zeroconf
    app["mdns_service"] = info
    LOG.info("mDNS service advertised as %s at %s:%s", info.name, address, port)


async def mdns_stop(app: web.Application) -> None:
    zeroconf = app.get("mdns_client")
    info = app.get("mdns_service")
    if zeroconf is not None:
        if info is not None:
            await zeroconf.async_unregister_service(info)
        await zeroconf.async_close()


def create_app() -> web.Application:
    app=web.Application(middlewares=[auth_middleware],client_max_size=16*1024)
    app["jwt_key"]=os.environ["COMET_SDR_JWT_KEY"]
    app["jwt_issuer"]=os.environ.get("COMET_SDR_JWT_ISSUER","comet-alert-gateway")
    app["jwt_audience"]=os.environ.get("COMET_SDR_JWT_AUDIENCE","comet-alert")
    app["backend_factory"]=os.environ["COMET_SDR_BACKEND"]
    app.on_startup.append(mdns_start)
    app.on_cleanup.append(mdns_stop)
    app.router.add_get("/healthz",lambda _: web.json_response({"status":"ok"}))
    app.router.add_get("/v1/capabilities",capabilities_handler)
    app.router.add_post("/v1/session",session_handler)
    app.router.add_post("/v1/rx/tune",tune_handler)
    app.router.add_get("/v1/rx/stream",rx_stream)
    app.router.add_route("*","/v1/tx",tx_forbidden)
    app.router.add_route("*","/v1/tx/{tail:.*}",tx_forbidden)
    return app

def main():
    logging.basicConfig(level=os.environ.get("LOG_LEVEL","INFO"))
    cert,key=os.environ.get("COMET_SDR_TLS_CERT",""),os.environ.get("COMET_SDR_TLS_KEY","")
    if not cert or not key: raise RuntimeError("TLS certificate and key required.")
    context=ssl.create_default_context(ssl.Purpose.CLIENT_AUTH)
    context.minimum_version=ssl.TLSVersion.TLSv1_3
    context.load_cert_chain(cert,key)
    web.run_app(create_app(),host=os.environ.get("COMET_SDR_BIND","0.0.0.0"),
                port=int(os.environ.get("COMET_SDR_PORT","8443")),ssl_context=context)

if __name__=="__main__": main()
