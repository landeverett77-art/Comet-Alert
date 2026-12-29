# Verkada integration for Comet Alert

## Scope

Verkada Command camera inventory and read-only security events are a first-class external provider for Comet Alert when an organization connects an authorized tenant. They supplement, and do not replace, Comet Alert's existing GPS/Google Maps dashboard, BLE scanner, FSET monitor, or radio roadmap.

The local-network scanner and IP/PoE device classification remain core scanner capabilities even without a Verkada tenant. Actual PoE power, class, and port state must come from managed-switch APIs, SNMP, LLDP, or trusted device telemetry; otherwise report **unknown**.

Initial provider scope:
- Read camera inventory, status, site and location metadata.
- Ingest camera online/offline, tamper, motion, crowd and other authorized event types.
- Normalize events for the Comet Alert alert feed and map cameras only when valid coordinates exist.
- Add access-control, sensor and alarm event categories as separately permissioned read-only sources after the camera path is validated.
- Keep device writes, remote unlock, user/credential changes, camera configuration, and live video outside the initial release.

## Reference collection inspected

Repository: https://github.com/joelkverkada/VerkadaCommandAPI

The repository contains a Postman collection named **Verkada Command API** (collection v2.0.0), inspected from main at blob SHA 44f5f4faaf55e4b6d72000d7c442ebc98eb3bd29. It contains 89 requests grouped into API Tokens (1), Camera (27), Core (5), Access (31), Sensor (2), Guest (4), Alarm (2), Events (1), Viewing Station (1), Helix (9), and Webhook Models (6).

The collection is a reference, not an SDK or Android library. It includes both read and write operations. Comet Alert must select only read-only operations required by enabled tenant permissions. Do not import or execute the collection wholesale, and do not copy example credentials or identifiers.

Useful V1 reference operations include camera devices, alerts, camera analytics, access information, sensor alerts, audit logs and webhook event models. For new development, prefer Verkada's standardized V2 API where an equivalent endpoint exists. V1 remains supported, but official docs recommend V2 for new integrations.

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

The collection also documents V1 endpoints:
- GET /cameras/v1/devices for camera inventory.
- GET /cameras/v1/alerts for camera alerts.
- V1 pagination uses page_token and next_page_token.

Do not assume V1 and V2 response shapes or pagination are interchangeable. Always follow the current region-specific host, endpoint schema, permissions and official docs.

## Android client adapter added in this PR

The Android module adds Retrofit, Gson converter and OkHttp dependencies plus package com.example.cometalert.verkada:
- VerkadaGatewayApi: typed calls to Comet Alert's normalized camera and event routes.
- VerkadaGatewayClient: HTTPS-only Retrofit/OkHttp client with a runtime Comet Alert session-token provider.
- VerkadaModels: camera and normalized event DTOs.

Gateway contract:
- GET /v1/verkada/cameras returns a JSON array of camera objects.
- GET /v1/verkada/events?cursor=...&limit=100 returns { "events": [...], "next_cursor": "..." }.
- Camera fields: camera_id, camera_name, site_name, status, latitude, longitude.
- Event fields: event_id, event_type, occurred_at, camera_id, camera_name, site_name, latitude, longitude, severity.

These are Comet Alert gateway routes, not Verkada routes. The server implementation, tenant credential vault, webhook receiver, and authenticated app session provider are not included in this Android-only change. The adapter is not yet wired into the dashboard and remains inactive until those services exist. It fails closed if the gateway URL is not HTTPS or the session token is missing.

The existing native Activity, Google Maps dashboard, BLE scanner, GPS, and FSET monitor remain unchanged. The sample repository catherinejchen/verkada-android-interview is a cat/bird Compose sample, not a Verkada integration; only general networking architecture patterns were considered. No sample app code or embedded Unsplash key is imported.

## Server-side integration requirements

- Store top-level API keys and webhook secrets only in server-side secret storage.
- Use least-privilege read-only permissions for initial camera inventory and events.
- Generate/re-generate the 30-minute Verkada token on the server; never send it to Android.
- Validate webhook authenticity, schema, tenant ownership, replay and duplicate delivery.
- Acknowledge valid webhook requests promptly and process asynchronously.
- Apply rate limits, request-size limits, tenant isolation, and safe retry/backoff.
- Never log credentials, private camera URLs, or sensitive event payloads.
- Keep LPR, Person of Interest, and other personal data disabled unless explicitly authorized and needed.
- Keep live/historical video and all write operations disabled in the first release.
- Provide disconnect/revoke handling and clear unavailable/error states.

## Event normalization

Normalize provider events into a provider-neutral Comet Alert event:
- provider = verkada
- stable event_id where supplied
- normalized event_type while retaining the original provider type
- provider timestamp normalized to UTC
- camera/device and site identifiers
- optional coordinates only when valid and supplied by trusted metadata
- severity and source metadata for auditability

Deduplicate by provider plus stable event identifier. If none exists, use a documented deterministic fingerprint with a bounded deduplication window.

## Delivery plan

1. **Core network discovery** — authorized subnet scope, conservative rate limits and device fingerprinting.
2. **PoE/device classification** — IP-camera identification and managed-switch telemetry; unknown when unverified.
3. **Verkada server gateway** — tenant credential vault, token lifecycle, camera inventory, unified event ingestion, webhooks and deduplication.
4. **Android integration** — authenticated session provider, gateway adapter, repository/use-case layer and error/loading states.
5. **Dashboard** — scanner results, camera list, event feed and map markers using the existing Google Maps map.
6. **Verification** — tests for HTTPS enforcement, missing session token, token expiry on server, pagination, webhook validation, duplicate events, tenant isolation and offline recovery.

## Acceptance criteria

- Core PoE/IP discovery works independently of Verkada configuration.
- Verkada camera inventory and read-only events are first-class when a tenant is connected.
- No Verkada secret exists in APK, Git history or client logs.
- Existing Google Maps, BLE, GPS and FSET behavior is preserved.
- PoE power is shown only when verified by supported telemetry.
- Invalid/missing gateway configuration fails closed.
- Events are tenant-scoped, validated, deduplicated and recoverable after transient errors.
- No write, unlock, LPR, person-identification or video feature is enabled by default.

## Official documentation

- Introduction and V2 recommendation: https://apidocs.verkada.com/reference/introduction
- Quick start and token flow: https://apidocs.verkada.com/reference/quick-start-guide
- Token endpoint and 30-minute lifetime: https://apidocs.verkada.com/reference/postloginapikeyviewv2
- V2 unified events: https://apidocs.verkada.com/reference/geteventsviewv2
- V1 camera inventory: https://apidocs.verkada.com/v1/reference/getcamerainfoviewv1
- V1 camera alerts: https://apidocs.verkada.com/v1/reference/getnotificationsviewv1
- V1 pagination: https://apidocs.verkada.com/v1/reference/pagination
- Webhook security: https://apidocs.verkada.com/reference/securing-webhooks
- Webhook setup: https://apidocs.verkada.com/reference/build-webhooks
