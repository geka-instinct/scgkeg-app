# SCGKEG App

SCGKEG as a standalone Android app: hotspot traffic control (download
shaping, upload policing, per-device MAC-bound limits, captive-portal
status, doctor diagnostics) using **root** for control and **Shizuku**
for monitoring.

The app now presents nine independent pages: Overview, Bandwidth,
Devices, Portal, Traffic, Quotas, Diagnostics, Settings and Appearance.
Visual identity and navigation style remain separately selectable.

This is an independent fork of the SCGKEG shell engine (forked at
module commit `b7d685a`, portal from PR #54 `c8ea12e`). The KernelSU module project
(`geka-instinct/scgkeg`) is separate and untouched; the app keeps its
own engine copy and state under `/data/adb/scgkeg-app/` and never reads
or writes the module's `/data/adb/ksu/scgkeg`. Do not run app limits
and module limits on the same hotspot interface at the same time.

Author: GEKA (@GEKA_EP) · Channel: https://t.me/SCGKEG · License: GPL-3.0

## Root vs Shizuku — the honest split

| | Root (`su`) | Shizuku (shell uid 2000) |
|---|---|---|
| tc / iptables writes | ✅ CAP_NET_ADMIN | ❌ EPERM — no CAP_NET_ADMIN |
| Apply/clear limits | ✅ | ❌ never offered in UI |
| Doctor, portal, devices | ✅ | ❌ |
| Read tethering/wifi/neighbours | ✅ | ✅ monitor-only |

Shizuku alone cannot shape hotspot traffic; no app can, without root.
The UI says so, disables every limit control without root, and shows
the engine's own status/doctor output verbatim instead of claiming a
limit is enforced. Upload policing can additionally be bypassed by
hardware tethering offload on some devices — the engine reports that
honestly too.

## Architecture

- `app/src/main/assets/engine/` — the forked shell engine (scripts,
  supervisor, portal page). Shaping logic is not reimplemented in
  Kotlin; see `ADAPTATIONS.md` for exactly what was copied/changed.
- `RootShell.kt` — one persistent `su` session, queued commands with
  exit-code markers and timeouts (timeout = state unknown, never
  success). This replaces the WebUI's fresh-exec-per-button freezes.
- `Engine.kt` — asset extraction, root install to
  `/data/adb/scgkeg-app/engine`, env-based path adaptation.
- `ShizukuShell.kt` — Shizuku permission flow + a UserService (AIDL)
  running as shell uid for monitor reads.
- `MainActivity.kt` — classic Views UI: privilege status, hotspot
  status, global bandwidth limits, per-device limits, traffic analytics,
  quotas, diagnostics, settings and appearance. Every value comes from a
  real engine/root/Shizuku read, stamped with its read time.

## v0.3.16: nine independent pages

The former combined sections are now separate pages, with saved page
selection migrated to the matching section: Overview, Bandwidth, Devices,
Portal, Traffic, Quotas, Diagnostics, Settings and Appearance. The new
Traffic page contains analytics; global quotas have their own form and
apply action. Settings and Appearance are separate, while identity and
navigation preferences remain independent.

Requirements: Android 8.0+ (minSdk 26), rooted device for control;
Shizuku optional, for monitoring only.

## Auto-reactivation, backup, device names (v0.3.9)

Settings has expandable cards for:

- **Auto-reactivation** — toggles for auto-activate on device reboot
  and when the hotspot restarts (iface down→up detected by the live
  poll in-app and by the background service watcher while it is
  alive), plus the restore choice: *restore previous limits and
  settings* or *start fresh* (limits cleared first, device names and
  portal registrations kept either way). Reactivation only happens
  if the supervisor was wanted on; root/engine are re-probed first
  and the notification states what was restored or why it failed.
  Toggles off = manual activation only.
- **Backup: export / import** — one JSON file (SAF save/open) with
  device names, per-device/global limits, quotas, timers, portal
  registrations, engine settings and app settings including
  language. Engine files are an allowlist; no secrets are exported
  (portal rows are stripped to mac|label|first|last|state). Import
  validates format/version/paths, shows a preview summary, and only
  applies after confirmation; a running supervisor is restarted so
  it reconciles the restored files.
- **Per-device names** — each device card has a name field bound to
  its MAC, shown in the Devices list and as a name key under any
  output mentioning that MAC (limits, portal, analytics…). Display
  falls back to the DHCP hostname, then the MAC. Names persist and
  are included in export/import.

## Languages

English is the base/default language. The Appearance language picker
(dropdown, alphabetical) offers 12 languages: Chinese, Dutch,
Egyptian Arabic, English, French, German, Italian, Japanese, Korean,
Persian, Russian and Spanish — each labelled in the display language
with its own spelling in parentheses and a flag (Egypt for Arabic,
United Kingdom for English). Egyptian Arabic and Persian use RTL
layout. The choice is saved; existing users keep their saved choice.
`scripts/check-i18n.py` is a build gate: every UI string and every
plain-summary template must exist in every language table, with
matching `$placeholder` counts, or the build fails.

## Build

Canonical build is Gradle (wrapper pinned to Gradle 8.7, AGP 8.5.2,
Kotlin 1.9.24, JDK 17):

```
bash gradlew assembleDebug
```

`build-apk.sh` is an equivalent manual pipeline
(aapt2 → aidl → kotlinc → d8 → zipalign → apksigner) used to produce
the first debug APK in a sandbox where the Gradle daemon's loopback
TCP was blocked. It needs `JAVA_HOME`, `ANDROID_SDK` and `TOOLCHAIN`
(deps + kotlinc) in the environment.

App icon (GEKA, 2026-12-18): dark green/black field, glowing green
Wi-Fi arcs over a white transmission tower, green shield with white
padlock, `SCGKEG` in grey and `by GEKA` in green starting under `EG`.
Master artwork is `assets/icon/scgkeg-icon.png`; regenerate launcher
densities and the adaptive foreground with `scripts/generate-icon.py`.

APK naming rule (GEKA, 2026-12-18): the APK filename always carries
the version — `dist/scgkeg-app-v<versionName>.apk` (e.g.
`scgkeg-app-v0.3.4.apk`), never a bare `scgkeg-app-debug.apk`.
`build-apk.sh` reads `versionName`/`versionCode` from
`app/build.gradle.kts`, fails loudly if it cannot, and leaves
`dist/scgkeg-app-debug.apk` only as a local symlink to the versioned
file. Drive uploads replace the same Drive file in place (link
unchanged) and rename it to the new version each release.

## Warnings center + verified supervisor start (v0.3.9)

The Dashboard top has one expandable **Warnings and notices** center
(count + warning badge) collecting positive and negative notices —
supervisor stopped/running, permissions missing/granted, hotspot
on/off, no global limit, saved-vs-live policy drift, upload
bypass/unverified, portal off/down/preview/armed/server-dead, quota
near-exhaustion, doctor failures/warnings/clean, live updates off —
deduplicated by notice id. Tapping a notice jumps to its tab,
scrolls the controlling element into view and flash-highlights it
for 5 seconds.

Supervisor start is verified, never assumed: `Engine.startSupervisor`
clears the stop file and a provably stale lock (missing/dead pid —
the case `service.sh` itself refuses), detaches with `setsid`
(nohup fallback, stdin closed), then requires a live `service.sh`
pid with a heartbeat written at/after launch before returning
success. Failure returns the real diagnostics (launch output,
pid/lock/stop state, `supervisor.out`/`service.log` tails) and the
UI says plainly that it did not start. This fixes the 2026-12-18
false-success screenshot where a bare launch echo read as
"Supervisor started" while nothing was running.

## v0.3.14: upload-method trials, portal forcing, guest QR, privacy lock

- **Upload limit methods** (Settings): switchable five-minute trials with
  counters and automatic revert — (1) tethering hardware acceleration
  off + upstream-interface HTB (global only), (2) BPF tethering
  offload off so per-device limits apply. Own-eBPF and own-access-point
  are documented only with read-only probes. Success means the shaper
  counter sees at least 95% of the upload and client speed falls to
  the limit; anything less is shown honestly.
- **Portal forcing**: PR #54 `all-http-redirect` plus seven diagnostic
  methods and a 200/302 probe-reply switch, proven (or not) by the
  one-device two-minute trial with counters. The internet switch for
  unregistered devices defaults to OPEN; blocking is health-checked
  and fail-open.
- **Guest QR codes**: Wi-Fi join QR and registration-page QR side by
  side (one QR, one payload), generated offline (Nayuki, MIT). The
  Wi-Fi password is never exported.
- **Privacy lock** (optional, off by default): PIN/password and/or
  fingerprint/face, lock timing choices, salted hash only, excluded
  from export. It protects app opening, not root engine files.
