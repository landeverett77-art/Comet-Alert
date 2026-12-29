# Verkada and remote-view integration for Comet Alert

## Scope

Verkada Command camera inventory and read-only security events are a first-class external provider for Comet Alert when an organization connects an authorized tenant. They supplement, and do not replace, Comet Alert's existing GPS/Google Maps dashboard, BLE scanner, FSET monitor, or radio roadmap.

The local-network scanner and IP/PoE device classification remain core scanner capabilities even without a Verkada tenant. Actual PoE power, class, and port state must come from managed-switch APIs, SNMP, LLDP, or trusted device telemetry; otherwise report **unknown**.

### Included capabilities

- Read camera inventory, status, site and location metadata.
- Ingest camera online/offline, tamper, motion, crowd and other authorized event types.
- Normalize events for the Comet Alert alert feed and map cameras only when valid coordinates exist.
- Receive device location and proximity observations from the authorized GPS/BLE scanner.
- Offer selectable map view modes using the existing Google Maps dashboard: street, satellite/earth, hybrid, and terrain where supported by the Maps SDK.
- Upload explicitly enabled location/proximity events to an authenticated Comet Alert remote-view service so authorized users can view permitted devices and events remotely.
- Keep encrypted credential storage and two-factor authentication for administrator access as required server-side controls.
- Add access-control, sensor and alarm event categories as separately permissioned read-only sources after the camera path is validated.

### Explicit exclusions

- Do not include MQTT object-position monitoring.
- Do not include virtual-camera infrastructure, virtual-camera feeds, or virtual-camera provisioning.
- Do not add remote unlock, device writes, user/credential changes, camera configuration, or live video to the initial release.
- Do not upload continuous location history by default. Upload only the event/location data enabled by the user or organization policy.

## Reference repositories inspected

### Verkada API collection

Repository: https://github.com/joelkverkada/VerkadaCommandAPI

The repository contains a Postman collection named **Verkada Command API** (collection v2.0.0), inspected from main at blob SHA 44f5f4faaf55e4b6d72000d7c442ebc98eb3bd29. It contains 89 requests grouped into API Tokens (1), Camera (27), Core (5), Access (31), Sensor (2), Guest (4), Alarm (2), Events (1), Viewing Station (1), Helix (9), and Webhook Models (6).

The collection is a reference, not an SDK or Android library. It includes both read and write operations. Comet Alert must select only read-only operations required by enabled tenant permissions. Do not import or execute the collection wholesale, and do not copy example credentials or identifiers.

For new development, prefer Verkada's standardized V2 API where an equivalent endpoint exists. Always follow the current region-specific host, endpoint schema, permissions and official documentation.

### vFusion

Repository: https://github.com/PacketTrace/vFusion

Use vFusion only as an architectural reference for applicable Verkada API workflows, webhook validation, event classification, and administrative security patterns. Do not bring over its MQTT object-position monitoring or virtual-camera infrastructure. Do not adopt unrelated subsystems simply because they exist in the reference project.

## API authentication and endpoints

Verkada uses a two-key flow:
1. An organization administrator creates a top-level API key with minimum required product permissions and critical-endpoint permissions disabled unless specifically required.
2. A trusted server exchanges it using POST https://{region}.verkada.com/token with x-api-key.
3. The server receives a short-lived token valid for 30 minutes.
4. The server sends that token in x-verkada-auth for Verkada API calls.
5. The Android application authenticates only to the Comet Alert gateway. It never receives the Verkada key or token.

For new integration work, official V2 documentation describes:
- GET /v2/cameras?limit=100 for camera inventory.
- GET /v2/events for unified camera, access-control and sensor events.
- V2 cursor/limit pagination, following each endpoint's current contract.

Do not assume V1 and V2 response shapes or pagination are interchangeable.

## Android client and map presentation

The Android application retains its existing native Activity, Google Maps dashboard, GPS, BLE scanner, FSET monitor and local-network scanner.

Map presentation modes:
- **Street:** conventional street and road map.
- **Satellite / Earth:** aerial imagery and geographic context.
- **Hybrid:** satellite imagery with labels and roads.
- **Terrain:** terrain presentation where supported by the configured Google Maps SDK.

The selected map mode is a presentation preference. Switching modes must not change scanner permissions, location collection, event upload settings, or the selected remote-view devices.

Location/proximity input:
- Receive GPS location updates through Android's location APIs when the user has granted the relevant permission.
- Receive BLE proximity observations from the existing authorized scanner.
- Represent proximity as a timestamped observation with source, device identifier, and available signal/accuracy metadata. Do not convert BLE signal strength into an exact distance unless a calibrated ranging source supports it.
- Distinguish current location from stale last-known location and show the observation time.
- Respect Android foreground/background location rules and clearly indicate when background tracking is active.

Remote-view upload:
- Upload only the location/proximity events selected by the user or organization policy.
- Use HTTPS with authenticated, short-lived Comet Alert app sessions; never send Verkada credentials or tokens to the Android client.
- Scope every upload to the authenticated user, organization, and registered device.
- Include event ID, observed timestamp, source (GPS or BLE), device ID, and only the location/proximity fields needed by the remote-view experience.
- Queue briefly during network loss, retry with bounded backoff, deduplicate by event ID, and allow the user or administrator to pause uploads and revoke a device.
- Do not make the remote-view feature a public location feed. Require authorization on every read and write.

Proposed Comet Alert gateway contract (to be implemented and versioned by the backend):
- POST /v1/remote-view/location-events accepts a batch of authorized location/proximity observations.
- GET /v1/remote-view/devices lists only devices visible to the authenticated account.
- GET /v1/remote-view/location-events?device_id=...&after=... returns authorized, retained observations.
- Responses must identify retention limits and whether a location is live, delayed, stale, or unavailable.

These are Comet Alert gateway routes, not Verkada routes. They are an interface proposal, not a claim that the remote-view backend is already deployed.

## Administrator and credential security

- Store Verkada API keys, webhook secrets and other provider credentials only in encrypted server-side secret storage, using managed key encryption or an equivalent KMS-backed envelope-encryption design.
- Never store provider credentials in the APK, Android preferences, client databases, source control, or logs.
- Require two-factor authentication for administrator sign-in and sensitive account/security changes. Use a standards-based second factor and recovery process; do not invent or store one-time codes in application logs.
- Enforce role-based authorization, organization/tenant isolation, session expiry, rate limits and audit logging.
- Require explicit authorization before enabling remote location upload; provide visible status, pause/disable controls, retention policy and device revocation.
- Validate webhook authenticity, schema, tenant ownership, replay and duplicate delivery.
- Never log credentials, private camera URLs, or sensitive event payloads.
- Keep LPR, Person of Interest, and other personal data disabled unless explicitly authorized and needed.

## Event normalization

Normalize provider events into a provider-neutral Comet Alert event:
- provider = verkada
- stable event_id where supplied
- normalized event_type while retaining the original provider type
- provider timestamp normalized to UTC
- camera/device and site identifiers
- optional coordinates only when valid and supplied by trusted metadata
- severity and source metadata for auditability

Normalize location/proximity observations separately from security events:
- observation_id
- registered device and account/organization scope
- observed_at in UTC
- source = gps or ble
- coordinates and accuracy only for GPS observations
- BLE peripheral identifier and available signal metadata for proximity observations
- upload/receipt timestamp and freshness state

Deduplicate by provider/device plus stable event or observation identifier. If none exists, use a documented deterministic fingerprint with a bounded deduplication window.

## Delivery plan

1. **Core network discovery** — authorized subnet scope, conservative rate limits and device fingerprinting.
2. **PoE/device classification** — IP-camera identification and managed-switch telemetry; unknown when unverified.
3. **Verkada server gateway** — tenant credential vault, token lifecycle, camera inventory, unified event ingestion, webhooks and deduplication.
4. **Administrator security** — encrypted credential storage, administrator two-factor authentication, roles, audit trail and tenant isolation.
5. **Location and remote view** — receive GPS/BLE proximity observations, add authenticated opt-in upload, remote device/event views, retention and revocation.
6. **Dashboard** — preserve Google Maps and add street/satellite/hybrid/terrain map modes, scanner results, camera list, event feed and authorized remote-view status.
7. **Verification** — tests for HTTPS enforcement, missing session token, token expiry on server, pagination, webhook validation, duplicate events, tenant isolation, location permission changes, upload opt-out, revocation and offline recovery.

## Acceptance criteria

- Core PoE/IP discovery works independently of Verkada configuration.
- Verkada camera inventory and read-only events are first-class when a tenant is connected.
- No Verkada secret exists in APK, Git history or client logs.
- Provider credentials are encrypted at rest server-side and administrator access requires two-factor authentication.
- Existing Google Maps, BLE, GPS and FSET behavior is preserved.
- Street, satellite/earth, hybrid and supported terrain view modes are selectable without changing data-collection settings.
- GPS and BLE proximity observations are timestamped and clearly distinguished; stale observations are not presented as live.
- Remote-view uploads are opt-in/organization-authorized, HTTPS-only, tenant-scoped, authenticated, deduplicated and revocable.
- No MQTT object-position monitoring or virtual-camera infrastructure is included.
- No write, unlock, LPR, person-identification or video feature is enabled by default.
- Invalid/missing gateway configuration fails closed and transient failures recover safely.

## Official documentation

- Introduction and V2 recommendation: https://apidocs.verkada.com/reference/introduction
- Quick start and token flow: https://apidocs.verkada.com/reference/quick-start-guide
- Token endpoint and 30-minute lifetime: https://apidocs.verkada.com/reference/postloginapikeyviewv2
- V2 unified events: https://apidocs.verkada.com/reference/geteventsviewv2
- Webhook security: https://apidocs.verkada.com/reference/securing-webhooks
- Webhook setup: https://apidocs.verkada.com/reference/build-webhooks
