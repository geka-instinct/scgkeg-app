# Engine adaptations (module -> app)

The engine in `app/src/main/assets/engine/` is forked from the SCGKEG
KernelSU module (`geka-instinct/scgkeg`) at commit
`b7d685a213cd72301ffcc358ea3c7f36ba785ebb`. The module project is
independent; nothing here reads or writes its state.

## What was copied

- `scripts/*.sh` + `scripts/oui.txt` — copied verbatim, no edits.
- `service.sh` (supervisor) — copied verbatim.
- `webroot-portal/` (portal page + `cgi-bin/register` + `cgi-bin/ping`) —
  copied verbatim.
- `LICENSE` (GPL-3.0) — copied verbatim.
- `module.prop` — **replaced** with an app identity file
  (`id=scgkeg-app`, `version=v0.1.0-app`). The engine's `common.sh`
  refuses to resolve its root without a `module.prop` next to it, so the
  file must exist; its contents are not used for shaping.

Not copied: `webroot/` (the KernelSU WebUI), `post-fs-data.sh`,
`uninstall.sh`, `action.sh`, tests, docs. The app UI replaces the WebUI.

## How paths are adapted (environment only, zero script edits)

`common.sh` already honours environment overrides, so adaptation needs
no changes to copied scripts. The app runs every engine script as root
with:

```
SCGKEG_ROOT=/data/adb/scgkeg-app/engine
SCGKEG_STATE_DIR=/data/adb/scgkeg-app/state
SCGKEG_CONFIG_DIR=/data/adb/scgkeg-app/state/config
SCGKEG_DATA_DIR=/data/adb/scgkeg-app/state/data
SCGKEG_RUN_DIR=/data/adb/scgkeg-app/state/run
SCGKEG_LOG_DIR=/data/adb/scgkeg-app/state/log
```

Install flow: assets are extracted to the app-private `filesDir/engine`,
then root copies them to `/data/adb/scgkeg-app/engine` and chmods the
scripts + portal CGIs `0755` (assets do not preserve exec bits).

Known leftovers, deliberately untouched in v1:

- `scripts/webui_status.sh` hardcodes the module state roots
  (`/data/adb/ksu/scgkeg` etc.) and ignores the environment. The app
  does not call it; it calls `hotspot.sh`, `qos_engine.sh`,
  `device_manager.sh`, `portal.sh` and `doctor.sh` directly.
- `common.sh` falls back to `/data/adb/modules/scgkeg` only if
  `$SCGKEG_ROOT/module.prop` is missing. The app always installs its
  own `module.prop` and sets `SCGKEG_ROOT`, so the fallback never fires.
- `KSU_BUSYBOX` defaults to `/data/adb/ksu/bin/busybox`; on devices
  without KernelSU that path is absent and `find_cmd` falls back to
  system tools. The portal HTTP server needs a busybox httpd — on a
  non-KernelSU device portal arm will fail loudly, by engine design.

## Behaviour differences vs the module

- No boot persistence in v1: there is no `post-fs-data` hook. The
  supervisor can be started from the app ("Start supervisor") and runs
  until reboot or its stop file; limits are reconciled on refresh.
- State is separate: app limits and module limits must not be run at
  the same time on the same interface (both would own handle `1:`).
  Uninstalling the app does not remove `/data/adb/scgkeg-app` or any
  tc/iptables rules it installed; clear limits first.

## v0.3.14: portal PR #54 port + app-side additions

Portal files were re-copied from the module PR #54 tree
(`feat/portal-all-http-registration`, head `c8ea12e` on main `b7d685a`,
local tree `~/workspace/scgkeg-allhttp/repo`): `scripts/portal.sh`,
`scripts/webui_job.sh`, `webroot-portal/index.html`,
`webroot-portal/cgi-bin/register` (`cgi-bin/ping` already matched).
This brings the `all-http-redirect` method (intercept all client
HTTP/80, registered-MAC exemptions first, honest DNS allowed and
counted, HTTPS tcp-reset, 200/302 probe-reply switch, clean 204 for
registered probes, real name+MAC+cookie registration with deletion).
Engine stamp: `b7d685a+pr54-c8ea12e+enforce1`.

App-only divergences inside the copied `portal.sh` (documented in its
header too):

- `portal_enforce` setting replaces the module's
  `SCGKEG_PORTAL_TEST_FULL_GATE` environment lock. Default off =
  internet OPEN for unregistered devices (preview). The Portal page
  switch is the only way to arm the full gate; arming still requires
  the server health check (httpd bound to the gateway, `/` and
  `/cgi-bin/ping` fetched, kernel rules read back) before any rule,
  and fail-open removes rules first if the server dies. If arming
  fails, the setting rolls back to open and the failing step is named.
- `portal.sh enforce-set 0|1` added; `disable` clears enforce.
- `method-set`/`reply-set` refuse while armed (set internet open
  first) so interception never changes live under connected clients.
- Default saved trial method is `all-http-redirect`.
- `portal.sh status` also reports `enforce=yes|no`.
- Registration is logged by MAC only (the registered name never enters
  the module log / diag export).
- `webui_job.sh` whitelist gained validated `enforce-set 0|1`.

App-side scripts live outside the engine, in
`app/src/main/assets/app-scripts/` with their own install dir
(`/data/adb/scgkeg-app/app-scripts`) and version stamp
(`v0.3.14-1`), run via `Engine.runAppScript`:

- `upload_methods.sh` — upload-limit method trials (hardware
  acceleration off + upstream HTB; BPF tethering offload off +
  per-device limits), one at a time, 60–600 s auto-revert watchdog,
  counters with pass-through %, explicit refusals, exact restore of
  the previous `tether_offload_disabled` value; eBPF/own-AP are
  read-only probes (documented only). BPF filter restore re-adds the
  exact saved filter when parseable, otherwise reports
  `needs-hotspot-restart` honestly.
- `hotspot_config.sh` — read-only root attempt to read the SoftAP
  SSID/password for the Wi-Fi join QR; output is base64 and never
  shown raw. The saved SSID/password live in app-private prefs only
  and are excluded from export/import, as are `portal_enforce` and
  the privacy-lock secret/hash.

QR codes are generated offline by the vendored Nayuki QR Code
generator (MIT, see `THIRD_PARTY_NOTICES`); payloads are verified by
independent ZXing decode in `scripts/qr-verify.py`.

The optional privacy lock (`AppLock.kt`) stores only a salted
PBKDF2 hash, wrapped by an Android Keystore AES-GCM key where
feasible; biometric unlock uses the framework `BiometricPrompt`
(API 28+, device-credential fallback on API 29+). It protects app
opening only, not the root engine files.
