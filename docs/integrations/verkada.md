# Verkada integration for Comet Alert

## Scope

Add Verkada Command as an optional external camera and physical-security event source for Comet Alert. This integration supplements (and does not replace) Comet Alert's existing GPS/Google Maps dashboard, BLE scanner, FSET monitor, or radio roadmap.

Initial read-only capabilities:
- Register and list organization cameras and their site/location/status metadata.
- Receive camera alerts such as online/offline, tamper, motion, crowd, and Person of Interest notifications where enabled by the organization's Verkada permissions.
- Normalize incoming events into Comet Alert notifications and, when reliable camera coordinates are supplied, show camera locations on the existing Google Maps dashboard.
- Keep camera/access-control integration optional and isolated behind a provider adapter.

Access-control events may be added as a separate opt-in capability after the camera event flow is validated. Door unlock, credential changes, camera configuration changes, and other write operations are explicitly out of scope for the first release.

## Required architecture

Do not put a Verkada API key or API token in the Android APK, source code, app preferences, logs, or client-side configuration.

Use a small HTTPS integration service as the trust boundary:
1. An organization administrator creates a Verkada API key with the minimum required Camera read-only permissions.
2. The service stores that key in a server-side secret manager and exchanges it for a short-lived Verkada API token.
3. The service calls Verkada APIs and refreshes the token when it expires (tokens are valid for 30 minutes).
4. For near-real-time alerts, Verkada Command sends webhook POSTs to the service. The service validates the configured webhook secret according to Verkada's current webhook security requirements, acknowledges valid deliveries promptly, and queues normalized events.
5. Comet Alert authenticates to the service and retrieves normalized camera metadata and alert events. The Android app never receives Verkada credentials.

## Verkada API references

- Token creation: `POST https://api.verkada.com/token`, with the organization API key in `x-api-key`.
- Token-authenticated requests use `x-verkada-auth`.
- Current v2 camera inventory: `GET https://api.verkada.com/v2/cameras` (follow the current pagination contract).
- Camera alerts are documented at `GET https://api.verkada.com/cameras/v1/alerts`.
- Verkada webhooks can deliver camera, license-plate recognition, access-control, sensor, and alarm events without polling.

Use the API version and request/response schema currently published in Verkada's official documentation; do not infer endpoints from the third-party PowerShell module. The module at https://github.com/bepsoccer/verkadaModule is a community-maintained reference and its README explicitly says to use it at your own risk.

## Event normalization

Map provider events into a provider-neutral Comet Alert model:
- provider = `verkada`
- event_id = stable provider event identifier when supplied
- event_type = normalized category (camera_online, camera_offline, tamper, motion, crowd, poi, access, sensor, alarm)
- occurred_at = provider event timestamp, normalized to UTC
- camera_id / device_id = provider identifier
- camera_name / site_name = display metadata
- latitude / longitude = optional; only plot when valid provider coordinates are present
- severity = Comet Alert classification, preserving the original provider event type and payload reference

Deduplicate on provider plus event identifier. If no stable identifier exists, use a documented deterministic fingerprint and a bounded deduplication window. Preserve the original event timestamp and source metadata for auditability.

## Security and privacy requirements

- Request only the product scopes and read-only permissions required for the enabled features.
- Store API keys and webhook secrets only in server-side secret storage; never commit credentials.
- Do not log tokens, keys, webhook secrets, private camera URLs, or sensitive event payloads.
- Validate webhook authenticity and input schema before accepting events.
- Apply rate limits, request-size limits, replay/deduplication controls, and tenant/org isolation.
- Keep video/live-stream access disabled in the initial integration; it requires separate endpoint permissions and additional handling.
- Provide an explicit disconnect/revoke path and clear status when the Verkada connection is unavailable.
- Do not expose personal-identification or license-plate data in notifications unless the organization explicitly enables that event category and has authority to process it.
- Restrict network discovery to networks the operator owns or is authorized to assess; use conservative rate limits and avoid exploit attempts or credential guessing.
- Treat PoE power status as unknown unless confirmed by a supported managed-switch or device telemetry source.

## Delivery plan

1. **Network discovery baseline** — authorized subnet discovery, device fingerprinting, scan controls, and safe rate limits.
2. **PoE and camera classification** — managed-switch integrations for port/PoE telemetry, plus IP-camera and service identification.
3. **Verkada camera inventory** — token lifecycle, pagination, camera/site metadata, and normalized read-only response.
4. **Event ingestion** — secure webhook receiver, event validation, durable queue, deduplication, and normalized event API.
5. **Comet Alert client** — scanner results, camera inventory, alert feed, notification routing, and map markers using the existing Google Maps dashboard.
6. **Verification** — tests for discovery boundaries, device fingerprints, token expiry, pagination, malformed/duplicate webhook payloads, tenant isolation, and offline/recovery behavior; then validate against authorized network and Verkada test environments.

## Acceptance criteria

- PoE/IP-device scanning is part of the core Comet Alert scanner and does not depend on Verkada configuration.
- No Verkada secret is present in the APK, Git history, or client logs.
- Comet Alert remains useful when Verkada is not configured or is offline.
- PoE status is shown only when confirmed by a supported telemetry source; otherwise it is clearly marked unknown.
- Valid webhook events are acknowledged quickly and processed asynchronously.
- Duplicate events do not create duplicate Comet Alert notifications.
- Camera markers do not replace or interfere with the existing Google Maps dashboard.
- Tests cover scan authorization/rate limits, token expiry, API errors, pagination, webhook validation, and event deduplication.

## Official documentation

- https://apidocs.verkada.com/reference/quick-start-guide
- https://apidocs.verkada.com/reference/overview
- https://apidocs.verkada.com/reference/securing-webhooks
- https://apidocs.verkada.com/reference/build-webhooks
- https://apidocs.verkada.com/reference/getcamerainfoviewv1
- https://apidocs.verkada.com/v1/reference/getnotificationsviewv1
