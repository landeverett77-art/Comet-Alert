# Remote-SDR reference and integration boundary

The local Remote-SDR fork contains only the upstream project README and
GPL-3.0 license; it does not contain the actual server source tree. The
upstream project publishes source and prebuilt single-board-computer images
as release assets.

## What it is

Remote-SDR is an external Linux-hosted SDR server controlled from a web
browser. Its signal processing uses GNU Radio Companion and JavaScript. The
upstream README lists support for ADALM-Pluto, HackRF One, RTL-SDR, SDRplay
RSP1/RSP1A, and SA818 hardware.

## How it relates to Comet Alert

- This is a separate Linux server / web-control system, not an Android SDK
  library and not a native Android RTL-SDR driver.
- Comet Alert's root-level remote SDR JavaScript files are retained as
  application-side prototype assets; they do not prove that the complete
  upstream server is bundled here.
- A future Android integration should connect to a defined, authenticated
  server API or WebSocket protocol. It should not package Raspberry Pi or
  Orange Pi system images into the APK.

## Source and license

- Upstream project: https://github.com/F1ATB/Remote-SDR
- Upstream source releases: https://github.com/F1ATB/Remote-SDR/releases
- The fork's license is GNU GPL v3. Preserve the accompanying LICENSE and
  attribution when copying or modifying GPL-covered source.
- The user's fork currently contains documentation and license only; no
  source files were available to migrate.

## Status

Reference documentation and license are preserved here. No upstream source
code or disk image was copied, and no Android integration is claimed.