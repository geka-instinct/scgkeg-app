#!/system/bin/sh
# SCGKEG — captive portal engine
# Author: GEKA (@GEKA_EP)
# Channel: https://t.me/SCGKEG
#
# A client that connects to the hotspot gets a page and presses one button.
# The device is then known by its MAC address, which is the only key that
# survives the address it was handed changing (an IP-keyed portal logs the
# client out on the next DHCP renewal). The MAC comes from the neighbour
# table, never from the request: an address is not an identity.
#
# Commands:
#   arm                   start the server, verify it, install the gate
#                         (gate only when portal + portal_enforce are on)
#   down                  remove the gate (verified), stop the server
#   ensure|reconcile|tick converge to the settings, fail-open first; safe
#                         to call from the supervisor, a foreground
#                         service, boot, or an app timer -- fail-open does
#                         not depend on the supervisor alone. Arming the
#                         gate or a trial also starts a small watchdog
#                         that calls reconcile until the gate/trial ends.
#   health-tick           health-only fail-open check: expire a stale
#                         trial, and remove (verified) an armed gate
#                         whose server/rules/interface is unhealthy.
#                         It NEVER arms the gate or preview; arming
#                         stays with tick/reconcile or an explicit
#                         user action. This is what the foreground
#                         service and boot path call.
#   register MAC [LABEL]  let one device through the gate
#   unregister MAC        take one device out of the gate
#   list                  print the registered devices
#   status                one line: state, interface, gateway, clients, server
#   resolve               print the HTTP server that would be used, or nothing
#   sweep                 remove our chains when no state record exists
#   mac-for-ip IP         print the MAC that address resolves to
#   pending               devices connected but not registered: mac|ip|state
#
# The gate is a jump, never a policy. `iptables -P FORWARD DROP` is what every
# Android portal project in the survey does, and it is how a portal turns into
# a hotspot with no internet that nobody can sign in to. This script never
# writes a policy rule: it adds one jump, and removing that jump restores
# exactly the state the module found.
#
# App adaptation (v0.3.14, documented in ADAPTATIONS.md): this copy is
# PR #54 (c8ea12e, all-http-redirect + real registration) plus the
# user-facing portal_enforce setting below, which replaces the
# module's SCGKEG_PORTAL_TEST_FULL_GATE environment lock. Default is
# OFF (internet open for unregistered devices); the full gate arms
# only when the user explicitly switches it on, and only after the
# server health check inside portal_arm passes. Registration is
# logged by MAC only, never by name, so a shared diag bundle cannot
# carry a registered name.
#
# Fail-open invariant: rules exist only while a proven-working server is
# listening. If the server cannot be resolved, started, probed or read back,
# no rules are installed. If a live portal's server dies, the gate comes down
# first and the restart is attempted second. Removal is read back: down /
# reconcile return non-zero and status shows removal=failed while any jump
# or chain of ours is still in the kernel, never a claimed open net.
# The full gate always uses all-http-redirect (status gate_method=...);
# portal_method selects only the one-device trial method.

case "$0" in
    */*) MODDIR=${0%/*} ;;
    *) MODDIR=. ;;
esac
SCRIPTDIR="$MODDIR"
[ -f "$SCRIPTDIR/common.sh" ] || SCRIPTDIR="${MODDIR%/scripts}/scripts"
ROOTDIR=${SCRIPTDIR%/scripts}
[ -n "$ROOTDIR" ] || ROOTDIR=.

# shellcheck disable=SC1091
. "$SCRIPTDIR/common.sh" || { printf 'portal.sh: common.sh is missing\n' >&2; exit 1; }

KSU_BUSYBOX="/data/adb/ksu/bin/busybox"

PORTAL_DIR="$SCGKEG_DATA_DIR/portal"
CLIENTS_FILE="$PORTAL_DIR/clients.tsv"
SNAPSHOT_FILE="$SCGKEG_DATA_DIR/clients.snapshot"
STATE_FILE="$SCGKEG_RUN_DIR/portal.state"
TRIAL_FILE="$SCGKEG_RUN_DIR/portal.trial"
RECEIPT_FILE="$SCGKEG_RUN_DIR/portal.receipt"
TRIAL_ADDRESS=192.0.2.1
# The trial writes its own evidence before anything clears it: a failed
# trial has three causes that look identical from the client, and the rule
# and its counters are gone within a minute of the window closing.
TRIAL_EVIDENCE="$SCGKEG_RUN_DIR/portal.trial.evidence"
TRIAL_RAW_CHAIN="SCGKEG_TRIAL_RAW"
TRIAL_PROBE_CHAIN="SCGKEG_TRIAL_PROBE"
TRIAL_FWD_CHAIN="SCGKEG_TRIAL_FWD"
ERROR_FILE="$SCGKEG_DATA_DIR/portal.error"
PID_FILE="$SCGKEG_RUN_DIR/portal.pid"
SERVER_LOG="$SCGKEG_LOG_DIR/portal-httpd.log"
WEBROOT="$ROOTDIR/webroot-portal"
HTTPD_CONF="$SCGKEG_CONFIG_DIR/portal-httpd.conf"
IFACE_FILE="$SCGKEG_RUN_DIR/active_iface"

CHAIN="SCGKEG_PORTAL"
NAT_CHAIN="SCGKEG_PORTAL_NAT"
# The gate has to hold IPv6 too. iptables and ip6tables are separate rule sets,
# so a v4-only gate is a gate an IPv6 client walks around: it never sees the
# page and never registers. Same shape as the v4 chain, no NAT (there is
# nothing to redirect an IPv6 client to; the page is served over v4).
CHAIN6="SCGKEG_PORTAL6"
V6_FILE="$SCGKEG_RUN_DIR/portal.v6"
# Liveness is not the pid. A hung httpd is a live process with a dead page:
# the gate stays up, clients are blocked and nobody can register. So the two
# requests arming already makes are repeated each supervisor cycle.
# The first failed local probe takes interception down until a fresh arm.
PROBE_FILE="$SCGKEG_RUN_DIR/portal.probe"
PROBE_TICKS="$SCGKEG_RUN_DIR/portal.probe.ticks"
PROBE_EVERY=${SCGKEG_PORTAL_PROBE_EVERY:-1}
RETRY_FILE="$SCGKEG_RUN_DIR/portal.retry"
RETRY_PAUSE=${SCGKEG_PORTAL_RETRY_PAUSE:-300}
SETTINGS="$SCGKEG_CONFIG_DIR/settings.conf"
REMOVAL_FILE="$SCGKEG_RUN_DIR/portal.removal"
WATCHDOG_PID_FILE="$SCGKEG_RUN_DIR/portal.watchdog.pid"
PROC_DIR="${SCGKEG_PROC_DIR:-/proc}"
# A page receipt authorizes a trial for one MAC; it expires, so a hit from
# long ago cannot arm interception against a device that has moved on.
RECEIPT_TTL="${SCGKEG_PORTAL_RECEIPT_TTL:-600}"
case "$RECEIPT_TTL" in '' | *[!0-9]* | 0) RECEIPT_TTL=600 ;; esac
WATCHDOG_INTERVAL="${SCGKEG_PORTAL_WATCHDOG_INTERVAL:-10}"
case "$WATCHDOG_INTERVAL" in '' | *[!0-9]* | 0) WATCHDOG_INTERVAL=10 ;; esac
[ "$WATCHDOG_INTERVAL" -ge 5 ] || WATCHDOG_INTERVAL=5
[ "$WATCHDOG_INTERVAL" -le 300 ] || WATCHDOG_INTERVAL=300

# Every iptables call waits for the xtables lock (-w, bounded): netd holds
# it while reconfiguring tethering, and an unbounded wait would hang the
# caller, while no wait made removal fail silently under contention.
ipt() {
    # shellcheck disable=SC2086 # $IPT may be "busybox iptables"
    $IPT -w 5 "$@"
}
ipt6() {
    # shellcheck disable=SC2086 # $IPT6 may be "busybox ip6tables"
    $IPT6 -w 5 "$@"
}

portal_lower() {
    printf '%s' "${1:-}" | "$SCGKEG_TR" 'A-Z' 'a-z'
}

# Receipt file: mac|epoch. A legacy mac-only record has no epoch and is
# stale by definition. Prints the MAC only while fresh.
portal_receipt_fresh_mac() {
    [ -f "$RECEIPT_FILE" ] || return 1
    _prfm_raw=$(scgkeg_trim "$("$SCGKEG_CAT" "$RECEIPT_FILE" 2>/dev/null)")
    _prfm_mac=$(portal_lower "${_prfm_raw%%|*}")
    _prfm_at=${_prfm_raw#*|}
    [ "$_prfm_at" != "$_prfm_raw" ] || return 1
    scgkeg_valid_mac "$_prfm_mac" || return 1
    case "$_prfm_at" in '' | *[!0-9]*) return 1 ;; esac
    _prfm_now=$(scgkeg_now) || return 1
    case "$_prfm_now" in '' | *[!0-9]*) return 1 ;; esac
    [ "$_prfm_now" -ge "$_prfm_at" ] && [ $((_prfm_now - _prfm_at)) -le "$RECEIPT_TTL" ] || return 1
    printf '%s\n' "$_prfm_mac"
}

portal_receipt_state() {
    if portal_receipt_fresh_mac >/dev/null 2>&1; then
        printf 'fresh\n'
    elif [ -f "$RECEIPT_FILE" ]; then
        printf 'stale\n'
    else
        printf 'none\n'
    fi
}

portal_removal_mark() {
    if [ "$1" = ok ]; then
        printf 'ok\n' > "$REMOVAL_FILE" 2>/dev/null || true
    else
        printf 'failed %s\n' "${2:-unknown}" > "$REMOVAL_FILE" 2>/dev/null || true
        portal_log "rule removal FAILED and is still in the kernel: ${2:-unknown}"
    fi
}

portal_removal_word() {
    _prw=$(scgkeg_trim "$("$SCGKEG_CAT" "$REMOVAL_FILE" 2>/dev/null)")
    case "$_prw" in
        failed*) printf 'failed\n' ;;
        ok) printf 'ok\n' ;;
        *) printf 'unknown\n' ;;
    esac
}

usage() {
    "$SCGKEG_CAT" <<'EOF'
portal.sh — SCGKEG captive portal

  arm [preview]         start the server and verify it; install the gate only
                        with the preview argument absent AND the
                        portal_enforce setting =1 (user switch, default 0:
                        internet open for unregistered devices)
  down                  remove whatever was installed, stop the server
  ensure|reconcile|tick converge to the settings (fail-open health check,
                        trial expiry, registration expiry, verified rule
                        removal); callable by supervisor, foreground
                        service, boot or app timer, not supervisor-only
  health-tick           health-only: expire a stale trial and remove an
                        unhealthy armed gate (verified); never arms
  preview-mode          print the recorded state word (preview, armed, down)
  register MAC [LABEL]  let one device through
  unregister MAC        take one device out
  list                  print the registered devices
  status                one line of state
  resolve               print the HTTP server that would be used
  sweep                 remove our chains when no state record exists
  mac-for-ip IP         print the MAC that address resolves to
  client-request IP HOST
                        record a CGI request: the receipt a trial needs
  trial MAC [METHOD]    arm the one-device trial for two minutes from the
                        last CGI hit from that device (any Host, probe
                        hosts included); refused for a registered MAC.
                        METHOD is one of redirect (default),
                        dnat-gateway, dnat-loopback, redirect-altport,
                        redirect-all, probe, probe-ips, all-http-redirect.
                        Without METHOD the saved portal_method setting is used
  method                print the saved trial interception method
  method-set METHOD     save the trial interception method (validated)
  reply                 print the saved probe reply style (200 or 302)
  reply-set STYLE       save the probe reply style (200 in place, 302 redirect)
  delete MAC            remove one registration entirely (retest from zero)
  whoami MAC [COOKIE]   registered|name|expires|cookie_match for one device
  trial-stop            remove the trial and its chains
  trial-report          what the trial armed against, and whether the rule,
                        the counters and the log saw anything
  trial-evidence        the snapshot the trial wrote before it was cleared
  diagnose              the portal's rules, counters, neighbours and CGI log
  enforce-set 0|1       internet for unregistered devices: 0=open (default),
                        1=blocked until they register (health-checked,
                        fail-open; refused with the failing step named)
  enable | disable      write the portal setting and let the tick apply it;
                        disable also clears portal_enforce
EOF
}

# --- config -----------------------------------------------------------------

portal_enabled() {
    [ "$(scgkeg_get_config "$SETTINGS" portal 2>/dev/null)" = "1" ]
}

# The user's explicit switch: 1 = unregistered devices are blocked
# until they register. Anything else (unset included) means open.
portal_enforce_enabled() {
    [ "$(scgkeg_get_config "$SETTINGS" portal_enforce 2>/dev/null)" = "1" ]
}

# The interception methods the one-device trial can switch between, so a
# device test can tell which mechanism this ROM actually honours instead of
# guessing. Every method is trial-scoped: one MAC, two minutes, no FORWARD
# DROP, and the full gate stays off. redirect is the shipped default and the
# only method the full gate uses; the others exist to be proven or ruled out
# on the device, one at a time, from the WebUI selector.
#   redirect         documentation address -> REDIRECT to local :80
#   dnat-gateway     documentation address -> DNAT to <gateway>:80
#   dnat-loopback    documentation address -> DNAT to 127.0.0.1:80
#   redirect-altport documentation address -> REDIRECT to a second page
#                    server on :8080 (is port 80 itself the problem?)
#   probe-ips        only Android's own probe addresses, plus the :443 reset
#   redirect-all     every plain-HTTP request from the device -> local :80
#   probe            redirect-all plus an immediate TCP reset on :443, the
#                    shape that makes Android raise its sign-in prompt
#   all-http-redirect
#                    the discovery recipe the nine-project comparison found
#                    repeated wherever a portal actually answers a probe,
#                    bundled in one trial: every plain-HTTP request from the
#                    device is REDIRECTed to the page with registered-MAC
#                    RETURN exemptions first, DNS is left honest (port 53
#                    allowed through, never blocked, counted), and :443 is
#                    reset so the HTTP and HTTPS probes agree the network
#                    is a portal. One device, two minutes, own chains only.
portal_trial_method_valid() {
    case "${1:-}" in
        redirect | dnat-gateway | dnat-loopback | redirect-altport | redirect-all | probe | probe-ips | all-http-redirect) return 0 ;;
        *) return 1 ;;
    esac
}

portal_trial_method() {
    _ptm_method=$(scgkeg_get_config "$SETTINGS" portal_method 2>/dev/null)
    portal_trial_method_valid "${_ptm_method:-}" || _ptm_method=all-http-redirect
    printf '%s\n' "$_ptm_method"
}

# Methods that match every destination, not only the documentation address.
portal_trial_method_all() {
    case "${1:-}" in
        redirect-all | probe | probe-ips | all-http-redirect) return 0 ;;
        *) return 1 ;;
    esac
}

# How the page answers a captive-portal probe that was redirected to it:
# 200 serves the register page in place of the probe reply (6lj, rupta1),
# 302 sends the client to the portal page (devoajit). Which one makes a
# given client raise its sign-in prompt is a device question, so it is a
# switch, persisted like the method and read at trial arm time.
portal_reply_valid() {
    case "${1:-}" in
        200 | 302) return 0 ;;
        *) return 1 ;;
    esac
}

portal_reply_style() {
    _prs_style=$(scgkeg_get_config "$SETTINGS" portal_reply 2>/dev/null)
    portal_reply_valid "${_prs_style:-}" || _prs_style=200
    printf '%s\n' "$_prs_style"
}

portal_log() {
    scgkeg_log "portal: $*"
}

# Every failure names the step that failed, in the log and in portal.error,
# so "the portal did not arm" is never a mystery on a phone with no shell.
portal_fail() {
    _step="$1"
    _why="$2"
    portal_log "arm refused at step '$_step': $_why"
    scgkeg_atomic_write "$ERROR_FILE" "step=$_step why=$_why" 2>/dev/null || true
    return 1
}

# --- what the module currently looks like -----------------------------------

portal_iface() {
    [ -f "$IFACE_FILE" ] || return 1
    _iface=$(scgkeg_trim "$("$SCGKEG_CAT" "$IFACE_FILE" 2>/dev/null)")
    scgkeg_valid_iface "$_iface" || return 1
    printf '%s\n' "$_iface"
}

portal_gateway() {
    _pg_iface="$1"
    # -o keeps the interface name, the "inet" token and the address on one
    # line, which is the only form that parses the same on Android and in the
    # test double.
    "$SCGKEG_IP" -o -4 addr show dev "$_pg_iface" 2>/dev/null \
        | "$SCGKEG_AWK" '
            {
                for (i = 1; i < NF; i++) {
                    if ($i == "inet") { cidr = $(i + 1); sub(/\/.*/, "", cidr); print cidr; exit }
                }
            }'
}

portal_state_field() {
    _field="$1"
    [ -f "$STATE_FILE" ] || return 1
    "$SCGKEG_AWK" -F'|' -v f="$_field" '
        $1 == "armed" || $1 == "degraded" || $1 == "preview" { if (f == "state") print $1; else if (f == "iface") print $2; else if (f == "gw") print $3; else if (f == "fails") print $4 }
    ' "$STATE_FILE" 2>/dev/null | "$SCGKEG_SED" -n '1p'
}

portal_armed() {
    [ "$(portal_state_field state 2>/dev/null)" = "armed" ]
}

portal_write_state() {
    _st="$1"
    _si="$2"
    _sg="$3"
    _sf="$4"
    scgkeg_atomic_write "$STATE_FILE" "$_st|$_si|$_sg|${_sf:-0}"
}

portal_clear_state() {
    "$SCGKEG_RM" -f "$STATE_FILE" 2>/dev/null || true
}

# --- binaries ---------------------------------------------------------------

# Resolved once per process, in the module's usual order: an explicit
# override for tests, the ROM's binary, the KernelSU BusyBox applet, PATH.
portal_iptables_resolve() {
    if [ -n "${SCGKEG_IPTABLES:-}" ]; then
        scgkeg_cmd_usable "$SCGKEG_IPTABLES" && { printf '%s\n' "$SCGKEG_IPTABLES"; return 0; }
        return 1
    fi
    for _ipt in /system/bin/iptables /system/xbin/iptables; do
        [ -x "$_ipt" ] && { printf '%s\n' "$_ipt"; return 0; }
    done
    if [ -x "$KSU_BUSYBOX" ] && "$KSU_BUSYBOX" --list 2>/dev/null | "$SCGKEG_GREP" -qx 'iptables'; then
        printf '%s iptables\n' "$KSU_BUSYBOX"
        return 0
    fi
    if command -v iptables >/dev/null 2>&1; then
        command -v iptables
        return 0
    fi
    return 1
}

portal_sha256() {
    if [ -x "$KSU_BUSYBOX" ] && "$KSU_BUSYBOX" --list 2>/dev/null | "$SCGKEG_GREP" -qx 'sha256sum'; then
        "$KSU_BUSYBOX" sha256sum "$1" 2>/dev/null | "$SCGKEG_AWK" '{ print $1; exit }'
        return 0
    fi
    command -v sha256sum >/dev/null 2>&1 || return 1
    sha256sum "$1" 2>/dev/null | "$SCGKEG_AWK" '{ print $1; exit }'
}

# A bundled binary is only trusted with a checksum record (bin/README.md):
# an unverified binary is refused, never run.
portal_ip6tables_resolve() {
    if [ -n "${SCGKEG_IP6TABLES:-}" ]; then
        scgkeg_cmd_usable "$SCGKEG_IP6TABLES" && { printf '%s\n' "$SCGKEG_IP6TABLES"; return 0; }
        return 1
    fi
    for _ip6 in /system/bin/ip6tables /system/xbin/ip6tables; do
        [ -x "$_ip6" ] && { printf '%s\n' "$_ip6"; return 0; }
    done
    if [ -x "$KSU_BUSYBOX" ] && "$KSU_BUSYBOX" --list 2>/dev/null | "$SCGKEG_GREP" -qx 'ip6tables'; then
        printf '%s ip6tables\n' "$KSU_BUSYBOX"
        return 0
    fi
    if command -v ip6tables >/dev/null 2>&1; then
        command -v ip6tables
        return 0
    fi
    return 1
}

# Registration rows: mac|name|first|last|state|cookie|expires. Rows written
# before the cookie/expiry fields existed have five fields; an empty expiry
# is read as "no expiry recorded" and stays active, so an update never logs
# a registered device out. New registrations always carry both.
portal_row_active() {
    [ "${1:-}" = "active" ] || return 1
    case "${2:-}" in
        '' | 0) return 0 ;;
        *[!0-9]*) return 1 ;;
    esac
    _pra_now=$(scgkeg_now) || return 0
    [ "$2" -gt "$_pra_now" ]
}

portal_registration_days() {
    _prd_days=$(scgkeg_get_config "$SETTINGS" portal_registration_days 2>/dev/null)
    case "${_prd_days:-}" in
        '' | *[!0-9]* | 0) _prd_days=30 ;;
    esac
    [ "$_prd_days" -le 3650 ] || _prd_days=3650
    printf '%s\n' "$_prd_days"
}

portal_valid_cookie() {
    case "${1:-}" in
        '' | *[!A-Za-z0-9_-]*) return 1 ;;
    esac
    [ "${#1}" -ge 8 ] && [ "${#1}" -le 64 ]
}

portal_new_cookie() {
    _pnc_hex=""
    if [ -r /dev/urandom ]; then
        _pnc_hex=$("$SCGKEG_HEAD" -c 64 /dev/urandom 2>/dev/null | "$SCGKEG_TR" -cd 'a-zA-Z0-9' | "$SCGKEG_HEAD" -c 24)
    fi
    if portal_valid_cookie "${_pnc_hex:-}"; then
        printf '%s\n' "$_pnc_hex"
        return 0
    fi
    printf 'scgkeg-%s-%s\n' "$(scgkeg_now)" "$$"
}

# A name is display text, never a key: strip the field separator and control
# characters and cap the length, so a name can never break the row format.
portal_sanitize_name() {
    printf '%s' "${1:-}" | "$SCGKEG_TR" -d '|\000-\037\177' | "$SCGKEG_SED" -n '1p' | "$SCGKEG_CUT" -c 1-64
}

# The IPv6 gate: registered MACs accepted, everything else dropped, jumped from
# FORWARD on the hotspot interface. A missing ip6tables is not a silent pass:
# the caller records it and the status says so. When ip6tables exists, every
# append must succeed -- a registered device silently missing its v6 ACCEPT
# while arming declares success is exactly the half-gate this must not ship.
portal_install_rules6() {
    _i6="$1"
    [ -n "${IPT6:-}" ] || return 1
    # -N fails when the chain already exists (benign); -F must succeed.
    ipt6 -N "$CHAIN6" 2>/dev/null || true
    ipt6 -F "$CHAIN6" 2>/dev/null || return 1
    if [ -f "$CLIENTS_FILE" ]; then
        while IFS='|' read -r _m6 _l6 _f6 _la6 _s6 _c6 _e6; do
            [ -n "$_m6" ] || continue
            portal_row_active "$_s6" "${_e6:-}" || continue
            _m6=$(portal_lower "$_m6")
            scgkeg_valid_mac "$_m6" || continue
            ipt6 -A "$CHAIN6" -m mac --mac-source "$_m6" -j ACCEPT || return 1
        done < "$CLIENTS_FILE"
    fi
    ipt6 -A "$CHAIN6" -j DROP || return 1
    if ! ipt6 -C FORWARD -i "$_i6" -j "$CHAIN6" 2>/dev/null; then
        ipt6 -I FORWARD 1 -i "$_i6" -j "$CHAIN6" || return 1
    fi
    return 0
}

portal_readback6() {
    _ri6="$1"
    [ -n "${IPT6:-}" ] || return 1
    _rb6_list=$(ipt6 -S "$CHAIN6" 2>/dev/null) || return 1
    printf '%s\n' "$_rb6_list" | "$SCGKEG_GREP" -q -- "-j DROP" || return 1
    ipt6 -S FORWARD 2>/dev/null | "$SCGKEG_GREP" -q -- "-i $_ri6 -j $CHAIN6" || return 1
    # Every active registration must be ACCEPTed ahead of the DROP.
    if [ -f "$CLIENTS_FILE" ]; then
        while IFS='|' read -r _m6 _l6 _f6 _la6 _s6 _c6 _e6; do
            [ -n "$_m6" ] || continue
            portal_row_active "$_s6" "${_e6:-}" || continue
            _m6=$(portal_lower "$_m6")
            scgkeg_valid_mac "$_m6" || continue
            portal_listing_mac_before "$_rb6_list" "$_m6" ACCEPT DROP || return 1
        done < "$CLIENTS_FILE"
    fi
    return 0
}

# portal_listing_mac_before <listing> <mac> <target> <barrier-target>:
# true only when a --mac-source <mac> rule jumping to <target> appears
# before the first <barrier-target> rule. Position is the whole point:
# an ACCEPT after the DROP is a registered device that stays blocked.
portal_listing_mac_before() {
    printf '%s\n' "$1" | "$SCGKEG_AWK" -v mac="$2" -v tgt="-j $3" -v bar="-j $4" '
        BEGIN { mac = tolower(mac); tgt = tolower(tgt); bar = tolower(bar) }
        {
            line = tolower($0)
            if (!barrier && index(line, bar)) barrier = NR
            if (!found && index(line, "--mac-source " mac) && index(line, tgt)) found = NR
        }
        END { exit !(found && barrier && found < barrier) }'
}

portal_bundled_httpd() {
    _bh="$ROOTDIR/bin/httpd"
    [ -x "$_bh" ] || return 1
    if [ ! -f "$ROOTDIR/bin/httpd.sha256" ]; then
        portal_log "bundled bin/httpd has no bin/httpd.sha256; refusing to run it"
        return 1
    fi
    _want=$(scgkeg_trim "$("$SCGKEG_AWK" '{ print tolower($1); exit }' "$ROOTDIR/bin/httpd.sha256" 2>/dev/null)")
    _got=$(portal_sha256 "$_bh")
    if [ -z "$_want" ] || [ "$_want" != "$_got" ]; then
        portal_log "bundled bin/httpd checksum mismatch (want ${_want:-none}, got ${_got:-none}); refusing to run it"
        return 1
    fi
    printf '%s\n' "$_bh"
}

# Server resolution: override, KernelSU BusyBox httpd, verified bundled
# binary, nothing. "Nothing" is a real answer and the caller must refuse to
# arm on it.
portal_httpd_resolve() {
    if [ -n "${SCGKEG_HTTPD:-}" ]; then
        scgkeg_cmd_usable "$SCGKEG_HTTPD" && { printf '%s\n' "$SCGKEG_HTTPD"; return 0; }
        portal_log "SCGKEG_HTTPD=$SCGKEG_HTTPD is not usable"
        return 1
    fi
    if [ -x "$KSU_BUSYBOX" ] && "$KSU_BUSYBOX" --list 2>/dev/null | "$SCGKEG_GREP" -qx 'httpd'; then
        printf '%s httpd\n' "$KSU_BUSYBOX"
        return 0
    fi
    portal_bundled_httpd && return 0
    return 1
}

# The self-test fetcher. 0 = the body arrived, non-zero = it did not,
# 2 = inconclusive because nothing on this phone can fetch.
portal_fetch() {
    _url="$1"
    if [ -n "${SCGKEG_PORTAL_PROBE:-}" ]; then
        $SCGKEG_PORTAL_PROBE "$_url" >/dev/null 2>&1
        return $?
    fi
    if [ -x "$KSU_BUSYBOX" ] && "$KSU_BUSYBOX" --list 2>/dev/null | "$SCGKEG_GREP" -qx 'wget'; then
        "$KSU_BUSYBOX" wget -q -T 5 -O /dev/null "$_url" >/dev/null 2>&1
        return $?
    fi
    if command -v wget >/dev/null 2>&1; then
        wget -q -T 5 -O /dev/null "$_url" >/dev/null 2>&1
        return $?
    fi
    return 2
}

# --- the server -------------------------------------------------------------

portal_write_conf() {
    "$SCGKEG_MKDIR" -p "$SCGKEG_CONFIG_DIR" 2>/dev/null || true
    {
        printf 'H:%s\n' "$WEBROOT"
        printf 'I:index.html\n'
        # Unknown paths are the probe: /generate_204 and friends must reach
        # the register CGI, which answers in the saved reply style (200 page
        # in place, or 302 to the portal page) instead of a static 404 the
        # client may read as "no internet" rather than "sign in".
        printf 'E404:/cgi-bin/register\n'
    } > "$HTTPD_CONF" 2>/dev/null || return 1
    "$SCGKEG_CHMOD" 0600 "$HTTPD_CONF" 2>/dev/null || true
    return 0
}

# A pid file is not an identity: it survives reboot, and the pid can be
# recycled by an unrelated process. Trusting it once meant "server alive"
# with nothing listening, and stop killing a stranger. Identity is the
# cmdline: our httpd is the only process carrying both our webroot and
# our httpd config. Anything else is stale and is never signalled.
portal_pid_cmdline() {
    case "${1:-}" in '' | *[!0-9]*) return 1 ;; esac
    [ -r "$PROC_DIR/$1/cmdline" ] || return 1
    "$SCGKEG_TR" '\000' ' ' < "$PROC_DIR/$1/cmdline" 2>/dev/null
}

portal_pid_is_httpd() {
    _pih_pid="$1"
    _pih_alt="${2:-}"
    portal_pid_alive "$_pih_pid" || return 1
    _pih_cmd=$(portal_pid_cmdline "$_pih_pid") || return 1
    case "$_pih_cmd" in
        *"$WEBROOT"*"$HTTPD_CONF"* | *"$HTTPD_CONF"*"$WEBROOT"*) ;;
        *) return 1 ;;
    esac
    if [ "$_pih_alt" = altport ]; then
        case "$_pih_cmd" in *:8080*) ;; *) return 1 ;; esac
    else
        case "$_pih_cmd" in *:8080*) return 1 ;; esac
    fi
    return 0
}

portal_pidfile_pid() {
    [ -f "$1" ] || return 1
    _ppp=$(scgkeg_trim "$("$SCGKEG_CAT" "$1" 2>/dev/null)")
    case "$_ppp" in '' | *[!0-9]*) return 1 ;; esac
    printf '%s\n' "$_ppp"
}

# verified | stale (recorded pid dead or recycled) | none
portal_server_pid_state() {
    _psps_pid=$(portal_pidfile_pid "$PID_FILE") || { printf 'none\n'; return 0; }
    if portal_pid_is_httpd "$_psps_pid"; then
        printf 'verified\n'
    else
        printf 'stale\n'
    fi
}

portal_server_pid() {
    _pid=$(portal_pidfile_pid "$PID_FILE") || return 1
    portal_pid_is_httpd "$_pid" || return 1
    printf '%s\n' "$_pid"
}

# busybox httpd parses -p as a port when the whole argument is numeric and
# as an address (on port 80) otherwise. Passing the gateway address binds the
# portal to the hotspot address only, never to the mobile-data interface.
portal_start_server() {
    _httpd="$1"
    _gw="$2"
    _pid=$(portal_server_pid) && return 0
    _stale=$(portal_pidfile_pid "$PID_FILE") && portal_log "discarding stale server pid record $_stale (dead or recycled; not signalling it)"
    # shellcheck disable=SC2086 # the resolved server may be "busybox httpd"
    SCGKEG_ROOT="$ROOTDIR" SCGKEG_STATE_DIR="$SCGKEG_STATE_DIR" \
        $_httpd -f -p "$_gw" -h "$WEBROOT" -c "$HTTPD_CONF" \
        >> "$SERVER_LOG" 2>&1 &
    _new=$!
    printf '%s\n' "$_new" > "$PID_FILE" 2>/dev/null || true
    "$SCGKEG_CHMOD" 0600 "$PID_FILE" 2>/dev/null || true
    # The server is given a moment to bind before it is probed; the probe
    # itself is the authority, not this sleep.
    scgkeg_sleep 1
    portal_pid_alive "$_new"
}

# A killed process can linger as a zombie until its new parent reaps it, and
# `kill -0` still succeeds on a zombie. Reading the state out of /proc keeps a
# teardown from claiming the server is alive when it is already gone.
portal_pid_alive() {
    case "${1:-}" in
        '' | *[!0-9]*) return 1 ;;
    esac
    kill -0 "$1" 2>/dev/null || return 1
    if [ -r "$PROC_DIR/$1/stat" ]; then
        _pal_state=$("$SCGKEG_SED" -n 's/^.*) \([A-Za-z]\).*/\1/p' "$PROC_DIR/$1/stat" 2>/dev/null || true)
        [ "$_pal_state" = "Z" ] && return 1
    fi
    return 0
}

# Returns non-zero only when a verified server refuses to die. A stale or
# recycled pid is never signalled; its record is simply discarded.
portal_stop_server() {
    _pid=$(portal_pidfile_pid "$PID_FILE") || _pid=""
    if [ -n "$_pid" ] && portal_pid_alive "$_pid"; then
        if ! portal_pid_is_httpd "$_pid"; then
            portal_log "server pid record $_pid is not our httpd (recycled?); not signalling it"
            "$SCGKEG_RM" -f "$PID_FILE" 2>/dev/null || true
            return 0
        fi
        kill -TERM "$_pid" 2>/dev/null || true
        _waited=0
        while [ "$_waited" -lt 5 ] && portal_pid_alive "$_pid"; do
            scgkeg_sleep 1
            _waited=$((_waited + 1))
        done
        if portal_pid_alive "$_pid" && portal_pid_is_httpd "$_pid"; then
            kill -KILL "$_pid" 2>/dev/null || true
            _waited=0
            while [ "$_waited" -lt 5 ] && portal_pid_alive "$_pid"; do
                scgkeg_sleep 1
                _waited=$((_waited + 1))
            done
        fi
        if portal_pid_alive "$_pid" && portal_pid_is_httpd "$_pid"; then
            portal_log "server pid $_pid did not exit after KILL"
            return 1
        fi
    fi
    "$SCGKEG_RM" -f "$PID_FILE" 2>/dev/null || true
    return 0
}

# --- the fail-open watchdog -------------------------------------------------
# Arming the gate (or a trial) starts one small detached loop that calls
# reconcile every WATCHDOG_INTERVAL seconds until the gate and trial are
# both gone, so server death / trial expiry are enforced even when the
# supervisor, the app and its foreground service are all stopped. It is
# best-effort: if it cannot start, status shows watchdog=dead and the
# reconcile entrypoint remains for boot / foreground-service / app timers.
portal_watchdog_pid() {
    _pwp=$(portal_pidfile_pid "$WATCHDOG_PID_FILE") || return 1
    portal_pid_alive "$_pwp" || return 1
    _pwp_cmd=$(portal_pid_cmdline "$_pwp") || return 1
    case "$_pwp_cmd" in
        *portal.sh*watchdog-loop*) ;;
        *) return 1 ;;
    esac
    printf '%s\n' "$_pwp"
}

portal_watchdog_word() {
    if portal_watchdog_pid >/dev/null 2>&1; then
        printf 'alive\n'
    elif portal_armed || [ -f "$TRIAL_FILE" ]; then
        printf 'dead\n'
    else
        printf 'off\n'
    fi
}

portal_watchdog_start() {
    [ "${SCGKEG_PORTAL_WATCHDOG:-1}" = 0 ] && return 1
    portal_watchdog_pid >/dev/null 2>&1 && return 0
    _pws_sh="$SCGKEG_SH"
    [ -x "$_pws_sh" ] || _pws_sh=sh
    if command -v setsid >/dev/null 2>&1; then
        setsid "$_pws_sh" "$SCRIPTDIR/portal.sh" watchdog-loop >> "$SERVER_LOG" 2>&1 &
    else
        "$_pws_sh" "$SCRIPTDIR/portal.sh" watchdog-loop >> "$SERVER_LOG" 2>&1 &
    fi
    _pws_pid=$!
    printf '%s\n' "$_pws_pid" > "$WATCHDOG_PID_FILE" 2>/dev/null || true
    "$SCGKEG_CHMOD" 0600 "$WATCHDOG_PID_FILE" 2>/dev/null || true
    scgkeg_sleep 1
    if portal_watchdog_pid >/dev/null 2>&1; then
        return 0
    fi
    portal_log "fail-open watchdog did not stay up; reconcile must be driven by supervisor/foreground service/app timer"
    return 1
}

# Never signals a recycled pid, and never itself (reconcile running inside
# the watchdog calls down, which must not kill its own caller mid-removal).
portal_watchdog_stop() {
    _pwst=$(portal_watchdog_pid) || { "$SCGKEG_RM" -f "$WATCHDOG_PID_FILE" 2>/dev/null || true; return 0; }
    [ "$_pwst" = "$$" ] && return 0
    kill -TERM "$_pwst" 2>/dev/null || true
    "$SCGKEG_RM" -f "$WATCHDOG_PID_FILE" 2>/dev/null || true
    return 0
}

portal_watchdog_loop() {
    printf '%s\n' "$$" > "$WATCHDOG_PID_FILE" 2>/dev/null || true
    portal_log "fail-open watchdog up (pid $$, every ${WATCHDOG_INTERVAL}s)"
    while :; do
        scgkeg_sleep "$WATCHDOG_INTERVAL"
        portal_reconcile >/dev/null 2>&1 || true
        # Done when nothing needs guarding: no gate, no trial, and no
        # enforce setting waiting for a re-arm.
        if [ ! -f "$TRIAL_FILE" ] && ! portal_armed; then
            if ! portal_enabled || ! portal_enforce_enabled; then
                break
            fi
            # enforce on but degraded/down: keep reconciling (retry
            # pause inside reconcile bounds the attempt rate).
            [ "$(portal_state_field state 2>/dev/null)" = preview ] && break
        fi
    done
    portal_log "fail-open watchdog exiting (nothing left to guard)"
    # Only clear the record if it is still ours.
    [ "$(portal_pidfile_pid "$WATCHDOG_PID_FILE" 2>/dev/null)" = "$$" ] && "$SCGKEG_RM" -f "$WATCHDOG_PID_FILE" 2>/dev/null
    return 0
}

# --- rules ------------------------------------------------------------------

# Every rule this script adds, and nothing else. The interface is passed in
# so a removed or renamed interface is cleaned up by name, not guessed.
portal_install_rules() {
    _iface="$1"
    _gw="$2"
    # -N fails when the chain exists (benign); -F must succeed, or stale
    # rules from a previous arm would silently stay in the gate.
    ipt -t nat -N "$NAT_CHAIN" 2>/dev/null || true
    ipt -t nat -F "$NAT_CHAIN" 2>/dev/null || return 1
    # REDIRECT, not DNAT: the packet is sent to port 80 on this phone, so the
    # rule never carries an address. The gateway address is read at arm time and
    # can be stale after an interface change or simply different on another
    # phone; a rule that names it is one more thing that can be wrong, and this
    # rule does not need it. The server binds to that same address, which is the
    # address a redirected packet is rewritten to, so the packet lands on the
    # socket that is already listening.
    # PREROUTING is decided before FORWARD, so an ACCEPT in the gate never
    # saves a registered device from the redirect: without a RETURN here a
    # signed-in device's plain HTTP still lands on the portal page.
    portal_append_nat_exempts || return 1
    # shellcheck disable=SC2086
    ipt -t nat -A "$NAT_CHAIN" -p tcp --dport 80 -j REDIRECT --to-ports 80 || return 1
    # shellcheck disable=SC2086
    if ! ipt -t nat -C PREROUTING -i "$_iface" -j "$NAT_CHAIN" 2>/dev/null; then
        # shellcheck disable=SC2086
        ipt -t nat -I PREROUTING 1 -i "$_iface" -j "$NAT_CHAIN" || return 1
    fi

    ipt -N "$CHAIN" 2>/dev/null || true
    ipt -F "$CHAIN" 2>/dev/null || return 1
    portal_append_clients || return 1
    # A page cannot be reached by name until DNS answers, and a client whose
    # resolver is not this phone is otherwise blocked from resolving anything
    # at all: it sees "no internet" and never asks for the page.
    # shellcheck disable=SC2086
    ipt -A "$CHAIN" -p udp --dport 53 -j ACCEPT || return 1
    # shellcheck disable=SC2086
    ipt -A "$CHAIN" -p tcp --dport 53 -j ACCEPT || return 1
    # A silent drop on 443 leaves a modern client in a long TLS timeout, which
    # is how a hotspot ends up "connected, no internet" with no sign-in prompt.
    # A reset fails the handshake at once so the client falls back to plain
    # HTTP and meets the page. Best effort: a phone without the REJECT target
    # must still arm, and 443 then stays dropped.
    # shellcheck disable=SC2086
    if ! ipt -A "$CHAIN" -p tcp --dport 443 -j REJECT --reject-with tcp-reset 2>/dev/null; then
        portal_log "the TLS reset rule could not be installed; 443 stays dropped"
    fi
    # Private DNS (DNS-over-TLS, port 853) is dropped by the gate like
    # everything else unregistered; the explicit rule makes that visible
    # in counters/diagnose and status discloses private_dns=blocked.
    # Plain DNS on 53 above stays honest so the page can be reached.
    ipt -A "$CHAIN" -p tcp --dport 853 -j DROP || return 1
    ipt -A "$CHAIN" -j DROP || return 1
    # shellcheck disable=SC2086
    if ! ipt -C FORWARD -i "$_iface" -j "$CHAIN" 2>/dev/null; then
        # shellcheck disable=SC2086
        ipt -I FORWARD 1 -i "$_iface" -j "$CHAIN" || return 1
    fi
    return 0
}

# One RETURN per registered MAC, ahead of the REDIRECT. A registered device
# is exempt from the capture, not only from the DROP.
portal_append_nat_exempts() {
    [ -f "$CLIENTS_FILE" ] || return 0
    while IFS='|' read -r _nem_mac _nem_label _nem_first _nem_last _nem_state _nem_cookie _nem_expires; do
        [ -n "$_nem_mac" ] || continue
        portal_row_active "$_nem_state" "${_nem_expires:-}" || continue
        _nem_mac=$(portal_lower "$_nem_mac")
        scgkeg_valid_mac "$_nem_mac" || continue
        # shellcheck disable=SC2086
        ipt -t nat -A "$NAT_CHAIN" -m mac --mac-source "$_nem_mac" -j RETURN || return 1
    done < "$CLIENTS_FILE"
    return 0
}

# One ACCEPT per registered MAC, ahead of the DROP. MAC matching is what
# survives an address change; the alternative (an ACCEPT per source IP) is
# what every surveyed project does and it is why they log people out.
portal_append_clients() {
    [ -f "$CLIENTS_FILE" ] || return 0
    while IFS='|' read -r _mac _label _first _last _cstate _ccookie _cexpires; do
        [ -n "$_mac" ] || continue
        portal_row_active "$_cstate" "${_cexpires:-}" || continue
        _mac=$(portal_lower "$_mac")
        scgkeg_valid_mac "$_mac" || continue
        # shellcheck disable=SC2086
        ipt -A "$CHAIN" -m mac --mac-source "$_mac" -j ACCEPT || return 1
    done < "$CLIENTS_FILE"
    return 0
}

# portal_drop_jumps <v4|v6> <chain> <parent> [table]
# Delete every rule in <parent> whose target is <chain>, using the rule spec
# the listing returns, so an interface this run does not know about still gets
# its jump removed. The v6 chain is listed/deleted through ip6tables -- the
# old code listed CHAIN6 through the v4 binary, so its jump could survive.
# Returns non-zero when the parent cannot be listed or a jump remains.
portal_drop_jumps() {
    _dj_fam="$1"
    _dj_chain="$2"
    _dj_parent="$3"
    _dj_table="${4:-filter}"
    _dj_tries=0
    while [ "$_dj_tries" -lt 10 ]; do
        _dj_tries=$((_dj_tries + 1))
        if [ "$_dj_fam" = v6 ]; then
            _dj_list=$(ipt6 -t "$_dj_table" -S "$_dj_parent" 2>/dev/null) || return 1
        else
            _dj_list=$(ipt -t "$_dj_table" -S "$_dj_parent" 2>/dev/null) || return 1
        fi
        _dj_rule=$(printf '%s\n' "$_dj_list" | "$SCGKEG_GREP" -F -- "-j $_dj_chain" | "$SCGKEG_SED" -n '1p')
        [ -n "$_dj_rule" ] || return 0
        _dj_spec=${_dj_rule#-A }
        [ -n "$_dj_spec" ] && [ "$_dj_spec" != "$_dj_rule" ] || return 1
        # shellcheck disable=SC2086 # the spec is a rule, split on purpose
        if [ "$_dj_fam" = v6 ]; then
            ipt6 -t "$_dj_table" -D $_dj_spec 2>/dev/null || return 1
        else
            ipt -t "$_dj_table" -D $_dj_spec 2>/dev/null || return 1
        fi
    done
    return 1
}

# Kernel truth about our gate, for status and reconcile:
#   present  FORWARD jump + DROP + nat jump + REDIRECT all there
#   absent   none of them (empty leftover chains do not block anyone)
#   partial  some of them (may still block: see portal_blocking)
#   unknown  iptables unavailable or a listing failed
portal_gate_rules_state() {
    [ -n "${IPT:-}" ] || { printf 'unknown\n'; return 0; }
    _pgr_fwd=$(ipt -S FORWARD 2>/dev/null) || { printf 'unknown\n'; return 0; }
    _pgr_nat=$(ipt -t nat -S PREROUTING 2>/dev/null) || { printf 'unknown\n'; return 0; }
    _pgr_chain=$(ipt -S "$CHAIN" 2>/dev/null) || _pgr_chain=""
    _pgr_nchain=$(ipt -t nat -S "$NAT_CHAIN" 2>/dev/null) || _pgr_nchain=""
    _pgr_n=0
    printf '%s\n' "$_pgr_fwd" | "$SCGKEG_GREP" -qF -- "-j $CHAIN" && _pgr_n=$((_pgr_n + 1))
    printf '%s\n' "$_pgr_chain" | "$SCGKEG_GREP" -q -- "-j DROP" && _pgr_n=$((_pgr_n + 1))
    printf '%s\n' "$_pgr_nat" | "$SCGKEG_GREP" -qF -- "-j $NAT_CHAIN" && _pgr_n=$((_pgr_n + 1))
    printf '%s\n' "$_pgr_nchain" | "$SCGKEG_GREP" -q -- "-j REDIRECT" && _pgr_n=$((_pgr_n + 1))
    case "$_pgr_n" in
        4) printf 'present\n' ;;
        0) printf 'absent\n' ;;
        *) printf 'partial\n' ;;
    esac
}

# Is traffic actually being held right now (FORWARD jump into a DROP)?
portal_blocking() {
    [ -n "${IPT:-}" ] || { printf 'unknown\n'; return 0; }
    _pb_fwd=$(ipt -S FORWARD 2>/dev/null) || { printf 'unknown\n'; return 0; }
    _pb_chain=$(ipt -S "$CHAIN" 2>/dev/null) || _pb_chain=""
    if printf '%s\n' "$_pb_fwd" | "$SCGKEG_GREP" -qF -- "-j $CHAIN" &&
       printf '%s\n' "$_pb_chain" | "$SCGKEG_GREP" -q -- "-j DROP"; then
        printf 'yes\n'
    else
        printf 'no\n'
    fi
}

# v6 kernel truth: enforced | partial | missing (recorded enforced, gone)
# | absent | unavailable (no ip6tables; gate is IPv4-only, disclosed)
portal_v6_state() {
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    if [ -z "${IPT6:-}" ]; then
        printf 'unavailable\n'
        return 0
    fi
    _pv6_fwd=$(ipt6 -S FORWARD 2>/dev/null) || { printf 'unknown\n'; return 0; }
    _pv6_chain=$(ipt6 -S "$CHAIN6" 2>/dev/null) || _pv6_chain=""
    _pv6_jump=0
    _pv6_drop=0
    printf '%s\n' "$_pv6_fwd" | "$SCGKEG_GREP" -qF -- "-j $CHAIN6" && _pv6_jump=1
    printf '%s\n' "$_pv6_chain" | "$SCGKEG_GREP" -q -- "-j DROP" && _pv6_drop=1
    if [ "$_pv6_jump" = 1 ] && [ "$_pv6_drop" = 1 ]; then
        printf 'enforced\n'
    elif [ "$_pv6_jump" = 0 ] && [ "$_pv6_drop" = 0 ]; then
        if [ "$(scgkeg_trim "$("$SCGKEG_CAT" "$V6_FILE" 2>/dev/null)")" = enforced ] && portal_armed; then
            printf 'missing\n'
        else
            printf 'absent\n'
        fi
    else
        printf 'partial\n'
    fi
}

# Verified absence: no jump to any of our chains in any parent, and the
# chains themselves gone, v4 and v6. This read-back, not the delete
# commands' exit codes, is what "the net is open" is allowed to mean.
portal_rules_absent() {
    _pra_rc=0
    if [ -n "${IPT:-}" ]; then
        for _pra_pair in "filter FORWARD $CHAIN" "nat PREROUTING $NAT_CHAIN" \
            "raw PREROUTING $TRIAL_RAW_CHAIN" "nat PREROUTING $TRIAL_PROBE_CHAIN" \
            "filter FORWARD $TRIAL_FWD_CHAIN"; do
            # shellcheck disable=SC2086 # fixed word list above
            set -- $_pra_pair
            _pra_list=$(ipt -t "$1" -S "$2" 2>/dev/null) || { _pra_rc=1; continue; }
            printf '%s\n' "$_pra_list" | "$SCGKEG_GREP" -qF -- "-j $3" && _pra_rc=1
        done
        for _pra_pair in "filter $CHAIN" "nat $NAT_CHAIN" "raw $TRIAL_RAW_CHAIN" \
            "nat $TRIAL_PROBE_CHAIN" "filter $TRIAL_FWD_CHAIN"; do
            # shellcheck disable=SC2086 # fixed word list above
            set -- $_pra_pair
            ipt -t "$1" -S "$2" >/dev/null 2>&1 && _pra_rc=1
        done
    elif portal_armed || [ -f "$TRIAL_FILE" ]; then
        # A gate/trial was recorded but there is no binary to prove it is
        # gone: unverified is not open.
        _pra_rc=1
    fi
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    if [ -n "${IPT6:-}" ]; then
        _pra_list=$(ipt6 -S FORWARD 2>/dev/null) || _pra_rc=1
        printf '%s\n' "${_pra_list:-}" | "$SCGKEG_GREP" -qF -- "-j $CHAIN6" && _pra_rc=1
        ipt6 -S "$CHAIN6" >/dev/null 2>&1 && _pra_rc=1
    elif [ "$(scgkeg_trim "$("$SCGKEG_CAT" "$V6_FILE" 2>/dev/null)")" = enforced ]; then
        _pra_rc=1
    fi
    return "$_pra_rc"
}

# Remove every rule of ours and verify by read-back. Individual delete
# failures are collected, everything is attempted, and the final kernel
# state decides: non-zero while any jump/chain remains, with the failure
# recorded for status (removal=failed) instead of swallowed.
portal_remove_rules() {
    _iface="${1:-}"
    _prr_rc=0
    if [ -n "${IPT:-}" ]; then
        if [ -n "$_iface" ]; then
            ipt -D FORWARD -i "$_iface" -j "$CHAIN" 2>/dev/null || true
            ipt -t nat -D PREROUTING -i "$_iface" -j "$NAT_CHAIN" 2>/dev/null || true
        fi
        ipt -D FORWARD -j "$CHAIN" 2>/dev/null || true
        ipt -t nat -D PREROUTING -j "$NAT_CHAIN" 2>/dev/null || true
        # With the state record gone the interface is unknown, and a jump
        # installed with `-i <iface>` does not match a delete without it.
        # Every jump naming our chains is removed by its own rule spec,
        # whatever interface it was installed on, duplicates included.
        portal_drop_jumps v4 "$CHAIN" FORWARD filter || _prr_rc=1
        portal_drop_jumps v4 "$NAT_CHAIN" PREROUTING nat || _prr_rc=1
        portal_drop_jumps v4 "$TRIAL_RAW_CHAIN" PREROUTING raw || _prr_rc=1
        portal_drop_jumps v4 "$TRIAL_PROBE_CHAIN" PREROUTING nat || _prr_rc=1
        portal_drop_jumps v4 "$TRIAL_FWD_CHAIN" FORWARD filter || _prr_rc=1
        ipt -F "$CHAIN" 2>/dev/null || true
        ipt -X "$CHAIN" 2>/dev/null || true
        ipt -t nat -F "$NAT_CHAIN" 2>/dev/null || true
        ipt -t nat -X "$NAT_CHAIN" 2>/dev/null || true
        ipt -t raw -F "$TRIAL_RAW_CHAIN" 2>/dev/null || true
        ipt -t raw -X "$TRIAL_RAW_CHAIN" 2>/dev/null || true
        ipt -t nat -F "$TRIAL_PROBE_CHAIN" 2>/dev/null || true
        ipt -t nat -X "$TRIAL_PROBE_CHAIN" 2>/dev/null || true
        ipt -F "$TRIAL_FWD_CHAIN" 2>/dev/null || true
        ipt -X "$TRIAL_FWD_CHAIN" 2>/dev/null || true
    elif portal_armed || [ -f "$TRIAL_FILE" ]; then
        _prr_rc=1
    fi
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    if [ -n "${IPT6:-}" ]; then
        if [ -n "$_iface" ]; then
            ipt6 -D FORWARD -i "$_iface" -j "$CHAIN6" 2>/dev/null || true
        fi
        ipt6 -D FORWARD -j "$CHAIN6" 2>/dev/null || true
        portal_drop_jumps v6 "$CHAIN6" FORWARD filter || _prr_rc=1
        ipt6 -F "$CHAIN6" 2>/dev/null || true
        ipt6 -X "$CHAIN6" 2>/dev/null || true
    elif [ "$(scgkeg_trim "$("$SCGKEG_CAT" "$V6_FILE" 2>/dev/null)")" = enforced ]; then
        _prr_rc=1
    fi
    if ! portal_rules_absent; then
        _prr_rc=1
    fi
    if [ "$_prr_rc" -ne 0 ]; then
        portal_removal_mark failed "jumps/chains still present or unverifiable (iface=${_iface:-unknown})"
        return 1
    fi
    portal_removal_mark ok
    return 0
}

# Read-back: the portal is armed only when the kernel agrees it is. A rule
# that cannot be read back is a failure, never a success.
portal_readback() {
    _iface="$1"
    _gw="$2"
    # shellcheck disable=SC2086
    ipt -S "$CHAIN" 2>/dev/null | "$SCGKEG_GREP" -q -- "-j DROP" || return 1
    # shellcheck disable=SC2086
    ipt -S FORWARD 2>/dev/null | "$SCGKEG_GREP" -q -- "-i $_iface -j $CHAIN" || return 1
    # The readback asserts the redirect exists and that it names no address:
    # an address in this rule is the thing the design just removed, so a future
    # edit that puts one back fails arming instead of passing quietly.
    _rb_nat=$(ipt -t nat -S "$NAT_CHAIN" 2>/dev/null) || return 1
    printf '%s\n' "$_rb_nat" | "$SCGKEG_GREP" -q -- "-j REDIRECT --to-ports 80" || return 1
    if printf '%s\n' "$_rb_nat" | "$SCGKEG_GREP" -Eq -- '([0-9]{1,3}\.){3}[0-9]{1,3}'; then
        return 1
    fi
    # shellcheck disable=SC2086
    ipt -t nat -S PREROUTING 2>/dev/null | "$SCGKEG_GREP" -q -- "-i $_iface -j $NAT_CHAIN" || return 1
    return 0
}

# A chain named SCGKEG_PORTAL with no state record is our own crash, not a
# foreign rule: the names are ours by construction. It is removed at boot so
# a leftover DROP cannot survive a reboot with no server behind it.
portal_sweep() {
    IPT=$(portal_iptables_resolve) || IPT=""
    _sw_iface=$(portal_state_field iface 2>/dev/null) || _sw_iface=""
    [ -n "$_sw_iface" ] || _sw_iface=$(portal_iface 2>/dev/null) || _sw_iface=""
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    if { [ -n "${IPT:-}" ] && { ipt -S "$CHAIN" >/dev/null 2>&1 || ipt -t nat -S "$NAT_CHAIN" >/dev/null 2>&1 || ipt -t raw -S "$TRIAL_RAW_CHAIN" >/dev/null 2>&1 || ipt -t nat -S "$TRIAL_PROBE_CHAIN" >/dev/null 2>&1 || ipt -S "$TRIAL_FWD_CHAIN" >/dev/null 2>&1; }; } ||
       { [ -n "$IPT6" ] && ipt6 -S "$CHAIN6" >/dev/null 2>&1; }; then
        portal_log "found leftover SCGKEG_PORTAL rules with no state record; removing them"
        if portal_remove_rules "$_sw_iface"; then
            return 0
        fi
        return 2
    fi
    return 1
}

# --- the operations ---------------------------------------------------------

# A script that will not parse must never be able to arm a gate: an arming that
# half-runs leaves rules installed by code nobody can read, and the phone ends
# up with a portal nobody can explain. Four files, one parse each.
portal_syntax_check() {
    for _psc_f in "$ROOTDIR/scripts/portal.sh" "$ROOTDIR/scripts/common.sh" \
        "$ROOTDIR/webroot-portal/cgi-bin/register" "$ROOTDIR/webroot-portal/cgi-bin/ping"; do
        [ -f "$_psc_f" ] || {
            portal_fail syntax "missing file: ${_psc_f#$ROOTDIR/}"
            return 1
        }
        if ! "$SCGKEG_SH" -n "$_psc_f" 2>/dev/null; then
            portal_fail syntax "${_psc_f#$ROOTDIR/} does not parse under $SCGKEG_SH"
            return 1
        fi
    done
    return 0
}

# Arm failure cleanup: rules come out (verified) before the server stops.
# If removal cannot be verified the server stays up -- a gate with a page
# is recoverable, a gate with no page is a blackout -- and the failure is
# named removal, with status removal=failed.
portal_arm_abort() {
    _paa_iface="$1"
    _paa_step="$2"
    _paa_why="$3"
    if portal_remove_rules "$_paa_iface"; then
        portal_stop_server || true
        portal_clear_state
    else
        portal_fail removal "rules could not be removed and verified after step '$_paa_step' ($_paa_why); server left up, gate may still block"
        return 1
    fi
    portal_fail "$_paa_step" "$_paa_why"
    return 1
}

portal_arm() {
    # The engine enforces the switches, not caller discipline: the gate
    # arms only with portal=1 AND portal_enforce=1; preview only with
    # portal=1. A direct `arm` can no longer bypass the user's switch.
    if ! portal_enabled; then
        portal_fail enabled "arm refused: the portal is switched off in settings"
        printf 'portal.sh: arm refused: the portal is switched off; enable it first\n' >&2
        return 1
    fi
    if [ "${1:-}" != preview ] && ! portal_enforce_enabled; then
        portal_fail enforce "arm refused: portal_enforce is off (internet open for unregistered devices)"
        printf 'portal.sh: arm refused: blocking is switched off (portal_enforce=0); use enforce-set 1\n' >&2
        return 1
    fi
    portal_syntax_check || return 1
    _arm_iface=$(portal_iface) || {
        portal_fail iface "no active hotspot interface ($IFACE_FILE)"
        return 1
    }
    _arm_gw=$(portal_gateway "$_arm_iface")
    [ -n "$_arm_gw" ] || {
        portal_fail gateway "no IPv4 address on $_arm_iface"
        return 1
    }
    _arm_httpd=$(portal_httpd_resolve) || {
        portal_fail server "no usable HTTP server (no busybox httpd applet, no verified bundled binary)"
        return 1
    }
    IPT=$(portal_iptables_resolve) || IPT=""
    if [ "${1:-}" != preview ] && [ -z "$IPT" ]; then
        portal_fail iptables "no iptables binary on this phone"
        return 1
    fi
    portal_write_conf || {
        portal_fail config "could not write $HTTPD_CONF"
        return 1
    }
    portal_start_server "$_arm_httpd" "$_arm_gw" || {
        portal_arm_abort "$_arm_iface" start "the server did not stay up"
        return 1
    }
    portal_fetch "http://$_arm_gw/"
    _rc=$?
    if [ "$_rc" -ne 0 ]; then
        portal_arm_abort "$_arm_iface" selftest-index "the page did not answer on http://$_arm_gw/ (fetch rc=$_rc)"
        return 1
    fi
    portal_fetch "http://$_arm_gw/cgi-bin/ping"
    _rc=$?
    if [ "$_rc" -ne 0 ]; then
        portal_arm_abort "$_arm_iface" selftest-cgi "CGI did not answer on http://$_arm_gw/cgi-bin/ping (fetch rc=$_rc); this build of httpd has no CGI support"
        return 1
    fi
    if [ "${1:-}" = preview ]; then
        # Preview means net open: a gate left from an armed record (or a
        # blocking leftover) comes out, verified, before preview is
        # declared. A live trial in preview is not touched.
        if portal_armed || [ "$(portal_blocking)" = yes ]; then
            if ! portal_remove_rules "$_arm_iface"; then
                portal_fail removal "preview refused: the gate could not be removed and verified; still blocking"
                printf 'portal.sh: preview refused: gate removal could not be verified (removal=failed)\n' >&2
                return 1
            fi
            "$SCGKEG_RM" -f "$V6_FILE" "$TRIAL_FILE" 2>/dev/null || true
        fi
        portal_write_state preview "$_arm_iface" "$_arm_gw" 0 || { portal_stop_server; return 1; }
        portal_retry_clear
        "$SCGKEG_RM" -f "$ERROR_FILE" 2>/dev/null || true
        portal_log "preview serving the hotspot gateway; no forward or interception rules installed"
        printf 'state=preview gate_method=all-http-redirect v6=not-enforced private_dns=open watchdog=%s\n' "$(portal_watchdog_word)"
        return 0
    fi
    # The gate and a trial share the nat chain; a trial file left behind
    # would claim interception the gate just flushed. Clear it first.
    if [ -f "$TRIAL_FILE" ]; then
        portal_trial_clear || {
            portal_arm_abort "$_arm_iface" trial-clear "the one-device trial could not be cleared and verified before arming the gate"
            return 1
        }
    fi
    if ! portal_install_rules "$_arm_iface" "$_arm_gw"; then
        portal_arm_abort "$_arm_iface" rules "a rule could not be installed on $_arm_iface"
        return 1
    fi
    if ! portal_readback "$_arm_iface" "$_arm_gw"; then
        portal_arm_abort "$_arm_iface" readback "the kernel does not show the rules that were just installed"
        return 1
    fi
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    _arm_v6=unavailable
    if [ -n "${IPT6:-}" ]; then
        if ! portal_install_rules6 "$_arm_iface" || ! portal_readback6 "$_arm_iface"; then
            portal_arm_abort "$_arm_iface" rules6 "the IPv6 gate could not be installed or read back on $_arm_iface"
            return 1
        fi
        printf 'enforced\n' > "$V6_FILE" 2>/dev/null || true
        _arm_v6=enforced
    else
        printf 'unavailable\n' > "$V6_FILE" 2>/dev/null || true
        portal_log "ip6tables is not available: the gate is IPv4 only and IPv6 traffic is NOT held (declared in status)"
    fi
    portal_log "port 80 on $_arm_iface is redirected to the local page (page address $_arm_gw, not in the rule)"
    portal_write_state armed "$_arm_iface" "$_arm_gw" 0
    portal_retry_clear
    printf '0\n' > "$PROBE_FILE" 2>/dev/null || true
    printf '0\n' > "$PROBE_TICKS" 2>/dev/null || true
    "$SCGKEG_RM" -f "$ERROR_FILE" 2>/dev/null || true
    portal_removal_mark ok
    # Fail-open must not wait for the supervisor: start the watchdog now.
    portal_watchdog_start || true
    portal_log "armed on $_arm_iface ($_arm_gw); $(portal_client_count) device(s) registered; gate_method=all-http-redirect v6=$_arm_v6 private_dns=blocked watchdog=$(portal_watchdog_word)"
    printf 'state=armed gate_method=all-http-redirect v6=%s private_dns=blocked watchdog=%s\n' "$_arm_v6" "$(portal_watchdog_word)"
    return 0
}

# down [keep-watchdog]: verified removal first, server second. Non-zero
# while any jump/chain remains (state record kept, server kept up, status
# removal=failed) -- never a claimed open net over a live gate. Internal
# transitions pass keep-watchdog so the watchdog survives a re-arm; an
# explicit down stops it so it cannot re-arm behind the user's back.
portal_down() {
    IPT=$(portal_iptables_resolve) || IPT=""
    _down_iface=$(portal_state_field iface 2>/dev/null) || _down_iface=""
    [ -n "$_down_iface" ] || _down_iface=$(portal_iface) || _down_iface=""
    [ "${1:-}" = keep-watchdog ] || portal_watchdog_stop
    # The trial is cleared first, through its own path: it snapshots the rules
    # and the counters before they are removed. Doing this after remove_rules
    # wrote a snapshot of nothing, which is the one thing the next failed test
    # needs to read. Its result is not final: remove_rules below is broader
    # and its read-back is the authority.
    portal_trial_clear || true
    if ! portal_remove_rules "$_down_iface"; then
        portal_log "down incomplete: gate removal could not be verified; state and server left in place for the next reconcile"
        printf 'portal.sh: down failed: rule removal could not be verified; the gate may still block (status removal=failed)\n' >&2
        return 1
    fi
    "$SCGKEG_RM" -f "$TRIAL_FILE" 2>/dev/null || true
    _down_rc=0
    portal_stop_server || _down_rc=1
    "$SCGKEG_RM" -f "$V6_FILE" "$RECEIPT_FILE" 2>/dev/null || true
    portal_clear_state
    if [ "$_down_rc" -ne 0 ]; then
        printf 'portal.sh: rules removed and verified, but the server did not stop\n' >&2
    fi
    return "$_down_rc"
}

# Record only actual CGI requests, without URLs, form values or cookies.
# The clock starts at the page hit, not at the button press. A person who has
# to read an address and type it on another device should not be racing a
# timer that started while they were still reading: every hit from the device
# the trial is armed for restarts the window.
portal_trial_touch() {
    [ -f "$TRIAL_FILE" ] || return 0
    _ptt_deadline=""
    _ptt_mac=""
    _ptt_method=""
    IFS='|' read -r _ptt_deadline _ptt_mac _ptt_method _ptt_reply < "$TRIAL_FILE" || return 0
    [ "$(portal_lower "${_ptt_mac:-}")" = "$(portal_lower "$1")" ] || return 0
    _ptt_now=$(scgkeg_now) || return 0
    scgkeg_valid_uint "$_ptt_now" && [ "$_ptt_now" -gt 0 ] || return 0
    portal_trial_method_valid "${_ptt_method:-}" || _ptt_method=redirect
    portal_reply_valid "${_ptt_reply:-}" || _ptt_reply=$(portal_reply_style)
    scgkeg_atomic_write "$TRIAL_FILE" "$((_ptt_now + 120))|$1|$_ptt_method|$_ptt_reply" || return 0
    portal_log "trial clock restarted at the page hit from $1"
}

portal_client_receipt() {
    scgkeg_valid_ipv4 "$1" || return 1
    _pcr_gw=$(portal_state_field gw)
    # A local self-probe (source = gateway) cannot authorize interception
    # or extend a trial; every other CGI hit is a real client reaching us.
    [ -n "$_pcr_gw" ] && [ "$1" != "$_pcr_gw" ] || return 0
    portal_log "request reached CGI from $1"
    [ "$(portal_state_field state)" = preview ] || return 0
    # Any Host counts, probe hosts included: a redirected
    # connectivitycheck hit carries its original Host, and it is exactly
    # the hit that proves interception reached this device. The Host
    # itself is never retained (no arbitrary headers in state/logs).
    _pcr_mac=$(portal_trial_mac "$1") || return 0
    _pcr_now=$(scgkeg_now) || return 0
    case "$_pcr_now" in '' | *[!0-9]*) return 0 ;; esac
    scgkeg_atomic_write "$RECEIPT_FILE" "$_pcr_mac|$_pcr_now" || return 1
    portal_log "page reached from client $1 (receipt for $_pcr_mac, expires in ${RECEIPT_TTL}s)"
    portal_trial_touch "$_pcr_mac"
    return 0
}

portal_trial_mac() {
    _ptm_if=$(portal_state_field iface)
    scgkeg_valid_iface "$_ptm_if" || return 1
    _ptm_mac=$("$SCGKEG_IP" neigh show dev "$_ptm_if" 2>/dev/null | "$SCGKEG_AWK" -v addr="$1" '
        $1 == addr && $NF != "FAILED" && $NF != "INCOMPLETE" {
            for (i = 2; i < NF; i++) if ($i == "lladdr") { print tolower($(i+1)); exit }
        }')
    scgkeg_valid_mac "$_ptm_mac" || return 1
    printf '%s\n' "$_ptm_mac"
}

# A trial that fails silently is worse than no trial: on the device the
# trial simply never armed (trial_armed=no, no rule) and nothing anywhere
# said which guard refused it, so the interception looked broken when it
# had never been switched on. Every refusal below goes through here, so
# the log and the caller both carry the exact reason and the values that
# caused it.
portal_trial_refuse() {
    portal_log "trial refused: $2"
    printf 'portal.sh: trial refused: %s\n' "$2" >&2
    return "$1"
}

# The trial affects one MAC and one documentation-only address, never a
# real site's traffic. This path never installs a FORWARD or IPv6 rule.
portal_trial() {
    _ptr_state=$(portal_state_field state) || _ptr_state="none"
    # The trial and the full portal share the nat chain, and the trial's own
    # cleanup flushes it, so a trial started while the portal is armed would
    # tear the portal down. Refuse rather than share.
    if [ "$_ptr_state" != preview ]; then
        portal_trial_refuse 1 "state is $_ptr_state, and the trial only runs in preview (it flushes the nat chain the full portal uses)"
        return 1
    fi
    if ! portal_enabled; then
        portal_trial_refuse 1 "the portal is switched off in settings; switch it on first"
        return 1
    fi
    _ptr_mac=$(portal_lower "$1")
    if ! scgkeg_valid_mac "$_ptr_mac"; then
        portal_trial_refuse 2 "invalid MAC: $1"
        return 2
    fi
    set -- "$_ptr_mac" "${2:-}"
    # A registered device is exempt (RETURN before REDIRECT), so a trial
    # against it intercepts nothing and would declare armed over a no-op.
    # Refuse loudly; delete/unregister the registration to retest.
    if [ "$(portal_whoami_state "$1")" = registered ]; then
        portal_trial_refuse 1 "$1 is already registered and exempt from interception; the trial would be a no-op -- delete its registration first or pick an unregistered device"
        return 1
    fi
    _ptr_method="${2:-}"
    [ -n "$_ptr_method" ] || _ptr_method=$(portal_trial_method)
    if ! portal_trial_method_valid "$_ptr_method"; then
        portal_trial_refuse 2 "unknown interception method: $_ptr_method (valid: redirect dnat-gateway dnat-loopback redirect-altport redirect-all probe probe-ips all-http-redirect)"
        return 2
    fi
    _ptr_receipt=$(portal_receipt_fresh_mac) || _ptr_receipt=""
    if [ "$_ptr_receipt" != "$1" ]; then
        portal_trial_refuse 1 "no fresh page receipt for $1 (receipt_state=$(portal_receipt_state), receipt is ${_ptr_receipt:-none}, ttl ${RECEIPT_TTL}s); open the register page on that device first"
        return 1
    fi
    _ptr_iface=$(portal_state_field iface)
    _ptr_gw=$(portal_state_field gw)
    if ! scgkeg_valid_iface "$_ptr_iface" || ! scgkeg_valid_ipv4 "$_ptr_gw"; then
        portal_trial_refuse 1 "the preview state has no valid interface or gateway (iface=${_ptr_iface:-none} gw=${_ptr_gw:-none})"
        return 1
    fi
    _ptr_live_iface=$(portal_iface)
    _ptr_live_gw=$(portal_gateway "$_ptr_iface")
    if [ "$_ptr_iface" != "$_ptr_live_iface" ] || [ "$_ptr_gw" != "$_ptr_live_gw" ]; then
        portal_trial_refuse 1 "the hotspot moved since the preview started (preview $_ptr_iface/$_ptr_gw, live ${_ptr_live_iface:-none}/${_ptr_live_gw:-none}); refresh the portal preview first"
        return 1
    fi
    if ! portal_probe_run; then
        portal_down
        portal_trial_refuse 1 "the portal page did not answer the probe; the preview was taken down"
        return 1
    fi
    IPT=$(portal_iptables_resolve)
    if [ -z "${IPT:-}" ]; then
        portal_trial_refuse 1 "no iptables binary could be resolved"
        return 1
    fi
    _ptr_now=$(scgkeg_now)
    if ! scgkeg_valid_uint "${_ptr_now:-}" || [ "$_ptr_now" -le 0 ]; then
        portal_trial_refuse 1 "the clock could not be read (now=${_ptr_now:-none})"
        return 1
    fi
    _ptr_reply=$(portal_reply_style)
    if ! portal_trial_clear; then
        portal_trial_refuse 1 "the previous trial could not be cleared and verified; not stacking a new trial on leftover rules"
        return 1
    fi
    if ! scgkeg_atomic_write "$TRIAL_FILE" "$((_ptr_now + 120))|$1|$_ptr_method|$_ptr_reply"; then
        portal_trial_refuse 1 "the trial file could not be written"
        return 1
    fi
    # Three counters, one run. The nat jump counts packets that reach the nat
    # PREROUTING hook and match this device and address; the raw jump counts
    # the same packets one hook earlier; the redirect rule counts what it
    # rewrote. Neither moving means the packet never entered the IP stack, raw
    # silent with nat moving means a hook or table was skipped, and both moving
    # means the path is fine and the fault is after the redirect. The probe
    # chains hold only a RETURN, so they count without changing the path.
    # The destination match is the method's scope: documentation-address
    # methods name it, redirect-all and probe match every plain-HTTP
    # destination from this one device. The target rule is the method itself.
    _ptr_dst=""
    portal_trial_method_all "$_ptr_method" || _ptr_dst="-d $TRIAL_ADDRESS"
    # shellcheck disable=SC2086
    if ! { ipt -t raw -N "$TRIAL_RAW_CHAIN" &&
           ipt -t raw -A "$TRIAL_RAW_CHAIN" -j RETURN &&
           ipt -t raw -I PREROUTING 1 -i "$_ptr_iface" -m mac --mac-source "$1" $_ptr_dst -p tcp --dport 80 -j "$TRIAL_RAW_CHAIN" &&
           ipt -t nat -N "$TRIAL_PROBE_CHAIN" &&
           ipt -t nat -A "$TRIAL_PROBE_CHAIN" -j RETURN &&
           ipt -t nat -I PREROUTING 1 -i "$_ptr_iface" -m mac --mac-source "$1" $_ptr_dst -p tcp --dport 80 -j "$TRIAL_PROBE_CHAIN" &&
           ipt -t nat -N "$NAT_CHAIN" &&
           { [ "$_ptr_method" != "all-http-redirect" ] || portal_append_nat_exempts; } &&
           portal_trial_append_target "$_ptr_method" "$_ptr_gw" &&
           ipt -t nat -I PREROUTING 2 -i "$_ptr_iface" -m mac --mac-source "$1" $_ptr_dst -p tcp --dport 80 -j "$NAT_CHAIN" &&
           portal_trial_install_extra "$_ptr_method" "$_ptr_iface" "$1"; }; then
        portal_trial_clear
        portal_trial_refuse 1 "the interception rules could not be installed (method $_ptr_method)"
        return 1
    fi
    # Installed is not the same as present. trial_armed=yes must mean the
    # redirect jump is really in the kernel, so read it back before
    # declaring success; a rule that vanished between install and check
    # is a failed trial, and it is cleared rather than left half-armed.
    # shellcheck disable=SC2086
    if ! ipt -t nat -C PREROUTING -i "$_ptr_iface" -m mac --mac-source "$1" \
            $_ptr_dst -p tcp --dport 80 -j "$NAT_CHAIN" 2>/dev/null ||
       ! portal_trial_target_present "$_ptr_method" "$_ptr_gw" ||
       ! portal_trial_extra_present "$_ptr_method" "$_ptr_iface" "$1"; then
        portal_trial_clear
        portal_trial_refuse 1 "the rules were installed but the $_ptr_method rule is not present; the trial was removed"
        return 1
    fi
    portal_trial_evidence "armed"
    # Trial expiry must not wait for the supervisor either.
    portal_watchdog_start || true
    portal_log "one-client trial activated (method $_ptr_method, watchdog=$(portal_watchdog_word))"
    printf 'trial armed for %s until %s; method %s; the interception rule is present; reply %s\n' "$1" "$((_ptr_now + 120))" "$_ptr_method" "$_ptr_reply"
}

# The method's terminal rule inside the nat chain. REDIRECT names no address;
# the DNAT methods name one on purpose, so the device test can prove whether
# this ROM honours a rewritten destination that is the gateway, or loopback.
portal_trial_append_target() {
    # shellcheck disable=SC2086
    case "$1" in
        dnat-gateway) ipt -t nat -A "$NAT_CHAIN" -p tcp --dport 80 -j DNAT --to-destination "$2:80" ;;
        dnat-loopback) ipt -t nat -A "$NAT_CHAIN" -p tcp --dport 80 -j DNAT --to-destination 127.0.0.1:80 ;;
        redirect-altport) ipt -t nat -A "$NAT_CHAIN" -p tcp --dport 80 -j REDIRECT --to-ports 8080 ;;
        probe-ips)
            _pta_ips=$(portal_trial_probe_ips) || return 1
            [ -n "$_pta_ips" ] || return 1
            for _pta_ip in $_pta_ips; do
                # shellcheck disable=SC2086
                ipt -t nat -A "$NAT_CHAIN" -p tcp -d "$_pta_ip" --dport 80 -j REDIRECT --to-ports 80 || return 1
            done
            ;;
        *) ipt -t nat -A "$NAT_CHAIN" -p tcp --dport 80 -j REDIRECT --to-ports 80 ;;
    esac
}

portal_trial_target_present() {
    # shellcheck disable=SC2086
    case "$1" in
        dnat-gateway) ipt -t nat -C "$NAT_CHAIN" -p tcp --dport 80 -j DNAT --to-destination "$2:80" 2>/dev/null ;;
        dnat-loopback) ipt -t nat -C "$NAT_CHAIN" -p tcp --dport 80 -j DNAT --to-destination 127.0.0.1:80 2>/dev/null ;;
        redirect-altport) ipt -t nat -C "$NAT_CHAIN" -p tcp --dport 80 -j REDIRECT --to-ports 8080 2>/dev/null ;;
        probe-ips) ipt -t nat -S "$NAT_CHAIN" 2>/dev/null | "$SCGKEG_GREP" -q -- "-j REDIRECT --to-ports 80" ;;
        *) ipt -t nat -C "$NAT_CHAIN" -p tcp --dport 80 -j REDIRECT --to-ports 80 2>/dev/null ;;
    esac
}

# Android's own probe names, resolved on this phone at arm time. The list
# moves, which is exactly why probe-ips is a trial and not the product: a
# name that resolves to nothing here is skipped, and no addresses at all is
# a loud refusal, never an empty chain declared armed.
portal_trial_probe_ips() {
    if [ -n "${SCGKEG_PORTAL_PROBE_IPS:-}" ]; then
        printf '%s\n' "$SCGKEG_PORTAL_PROBE_IPS"
        return 0
    fi
    _ptp_out=""
    for _ptp_name in connectivitycheck.gstatic.com connectivitycheck.android.com www.google.com play.googleapis.com; do
        _ptp_ips=$(portal_resolve_name "$_ptp_name" 2>/dev/null)
        for _ptp_ip in $_ptp_ips; do
            scgkeg_valid_ipv4 "$_ptp_ip" && _ptp_out="$_ptp_out $_ptp_ip"
        done
    done
    [ -n "$_ptp_out" ] || return 1
    printf '%s\n' "$_ptp_out"
}

portal_resolve_name() {
    if [ -x "$KSU_BUSYBOX" ] && "$KSU_BUSYBOX" --list 2>/dev/null | "$SCGKEG_GREP" -qx 'nslookup'; then
        "$KSU_BUSYBOX" nslookup "$1" 2>/dev/null | "$SCGKEG_AWK" '/^Address[^:]*: / { print $NF }' | "$SCGKEG_SED" -n '2,$p'
        return 0
    fi
    if command -v nslookup >/dev/null 2>&1; then
        nslookup "$1" 2>/dev/null | "$SCGKEG_AWK" '/^Address: / { print $2 }'
        return 0
    fi
    return 1
}

# A second copy of the page on :8080, for the altport trial only. It is
# probed before any rule names it, and stopped by every clear, so a leftover
# listener on 8080 cannot outlive the trial that started it.
TRIAL_PID_FILE="$SCGKEG_RUN_DIR/portal.trial.pid"
portal_trial_altport_start() {
    _pts_existing=$(portal_pidfile_pid "$TRIAL_PID_FILE") || _pts_existing=""
    if [ -n "$_pts_existing" ] && portal_pid_is_httpd "$_pts_existing" altport; then
        portal_fetch "http://$1:8080/cgi-bin/ping"
        return $?
    fi
    [ -n "$_pts_existing" ] && portal_log "discarding stale altport pid record $_pts_existing (dead or recycled; not signalling it)"
    _pts_httpd=$(portal_httpd_resolve) || return 1
    portal_write_conf || return 1
    # shellcheck disable=SC2086
    SCGKEG_ROOT="$ROOTDIR" SCGKEG_STATE_DIR="$SCGKEG_STATE_DIR" \
        $_pts_httpd -f -p "$1:8080" -h "$WEBROOT" -c "$HTTPD_CONF" \
        >> "$SERVER_LOG" 2>&1 &
    _pts_pid=$!
    printf '%s\n' "$_pts_pid" > "$TRIAL_PID_FILE" 2>/dev/null || true
    scgkeg_sleep 1
    portal_pid_alive "$_pts_pid" || return 1
    portal_fetch "http://$1:8080/cgi-bin/ping"
}

# Identity-checked like the main server: a recycled pid is never killed.
portal_trial_altport_stop() {
    _pts_pid=$(portal_pidfile_pid "$TRIAL_PID_FILE") || { "$SCGKEG_RM" -f "$TRIAL_PID_FILE" 2>/dev/null || true; return 0; }
    if portal_pid_alive "$_pts_pid"; then
        if ! portal_pid_is_httpd "$_pts_pid" altport; then
            portal_log "altport pid record $_pts_pid is not our httpd (recycled?); not signalling it"
            "$SCGKEG_RM" -f "$TRIAL_PID_FILE" 2>/dev/null || true
            return 0
        fi
        kill -TERM "$_pts_pid" 2>/dev/null || true
        _pts_waited=0
        while [ "$_pts_waited" -lt 5 ] && portal_pid_alive "$_pts_pid"; do
            scgkeg_sleep 1
            _pts_waited=$((_pts_waited + 1))
        done
        if portal_pid_alive "$_pts_pid" && portal_pid_is_httpd "$_pts_pid" altport; then
            kill -KILL "$_pts_pid" 2>/dev/null || true
        fi
        if portal_pid_alive "$_pts_pid" && portal_pid_is_httpd "$_pts_pid" altport; then
            portal_log "altport server pid $_pts_pid did not exit after KILL"
            return 1
        fi
    fi
    "$SCGKEG_RM" -f "$TRIAL_PID_FILE" 2>/dev/null || true
    return 0
}

# What a method adds beyond the nat chain. probe and probe-ips reset :443
# for this one device so the client falls back to plain HTTP and meets the
# page; it is a reset, not a drop, and it touches no other device and no
# other port. redirect-altport needs its second server proven first.
portal_trial_install_extra() {
    case "$1" in
        redirect-altport)
            portal_trial_altport_start "$(portal_state_field gw)"
            ;;
        all-http-redirect)
            # The companions, in our own chains, for this one device: DNS
            # counted at the raw hook and allowed through FORWARD (honest
            # resolution is what lets the client send the HTTP probe at
            # all), :443 reset so the probes agree. Nothing is dropped:
            # every other packet RETURNs to the system's own rules.
            # shellcheck disable=SC2086
            ipt -t raw -I PREROUTING 1 -i "$2" -m mac --mac-source "$3" -p udp --dport 53 -j "$TRIAL_RAW_CHAIN" &&
            ipt -t raw -I PREROUTING 1 -i "$2" -m mac --mac-source "$3" -p tcp --dport 53 -j "$TRIAL_RAW_CHAIN" &&
            ipt -N "$TRIAL_FWD_CHAIN" &&
            ipt -A "$TRIAL_FWD_CHAIN" -p udp --dport 53 -j ACCEPT &&
            ipt -A "$TRIAL_FWD_CHAIN" -p tcp --dport 53 -j ACCEPT &&
            ipt -A "$TRIAL_FWD_CHAIN" -p tcp --dport 443 -j REJECT --reject-with tcp-reset &&
            ipt -A "$TRIAL_FWD_CHAIN" -j RETURN &&
            ipt -I FORWARD 1 -i "$2" -m mac --mac-source "$3" -j "$TRIAL_FWD_CHAIN"
            ;;
        probe | probe-ips)
            # shellcheck disable=SC2086
            ipt -N "$TRIAL_FWD_CHAIN" &&
            ipt -A "$TRIAL_FWD_CHAIN" -p tcp --dport 443 -j REJECT --reject-with tcp-reset &&
            ipt -I FORWARD 1 -i "$2" -m mac --mac-source "$3" -j "$TRIAL_FWD_CHAIN"
            ;;
        *) return 0 ;;
    esac
}

# Read-back for what a method adds beyond the nat chain. Only the discovery
# bundle is asserted rule by rule: declaring it armed while its DNS or
# reset companion is missing would repeat the silent half-arm this trial
# exists to rule out.
portal_trial_extra_present() {
    [ "$1" = "all-http-redirect" ] || return 0
    # shellcheck disable=SC2086
    ipt -C FORWARD -i "$2" -m mac --mac-source "$3" -j "$TRIAL_FWD_CHAIN" 2>/dev/null &&
    ipt -C "$TRIAL_FWD_CHAIN" -p udp --dport 53 -j ACCEPT 2>/dev/null &&
    ipt -C "$TRIAL_FWD_CHAIN" -p tcp --dport 443 -j REJECT --reject-with tcp-reset 2>/dev/null
}

# Verified like the gate: jumps and chains read back absent, altport
# server identity-checked. On failure the trial file stays, so reconcile
# keeps retrying and status shows trial=yes removal=failed instead of a
# claimed cleanup over live interception rules.
portal_trial_clear() {
    # Snapshot before anything is removed: after this runs there is no rule, no
    # counter and no deadline left to read.
    if [ -f "$TRIAL_FILE" ]; then
        portal_trial_evidence "cleared"
    fi
    IPT=$(portal_iptables_resolve) || IPT=""
    _ptc_rc=0
    if [ -n "${IPT:-}" ]; then
        portal_drop_jumps v4 "$TRIAL_RAW_CHAIN" PREROUTING raw || _ptc_rc=1
        portal_drop_jumps v4 "$TRIAL_PROBE_CHAIN" PREROUTING nat || _ptc_rc=1
        portal_drop_jumps v4 "$TRIAL_FWD_CHAIN" FORWARD filter || _ptc_rc=1
        ipt -t raw -F "$TRIAL_RAW_CHAIN" 2>/dev/null || true
        ipt -t raw -X "$TRIAL_RAW_CHAIN" 2>/dev/null || true
        ipt -t nat -F "$TRIAL_PROBE_CHAIN" 2>/dev/null || true
        ipt -t nat -X "$TRIAL_PROBE_CHAIN" 2>/dev/null || true
        ipt -F "$TRIAL_FWD_CHAIN" 2>/dev/null || true
        ipt -X "$TRIAL_FWD_CHAIN" 2>/dev/null || true
        # The nat chain is the trial's in preview; while the gate is armed
        # it is the gate's and must not be flushed here.
        if ! portal_armed; then
            portal_drop_jumps v4 "$NAT_CHAIN" PREROUTING nat || _ptc_rc=1
            ipt -t nat -F "$NAT_CHAIN" 2>/dev/null || true
            ipt -t nat -X "$NAT_CHAIN" 2>/dev/null || true
        fi
        # Read-back: no trial jump, no trial chain left.
        for _ptc_pair in "raw PREROUTING $TRIAL_RAW_CHAIN" "nat PREROUTING $TRIAL_PROBE_CHAIN" \
            "filter FORWARD $TRIAL_FWD_CHAIN"; do
            # shellcheck disable=SC2086 # fixed word list above
            set -- $_ptc_pair
            _ptc_list=$(ipt -t "$1" -S "$2" 2>/dev/null) || { _ptc_rc=1; continue; }
            printf '%s\n' "$_ptc_list" | "$SCGKEG_GREP" -qF -- "-j $3" && _ptc_rc=1
        done
        for _ptc_pair in "raw $TRIAL_RAW_CHAIN" "nat $TRIAL_PROBE_CHAIN" "filter $TRIAL_FWD_CHAIN"; do
            # shellcheck disable=SC2086 # fixed word list above
            set -- $_ptc_pair
            ipt -t "$1" -S "$2" >/dev/null 2>&1 && _ptc_rc=1
        done
        if ! portal_armed; then
            _ptc_list=$(ipt -t nat -S PREROUTING 2>/dev/null) || _ptc_rc=1
            printf '%s\n' "${_ptc_list:-}" | "$SCGKEG_GREP" -qF -- "-j $NAT_CHAIN" && _ptc_rc=1
            ipt -t nat -S "$NAT_CHAIN" >/dev/null 2>&1 && _ptc_rc=1
        fi
    elif [ -f "$TRIAL_FILE" ]; then
        _ptc_rc=1
    fi
    portal_trial_altport_stop || _ptc_rc=1
    if [ "$_ptc_rc" -ne 0 ]; then
        portal_removal_mark failed "trial jumps/chains still present or unverifiable"
        return 1
    fi
    "$SCGKEG_RM" -f "$TRIAL_FILE" 2>/dev/null || true
    return 0
}

# Trial expiry, enforced by reconcile/watchdog/preview tick alike -- not
# only by the supervisor. Returns non-zero when an expired trial could
# not be cleared and verified.
portal_trial_expire_check() {
    [ -f "$TRIAL_FILE" ] || return 0
    IFS='|' read -r _ptec_deadline _ptec_mac _ptec_method _ptec_reply < "$TRIAL_FILE" || _ptec_deadline=0
    _ptec_now=$(scgkeg_now) || _ptec_now=0
    if ! scgkeg_valid_uint "${_ptec_deadline:-}" || ! scgkeg_valid_uint "${_ptec_now:-}" ||
       [ "$_ptec_now" -le 0 ] || [ "$_ptec_now" -ge "$_ptec_deadline" ]; then
        portal_log "one-device trial expired; clearing it (verified)"
        portal_trial_clear
        return $?
    fi
    return 0
}

# --- the trial's own evidence -----------------------------------------------
# A failed trial has three causes that look identical from the client: it was
# never armed against this device, it was armed and the deadline passed before
# the client opened the address, or it was armed and the packet never matched
# the rule. This prints what tells them apart. Read only: it installs nothing
# and removes nothing.
portal_trial_log_count() {
    _rtl_n=0
    if [ -f "$SCGKEG_LOG_FILE" ]; then
        _rtl_n=$("$SCGKEG_GREP" -c -F "$1" "$SCGKEG_LOG_FILE" 2>/dev/null)
        [ -n "$_rtl_n" ] || _rtl_n=0
    fi
    printf '%s\n' "$_rtl_n"
}

# Packet and byte counters for one chain, optionally only the first rule that
# matches a string. The test suite's mock prints no counters, so "unavailable"
# is a real answer here and not a failure of the report.
portal_rule_counters() {
    _prc_table="$1"
    _prc_chain="$2"
    _prc_match="${3:-}"
    [ -n "${IPT:-}" ] || { printf 'unavailable\n'; return 0; }
    # shellcheck disable=SC2086
    _prc_out=$(ipt -t "$_prc_table" -L "$_prc_chain" -v -n 2>/dev/null)
    if [ -n "$_prc_match" ]; then
        _prc_out=$(printf '%s\n' "$_prc_out" | "$SCGKEG_GREP" -F "$_prc_match")
    fi
    printf '%s\n' "$_prc_out" | "$SCGKEG_SED" -n '1p' | "$SCGKEG_AWK" '
        NF >= 2 && $1 ~ /^[0-9]+$/ && $2 ~ /^[0-9]+$/ { print $1 " " $2; found = 1 }
        END { if (!found) print "unavailable" }
    '
}

# Written on arming and again before anything is cleared. The rule, its
# counters and the neighbour entry are gone within a minute of the window
# closing, so without this the next failure is unreadable.
# Sum of packet/byte counters over every rule in a chain matching a string
# (the DNS companion is two rules, udp and tcp; one number is the evidence).
portal_rule_counters_sum() {
    [ -n "${IPT:-}" ] || { printf 'unavailable\n'; return 0; }
    # shellcheck disable=SC2086
    ipt -t "$1" -L "$2" -v -n 2>/dev/null | "$SCGKEG_GREP" -F "$3" | "$SCGKEG_AWK" '
        NF >= 2 && $1 ~ /^[0-9]+$/ && $2 ~ /^[0-9]+$/ { p += $1; b += $2; found = 1 }
        END { if (found) print p " " b; else print "unavailable" }
    '
}

portal_trial_evidence() {
    _tev_phase="$1"
    _tev_iface=$(portal_state_field iface) || _tev_iface=""
    _tev_gw=$(portal_state_field gw) || _tev_gw=""
    _tev_deadline=""
    _tev_mac=""
    _tev_method=""
    if [ -f "$TRIAL_FILE" ]; then
        IFS='|' read -r _tev_deadline _tev_mac _tev_method _tev_reply < "$TRIAL_FILE" || true
    fi
    portal_trial_method_valid "${_tev_method:-}" || _tev_method=redirect
    _tev_receipt=$(portal_receipt_fresh_mac) || _tev_receipt=""
    _tev_now=$(scgkeg_now) || _tev_now=0
    _tev_neigh="unknown"
    if [ -n "${_tev_mac:-}" ] && [ -n "${SCGKEG_IP:-}" ]; then
        _tev_n=$("$SCGKEG_IP" neigh show 2>/dev/null | "$SCGKEG_GREP" -i -F "$_tev_mac" | "$SCGKEG_SED" -n '1p')
        [ -n "$_tev_n" ] && _tev_neigh="$_tev_n"
    fi
    _tev_tmp="$TRIAL_EVIDENCE.new"
    {
        printf 'phase=%s\n' "$_tev_phase"
        printf 'when=%s\n' "$_tev_now"
        printf 'iface=%s\n' "${_tev_iface:-none}"
        printf 'gateway=%s\n' "${_tev_gw:-none}"
        printf 'trial_address=%s\n' "$TRIAL_ADDRESS"
        printf 'trial_mac=%s\n' "${_tev_mac:-none}"
        printf 'trial_method=%s\n' "$_tev_method"
        printf 'trial_reply=%s\n' "${_tev_reply:-200}"
        printf 'receipt_mac=%s\n' "${_tev_receipt:-none}"
        printf 'deadline=%s\n' "${_tev_deadline:-0}"
        printf 'neighbour=%s\n' "$_tev_neigh"
        for _tev_pair in "raw:PREROUTING" "nat:PREROUTING" "nat:$NAT_CHAIN" "filter:FORWARD" "filter:$TRIAL_FWD_CHAIN"; do
            _tev_table=${_tev_pair%%:*}
            _tev_chain=${_tev_pair#*:}
            printf '\n--- iptables -t %s -S %s\n' "$_tev_table" "$_tev_chain"
            if [ -n "${IPT:-}" ]; then
                # shellcheck disable=SC2086
                ipt -t "$_tev_table" -S "$_tev_chain" 2>&1 | "$SCGKEG_SED" -n '1,40p'
                printf '%s\n' "--- iptables -t $_tev_table -L $_tev_chain -vnx"
                # shellcheck disable=SC2086
                ipt -t "$_tev_table" -L "$_tev_chain" -v -n -x 2>&1 | "$SCGKEG_SED" -n '1,40p'
            else
                printf 'iptables unavailable\n'
            fi
        done
    } > "$_tev_tmp" 2>/dev/null && mv "$_tev_tmp" "$TRIAL_EVIDENCE" 2>/dev/null
    [ -f "$TRIAL_EVIDENCE" ] || portal_log "could not write the trial evidence snapshot"
}

portal_trial_evidence_show() {
    if [ -f "$TRIAL_EVIDENCE" ]; then
        "$SCGKEG_CAT" "$TRIAL_EVIDENCE"
    else
        printf 'no trial evidence recorded\n'
    fi
}

portal_trial_report() {
    _rtr_state=$(portal_state_field state) || _rtr_state="none"
    _rtr_iface=$(portal_state_field iface) || _rtr_iface=""
    _rtr_gw=$(portal_state_field gw) || _rtr_gw=""
    _rtr_receipt=$(portal_receipt_fresh_mac) || _rtr_receipt=""
    printf 'state=%s\n' "$_rtr_state"
    printf 'iface=%s\n' "${_rtr_iface:-none}"
    printf 'gateway=%s\n' "${_rtr_gw:-none}"
    printf 'receipt_mac=%s\n' "${_rtr_receipt:-none}"
    printf 'receipt_state=%s\n' "$(portal_receipt_state)"
    printf 'trial_address=%s\n' "$TRIAL_ADDRESS"
    printf 'selected_method=%s\n' "$(portal_trial_method)"
    _rtr_mac=""
    _rtr_method=redirect
    if [ -f "$TRIAL_FILE" ]; then
        _rtr_deadline=""
        IFS='|' read -r _rtr_deadline _rtr_mac _rtr_method _rtr_reply < "$TRIAL_FILE" || true
        portal_trial_method_valid "${_rtr_method:-}" || _rtr_method=redirect
        _rtr_now=$(scgkeg_now) || _rtr_now=0
        printf 'trial_armed=yes\n'
        printf 'trial_method=%s\n' "$_rtr_method"
        portal_reply_valid "${_rtr_reply:-}" || _rtr_reply=200
        printf 'trial_reply=%s\n' "$_rtr_reply"
        printf 'trial_device_registered=%s\n' "$(portal_whoami_state "${_rtr_mac:-}")"
        printf 'trial_mac=%s\n' "${_rtr_mac:-none}"
        printf 'trial_deadline=%s\n' "${_rtr_deadline:-0}"
        if scgkeg_valid_uint "${_rtr_deadline:-}" && scgkeg_valid_uint "${_rtr_now:-}" && [ "$_rtr_now" -gt 0 ]; then
            printf 'trial_seconds_left=%s\n' "$((_rtr_deadline - _rtr_now))"
        else
            printf 'trial_seconds_left=unknown\n'
        fi
        if [ -n "${_rtr_mac:-}" ] && [ "${_rtr_receipt:-}" = "$_rtr_mac" ]; then
            printf 'trial_mac_matches_receipt=yes\n'
        else
            printf 'trial_mac_matches_receipt=no\n'
        fi
    else
        printf 'trial_armed=no\n'
        printf 'trial_method=none\n'
        printf 'trial_mac=none\n'
        printf 'trial_seconds_left=none\n'
        printf 'trial_mac_matches_receipt=none\n'
    fi
    IPT=$(portal_iptables_resolve) || IPT=""
    if [ -z "$IPT" ]; then
        printf 'iptables=none\n'
        printf 'trial_rule=unknown\n'
        printf 'trial_counters=unavailable\n'
    else
        printf 'iptables=present\n'
        _rtr_dst="-d $TRIAL_ADDRESS"
        portal_trial_method_all "$_rtr_method" && _rtr_dst=""
        if [ -n "${_rtr_mac:-}" ] && [ -n "${_rtr_iface:-}" ]; then
            # shellcheck disable=SC2086
            if ipt -t nat -C PREROUTING -i "$_rtr_iface" -m mac --mac-source "$_rtr_mac" \
                $_rtr_dst -p tcp --dport 80 -j "$NAT_CHAIN" 2>/dev/null &&
               portal_trial_target_present "$_rtr_method" "$_rtr_gw"; then
                printf 'trial_rule=present\n'
            else
                printf 'trial_rule=absent\n'
            fi
        else
            printf 'trial_rule=absent\n'
        fi
        _rtr_count_match="$TRIAL_ADDRESS"
        portal_trial_method_all "$_rtr_method" && _rtr_count_match="$NAT_CHAIN"
        printf 'trial_raw=%s\n' "$(portal_rule_counters raw PREROUTING "$_rtr_count_match")"
        printf 'trial_nat=%s\n' "$(portal_rule_counters nat PREROUTING "$_rtr_count_match")"
        printf 'trial_redirect=%s\n' "$(portal_rule_counters nat "$NAT_CHAIN")"
        printf 'trial_dns=%s\n' "$(portal_rule_counters_sum filter "$TRIAL_FWD_CHAIN" 'dpt:53')"
        printf 'trial_https=%s\n' "$(portal_rule_counters filter "$TRIAL_FWD_CHAIN" 'dpt:443')"
    fi
    printf 'gateway_page_hits=%s\n' "$(portal_trial_log_count 'direct gateway page reached from client')"
    printf 'trial_destination_hits=%s\n' "$(portal_trial_log_count 'trial destination reached CGI from client')"
    if [ -f "$TRIAL_EVIDENCE" ]; then
        printf 'trial_evidence=%s\n' "$TRIAL_EVIDENCE"
    else
        printf 'trial_evidence=none\n'
    fi
}

portal_preview_tick() {
    _ppt_iface=$(portal_state_field iface)
    _ppt_gw=$(portal_state_field gw)
    if [ "$(portal_iface)" != "$_ppt_iface" ] ||
       [ "$(portal_gateway "$_ppt_iface")" != "$_ppt_gw" ] || ! portal_probe_run; then
        portal_log "preview path changed or stopped answering; removing the trial"
        portal_down keep-watchdog
        return 1
    fi
    portal_trial_expire_check
    return $?
}

portal_append_row() {
    _f="$1"
    _row="$2"
    printf '%s\n' "$_row" >> "$_f" 2>/dev/null || return 1
    "$SCGKEG_CHMOD" 0600 "$_f" 2>/dev/null || true
    return 0
}

portal_client_count() {
    [ -f "$CLIENTS_FILE" ] || { printf '0\n'; return 0; }
    "$SCGKEG_AWK" -F'|' -v now="$(scgkeg_now)" '$5 == "active" && ($7 == "" || $7 == 0 || $7 > now) { n++ } END { print n + 0 }' "$CLIENTS_FILE" 2>/dev/null
}

# One line, pipe-separated: state|name|expires|cookie_match. State is
# registered, expired or unregistered. The cookie is re-read on every visit
# and reported, never trusted as identity on its own: the MAC is the key,
# the cookie is the device's own id bound to that registration.
portal_whoami() {
    _pw_mac=$(printf '%s' "${1:-}" | "$SCGKEG_TR" 'A-Z' 'a-z')
    scgkeg_valid_mac "$_pw_mac" || { printf 'unregistered||0|no\n'; return 0; }
    [ -f "$CLIENTS_FILE" ] || { printf 'unregistered||0|no\n'; return 0; }
    "$SCGKEG_AWK" -F'|' -v m="$_pw_mac" -v c="${2:-}" -v now="$(scgkeg_now)" '
        tolower($1) == m {
            state = "unregistered"
            if ($5 == "active") state = ($7 == "" || $7 == 0 || $7 > now) ? "registered" : "expired"
            match_cookie = (c != "" && $6 != "" && c == $6) ? "yes" : "no"
            print state "|" $2 "|" ($7 == "" ? 0 : $7) "|" match_cookie
            found = 1
            exit
        }
        END { if (!found) print "unregistered||0|no" }' "$CLIENTS_FILE" 2>/dev/null
}

portal_whoami_state() {
    _pws=$(portal_whoami "${1:-}" "")
    printf '%s\n' "${_pws%%|*}"
}

# --- registration <-> kernel sync -------------------------------------------
# portal_ensure_exempt MAC: the ACCEPT/RETURN for one registered device,
# inserted ahead of the DROP/REDIRECT and verified by position. A stale
# rule sitting after the barrier is deleted and re-inserted, never counted
# as success. Covers v4 filter, v4 nat and (when enforced) v6.
portal_exempt_one() {
    # $1 fam, $2 table, $3 chain, $4 mac, $5 target, $6 barrier
    _peo_tries=0
    while [ "$_peo_tries" -lt 3 ]; do
        _peo_tries=$((_peo_tries + 1))
        if [ "$1" = v6 ]; then
            _peo_list=$(ipt6 -t "$2" -S "$3" 2>/dev/null) || return 1
        else
            _peo_list=$(ipt -t "$2" -S "$3" 2>/dev/null) || return 1
        fi
        if portal_listing_mac_before "$_peo_list" "$4" "$5" "$6"; then
            return 0
        fi
        # Barrier position (1-based among -A rules) is the insert point.
        _peo_pos=$(printf '%s\n' "$_peo_list" | "$SCGKEG_AWK" -v bar="-j $6" '
            BEGIN { bar = tolower(bar) }
            /^-A / { n++; if (!pos && index(tolower($0), bar)) pos = n }
            END { print pos + 0 }')
        case "$_peo_pos" in '' | *[!0-9]* | 0) return 1 ;; esac
        # Delete any copy of this MAC rule (e.g. stranded after the DROP).
        if printf '%s\n' "$_peo_list" | "$SCGKEG_GREP" -qiF -- "--mac-source $4"; then
            if [ "$1" = v6 ]; then
                ipt6 -t "$2" -D "$3" -m mac --mac-source "$4" -j "$5" 2>/dev/null || return 1
            else
                ipt -t "$2" -D "$3" -m mac --mac-source "$4" -j "$5" 2>/dev/null || return 1
            fi
            continue
        fi
        if [ "$1" = v6 ]; then
            ipt6 -t "$2" -I "$3" "$_peo_pos" -m mac --mac-source "$4" -j "$5" || return 1
        else
            ipt -t "$2" -I "$3" "$_peo_pos" -m mac --mac-source "$4" -j "$5" || return 1
        fi
    done
    # Final read-back after the last insert/delete round.
    if [ "$1" = v6 ]; then
        _peo_list=$(ipt6 -t "$2" -S "$3" 2>/dev/null) || return 1
    else
        _peo_list=$(ipt -t "$2" -S "$3" 2>/dev/null) || return 1
    fi
    portal_listing_mac_before "$_peo_list" "$4" "$5" "$6"
}

portal_ensure_exempt() {
    _pee_mac=$(portal_lower "$1")
    scgkeg_valid_mac "$_pee_mac" || return 1
    IPT=$(portal_iptables_resolve) || IPT=""
    [ -n "${IPT:-}" ] || return 1
    portal_exempt_one v4 filter "$CHAIN" "$_pee_mac" ACCEPT DROP || return 1
    portal_exempt_one v4 nat "$NAT_CHAIN" "$_pee_mac" RETURN REDIRECT || return 1
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    if [ -n "${IPT6:-}" ]; then
        if ipt6 -S "$CHAIN6" >/dev/null 2>&1; then
            portal_exempt_one v6 filter "$CHAIN6" "$_pee_mac" ACCEPT DROP || return 1
        elif [ "$(scgkeg_trim "$("$SCGKEG_CAT" "$V6_FILE" 2>/dev/null)")" = enforced ]; then
            portal_log "IPv6 gate chain is missing while recorded enforced; registration exemption unverified on v6"
            return 1
        fi
    elif [ "$(scgkeg_trim "$("$SCGKEG_CAT" "$V6_FILE" 2>/dev/null)")" = enforced ]; then
        return 1
    fi
    return 0
}

# portal_ensure_not_exempt MAC: every copy gone, verified. Used on
# expiry/revoke/delete so a device does not keep its ACCEPT forever.
portal_not_exempt_one() {
    _pneo_tries=0
    while [ "$_pneo_tries" -lt 10 ]; do
        _pneo_tries=$((_pneo_tries + 1))
        if [ "$1" = v6 ]; then
            _pneo_list=$(ipt6 -t "$2" -S "$3" 2>/dev/null) || return 0
        else
            _pneo_list=$(ipt -t "$2" -S "$3" 2>/dev/null) || return 0
        fi
        printf '%s\n' "$_pneo_list" | "$SCGKEG_GREP" -qiF -- "--mac-source $4" || return 0
        if [ "$1" = v6 ]; then
            ipt6 -t "$2" -D "$3" -m mac --mac-source "$4" -j "$5" 2>/dev/null || return 1
        else
            ipt -t "$2" -D "$3" -m mac --mac-source "$4" -j "$5" 2>/dev/null || return 1
        fi
    done
    return 1
}

portal_ensure_not_exempt() {
    _pene_mac=$(portal_lower "$1")
    scgkeg_valid_mac "$_pene_mac" || return 1
    IPT=$(portal_iptables_resolve) || IPT=""
    [ -n "${IPT:-}" ] || return 1
    _pene_rc=0
    portal_not_exempt_one v4 filter "$CHAIN" "$_pene_mac" ACCEPT || _pene_rc=1
    portal_not_exempt_one v4 nat "$NAT_CHAIN" "$_pene_mac" RETURN || _pene_rc=1
    IPT6=$(portal_ip6tables_resolve) || IPT6=""
    if [ -n "${IPT6:-}" ]; then
        portal_not_exempt_one v6 filter "$CHAIN6" "$_pene_mac" ACCEPT || _pene_rc=1
    elif [ "$(scgkeg_trim "$("$SCGKEG_CAT" "$V6_FILE" 2>/dev/null)")" = enforced ]; then
        _pene_rc=1
    fi
    return "$_pene_rc"
}

# Re-evaluate every registration against the live gate: active+unexpired
# devices exempt (position-verified), expired/revoked devices lose their
# ACCEPT. Called by reconcile while armed, so expiry takes effect without
# waiting for a re-arm. Non-zero when any device could not be synced.
portal_sync_registrations() {
    portal_armed || return 0
    [ -f "$CLIENTS_FILE" ] || return 0
    _psr_rc=0
    while IFS='|' read -r _psr_mac _psr_label _psr_first _psr_last _psr_state _psr_cookie _psr_expires; do
        [ -n "$_psr_mac" ] || continue
        _psr_mac=$(portal_lower "$_psr_mac")
        scgkeg_valid_mac "$_psr_mac" || continue
        if portal_row_active "$_psr_state" "${_psr_expires:-}"; then
            portal_ensure_exempt "$_psr_mac" || { portal_log "registration sync failed for $_psr_mac (exemption not verified)"; _psr_rc=1; }
        else
            portal_ensure_not_exempt "$_psr_mac" || { portal_log "registration sync failed for $_psr_mac (expired/revoked exemption still present)"; _psr_rc=1; }
        fi
    done < "$CLIENTS_FILE"
    return "$_psr_rc"
}

portal_register() {
    _r_mac=$(printf '%s' "${1:-}" | "$SCGKEG_TR" 'A-Z' 'a-z')
    scgkeg_valid_mac "$_r_mac" || { printf 'portal.sh: invalid MAC: %s\n' "${1:-}" >&2; return 2; }
    _r_label=$(portal_sanitize_name "${2:-}")
    _r_cookie=${3:-}
    portal_valid_cookie "$_r_cookie" || _r_cookie=""
    "$SCGKEG_MKDIR" -p "$PORTAL_DIR" 2>/dev/null || true
    "$SCGKEG_CHMOD" 0700 "$PORTAL_DIR" 2>/dev/null || true
    _now=$(scgkeg_now)
    _r_expires=$((_now + $(portal_registration_days) * 86400))
    if [ -f "$CLIENTS_FILE" ] && "$SCGKEG_AWK" -F'|' -v m="$_r_mac" 'tolower($1) == m { found = 1 } END { exit !found }' "$CLIENTS_FILE"; then
        # Keep the stored cookie when the caller presents none or the same
        # one; a fresh valid cookie replaces it (the device cleared its
        # storage and registered again). The printed cookie is the one now
        # bound, so the page can set exactly that value.
        _r_stored=$("$SCGKEG_AWK" -F'|' -v m="$_r_mac" 'tolower($1) == m { print $6; exit }' "$CLIENTS_FILE" 2>/dev/null)
        [ -n "$_r_cookie" ] || _r_cookie=$_r_stored
        portal_valid_cookie "$_r_cookie" || _r_cookie=$(portal_new_cookie)
        _rows=$("$SCGKEG_AWK" -F'|' -v m="$_r_mac" -v t="$_now" -v l="$_r_label" -v c="$_r_cookie" -v e="$_r_expires" '
            BEGIN { OFS = "|" }
            tolower($1) == m { $1 = m; $2 = (l != "" ? l : $2); $4 = t; $5 = "active"; $6 = c; $7 = e; print; next }
            { print }' "$CLIENTS_FILE" 2>/dev/null)
        scgkeg_atomic_write "$CLIENTS_FILE" "$_rows" || return 1
    else
        [ -n "$_r_cookie" ] || _r_cookie=$(portal_new_cookie)
        portal_append_row "$CLIENTS_FILE" "$_r_mac|$_r_label|$_now|$_now|active|$_r_cookie|$_r_expires" || return 1
    fi
    # The exemption goes in ahead of the DROP/REDIRECT and is verified by
    # position (v4 + nat + v6): registered-but-still-blocked must fail
    # loudly here, not on the client's next page load.
    if portal_armed; then
        _ri=$(portal_state_field iface 2>/dev/null)
        if ! portal_ensure_exempt "$_r_mac"; then
            portal_log "registered $_r_mac in the record but its gate exemption could not be verified; device may still be blocked"
            printf 'portal.sh: registration recorded for %s but the gate exemption could not be verified; the device may still be blocked\n' "$_r_mac" >&2
            return 1
        fi
        portal_log "registered $_r_mac on $_ri (exemption verified before DROP/REDIRECT)"
    else
        portal_log "recorded $_r_mac; the gate is not armed, it applies on the next arm"
    fi
    printf '%s\n' "$_r_cookie"
    return 0
}

# Delete is not revoke: the row goes entirely, so the next visit is a first
# registration again. That is the retest path GEKA asked for in the WebUI.
portal_delete() {
    _d_mac=$(portal_lower "${1:-}")
    scgkeg_valid_mac "$_d_mac" || { printf 'portal.sh: invalid MAC: %s\n' "${1:-}" >&2; return 2; }
    if [ -f "$CLIENTS_FILE" ]; then
        _rows=$("$SCGKEG_AWK" -F'|' -v m="$_d_mac" 'tolower($1) != m' "$CLIENTS_FILE" 2>/dev/null)
        scgkeg_atomic_write "$CLIENTS_FILE" "$_rows" || return 1
    fi
    if portal_armed && ! portal_ensure_not_exempt "$_d_mac"; then
        portal_log "deleted registration $_d_mac from the record but its gate exemption could not be removed and verified"
        printf 'portal.sh: registration deleted for %s but its gate exemption may still be in the kernel\n' "$_d_mac" >&2
        return 1
    fi
    portal_log "deleted registration $_d_mac"
    printf 'deleted %s\n' "$_d_mac"
    return 0
}

portal_unregister() {
    _u_mac=$(portal_lower "${1:-}")
    scgkeg_valid_mac "$_u_mac" || { printf 'portal.sh: invalid MAC: %s\n' "${1:-}" >&2; return 2; }
    [ -f "$CLIENTS_FILE" ] || return 0
    _rows=$("$SCGKEG_AWK" -F'|' -v m="$_u_mac" '
        BEGIN { OFS = "|" }
        tolower($1) == m { $1 = m; $5 = "revoked"; print; next }
        { print }' "$CLIENTS_FILE" 2>/dev/null)
    scgkeg_atomic_write "$CLIENTS_FILE" "$_rows" || return 1
    if portal_armed && ! portal_ensure_not_exempt "$_u_mac"; then
        portal_log "revoked $_u_mac in the record but its gate exemption could not be removed and verified"
        printf 'portal.sh: revoked %s but its gate exemption may still be in the kernel\n' "$_u_mac" >&2
        return 1
    fi
    portal_log "revoked $_u_mac"
    return 0
}

portal_list() {
    [ -f "$CLIENTS_FILE" ] || return 0
    "$SCGKEG_CAT" "$CLIENTS_FILE" 2>/dev/null
}

# portal_pending: devices the neighbour snapshot shows as present whose MAC is
# not in clients.tsv. This is the state that matters when something is wrong:
# a client that is connected, is being held at the gate, and has not pressed
# the button. Rows: mac|ip|neighbour state.
portal_pending() {
    [ -f "$SNAPSHOT_FILE" ] || return 0
    if [ -f "$CLIENTS_FILE" ]; then
        _pn_registered="$CLIENTS_FILE"
    else
        _pn_registered=/dev/null
    fi
    "$SCGKEG_AWK" -F'|' -v now="$(scgkeg_now)" '
        FILENAME == ARGV[1] { if ($5 == "active" && ($7 == "" || $7 == 0 || $7 > now)) registered[tolower($1)] = 1; next }
        {
            mac = tolower($2)
            if (mac == "") next
            if ($3 == "FAILED" || $3 == "INCOMPLETE") next
            if (mac in registered) next
            if (mac in seen) next
            seen[mac] = 1
            print mac "|" $1 "|" $3
        }' "$_pn_registered" "$SNAPSHOT_FILE" 2>/dev/null || true
}

# The same two requests arming makes: the page, then the CGI the button posts
# to. A page that answers with no CGI behind it cannot register anyone, which is
# why arming refuses in that case and why the probe repeats both.
portal_probe_run() {
    _pr_gw=$(portal_state_field gw 2>/dev/null) || _pr_gw=""
    if [ -z "$_pr_gw" ]; then
        _pr_if=$(portal_iface 2>/dev/null) || _pr_if=""
        [ -n "$_pr_if" ] && _pr_gw=$(portal_gateway "$_pr_if" 2>/dev/null)
    fi
    [ -n "$_pr_gw" ] || return 1
    portal_fetch "http://$_pr_gw/" || return 1
    portal_fetch "http://$_pr_gw/cgi-bin/ping" || return 1
    return 0
}

# Records one result and prints the consecutive failure count. The first
# failed probe already acts (gate removed before any restart); the count
# only feeds status/diagnose.
portal_probe_record() {
    _prc=0
    if [ -f "$PROBE_FILE" ]; then
        _prc=$(scgkeg_trim "$("$SCGKEG_CAT" "$PROBE_FILE" 2>/dev/null)")
    fi
    case "$_prc" in '' | *[!0-9]*) _prc=0 ;; esac
    if [ "$1" = "ok" ]; then
        _prc=0
    else
        _prc=$((_prc + 1))
    fi
    printf '%s\n' "$_prc" > "$PROBE_FILE" 2>/dev/null || true
    printf '%s\n' "$_prc"
}

portal_probe_word() {
    _pw=0
    if [ -f "$PROBE_FILE" ]; then
        _pw=$(scgkeg_trim "$("$SCGKEG_CAT" "$PROBE_FILE" 2>/dev/null)")
    fi
    case "$_pw" in '' | *[!0-9]*) _pw=0 ;; esac
    if [ "$_pw" -gt 0 ]; then printf 'failing\n'; else printf 'ok\n'; fi
}

# After two failed restarts the tick stops hammering. A log line that says the
# gate stays off "until the next hotspot cycle" while the tick retries every 30
# seconds describes something the code does not do, so the pause is real, it is
# timed, and the line says how long it is.
portal_retry_paused() {
    [ -f "$RETRY_FILE" ] || return 1
    _rp_at=$(scgkeg_trim "$("$SCGKEG_CAT" "$RETRY_FILE" 2>/dev/null)")
    case "$_rp_at" in '' | *[!0-9]*) return 1 ;; esac
    _rp_now=$(scgkeg_now) || _rp_now=0
    case "$_rp_now" in '' | *[!0-9]*) return 1 ;; esac
    [ "$_rp_now" -lt "$_rp_at" ]
}

portal_retry_pause() {
    _rpp_now=$(scgkeg_now) || _rpp_now=0
    case "$_rpp_now" in '' | *[!0-9]*) _rpp_now=0 ;; esac
    printf '%s\n' "$((_rpp_now + RETRY_PAUSE))" > "$RETRY_FILE" 2>/dev/null || true
    portal_log "two failed restarts; the gate stays off and the next restart attempt is $((RETRY_PAUSE / 60)) minute(s) away"
}

portal_retry_clear() {
    "$SCGKEG_RM" -f "$RETRY_FILE" 2>/dev/null || true
}

# Status is kernel + probe truth, not the state file's opinion:
# state=armed only while the gate rules are actually present; a recorded
# armed gate whose rules vanished (netd flush, hotspot restart) reports
# state=degraded rules=absent/partial, and a blocking leftover with no
# armed record reports degraded blocking=yes. server=alive only when the
# pid identity verifies AND a live local probe answers right now
# (probe_scope=local: it proves localhost, not the client path).
portal_status() {
    IPT=$(portal_iptables_resolve) || IPT=""
    _st_recorded=$(portal_state_field state 2>/dev/null) || _st_recorded="down"
    [ -n "$_st_recorded" ] || _st_recorded="down"
    _si=$(portal_state_field iface 2>/dev/null) || _si=""
    _sg=$(portal_state_field gw 2>/dev/null) || _sg=""
    _st_rules=$(portal_gate_rules_state)
    _st_blocking=$(portal_blocking)
    _st="$_st_recorded"
    if [ "$_st_recorded" = armed ] && [ "$_st_rules" != present ]; then
        _st=degraded
    elif [ "$_st_blocking" = yes ] && [ "$_st_recorded" != armed ]; then
        _st=degraded
    elif [ "$_st_blocking" = yes ] && [ "$_st_rules" != present ]; then
        _st=degraded
    fi
    _st_pid=$(portal_server_pid_state)
    _sprobe=off
    _srv=off
    if [ "$_st_recorded" != down ] || [ "$_st_pid" = verified ] || [ "$_st_blocking" = yes ]; then
        if portal_probe_run; then
            _sprobe=ok
        else
            _sprobe=failing
        fi
        if [ "$_st_pid" = verified ] && [ "$_sprobe" = ok ]; then
            _srv=alive
        elif [ "$_st_pid" = verified ]; then
            _srv=unanswering
        elif [ "$_sprobe" = ok ]; then
            _srv=unverified
        else
            _srv=dead
        fi
    fi
    _sv6=$(portal_v6_state)
    _st_receipt=$(portal_receipt_fresh_mac) || _st_receipt=none
    case "$_st_blocking" in
        yes) _st_dns=blocked ;;
        no) _st_dns=open ;;
        *) _st_dns=unknown ;;
    esac
    printf 'state=%s iface=%s gateway=%s clients=%s server=%s enabled=%s enforce=%s v6=%s probe=%s receipt=%s trial=%s method=%s reply=%s recorded_state=%s rules=%s blocking=%s pid=%s watchdog=%s removal=%s gate_method=all-http-redirect trial_method=%s private_dns=%s probe_scope=local receipt_state=%s\n' \
        "$_st" "${_si:-none}" "${_sg:-none}" "$(portal_client_count)" "$_srv" \
        "$(portal_enabled && printf yes || printf no)" \
        "$(portal_enforce_enabled && printf yes || printf no)" "$_sv6" "$_sprobe" "$_st_receipt" \
        "$( [ -f "$TRIAL_FILE" ] && printf yes || printf no )" "$(portal_trial_method)" "$(portal_reply_style)" \
        "$_st_recorded" "$_st_rules" "$_st_blocking" "$_st_pid" "$(portal_watchdog_word)" \
        "$(portal_removal_word)" "$(portal_trial_method)" "$_st_dns" "$(portal_receipt_state)"
}

# One reconcile cycle. The fail-open order is the whole point: if the
# server is gone the gate comes down (verified) before anything is
# retried, so a dead portal can never mean a closed hotspot. Callable by
# the supervisor (tick), the watchdog, a foreground service, boot, or an
# app timer -- fail-open does not depend on any single one of them.
portal_note_failure() {
    _nf=$(portal_state_field fails 2>/dev/null)
    case "$_nf" in
        '' | *[!0-9]*) _nf=0 ;;
    esac
    _nf=$((_nf + 1))
    portal_write_state degraded "$(portal_iface 2>/dev/null)" "" "$_nf"
    printf '%s\n' "$_nf"
}

portal_reconcile() {
    IPT=$(portal_iptables_resolve) || IPT=""
    # Trial expiry first, in every state: an expired trial's rules come
    # out even when the portal was disabled underneath it.
    _rc_trial=0
    portal_trial_expire_check || _rc_trial=1
    if ! portal_enabled; then
        if [ -f "$STATE_FILE" ] || [ -f "$PID_FILE" ] || [ "$(portal_blocking)" = yes ]; then
            portal_log "portal is disabled in settings.conf; taking the gate down"
            portal_down keep-watchdog || return 1
        else
            portal_sweep >/dev/null 2>&1
            [ $? -eq 2 ] && return 1
        fi
        return "$_rc_trial"
    fi
    if [ "$(portal_state_field state)" = preview ]; then
        if portal_enforce_enabled; then
            # The user switched blocking on while preview was serving:
            # take preview down and arm the gate through the same
            # health-checked path (no rules unless the server proves
            # alive first). Failure leaves the net open (fail-open).
            portal_log "portal_enforce is on; leaving preview to arm the gate"
            portal_down keep-watchdog || return 1
            portal_supervised_arm && return 0
            _fails=$(portal_note_failure)
            if [ "$_fails" -ge 2 ]; then
                portal_retry_pause
            fi
            portal_watchdog_start || true
            return 1
        fi
        portal_preview_tick
        return $?
    fi
    if portal_armed && ! portal_enforce_enabled; then
        # Blocking was switched off (or an old full-gate record was
        # inherited across an update): never keep a gate the user
        # did not ask for. Back to preview, net open.
        portal_down keep-watchdog || return 1
        portal_supervised_arm
        return $?
    fi
    if portal_armed; then
        _t_if=$(portal_state_field iface 2>/dev/null) || _t_if=""
        _t_now=$(portal_iface 2>/dev/null) || _t_now=""
        if [ -z "$_t_now" ] || { [ -n "$_t_if" ] && [ "$_t_if" != "$_t_now" ]; }; then
            portal_log "the hotspot interface is gone or changed; taking the gate down"
            portal_down keep-watchdog || return 1
            return 0
        fi
        _t_gw=$(portal_state_field gw 2>/dev/null) || _t_gw=""
        _t_gw_now=$(portal_gateway "$_t_now" 2>/dev/null) || _t_gw_now=""
        if [ -n "$_t_gw" ] && [ -n "$_t_gw_now" ] && [ "$_t_gw" != "$_t_gw_now" ]; then
            portal_log "the hotspot gateway address changed from $_t_gw to $_t_gw_now; re-arming on the new address"
            portal_down keep-watchdog || return 1
            portal_supervised_arm && return 0
            portal_watchdog_start || true
            return 1
        fi
        # Kernel truth: a recorded armed gate whose rules vanished or
        # went partial (netd flush, hotspot restart) is not armed.
        # Remove the remains (verified) and re-arm health-checked, or
        # report degraded honestly -- never keep claiming blocked.
        _t_rules=$(portal_gate_rules_state)
        _t_v6=$(portal_v6_state)
        if [ "$_t_rules" != present ] || [ "$_t_v6" = missing ] || [ "$_t_v6" = partial ]; then
            portal_log "gate rules are $_t_rules (v6=$_t_v6) while recorded armed; removing remains and re-arming"
            portal_down keep-watchdog || return 1
            if portal_retry_paused; then
                portal_note_failure >/dev/null
                portal_watchdog_start || true
                return 1
            fi
            portal_supervised_arm && return 0
            _fails=$(portal_note_failure)
            if [ "$_fails" -ge 2 ]; then
                portal_retry_pause
            fi
            portal_watchdog_start || true
            return 1
        fi
        if ! portal_server_pid >/dev/null 2>&1; then
            portal_log "server is gone or its pid record is stale; removing the gate first, then retrying"
            portal_down keep-watchdog || return 1
            _fails=$(portal_note_failure)
            if [ "$_fails" -ge 2 ]; then
                portal_retry_pause
                portal_watchdog_start || true
                return 1
            fi
            portal_supervised_arm && return 0
            portal_watchdog_start || true
            return 1
        fi
        # A live PID cannot keep a blackout in place. Every reconcile
        # probes; on the first failed HTTP check remove the gate
        # (verified), then prove a fresh start before arming.
        if portal_probe_run; then
            portal_probe_record ok >/dev/null
        else
            portal_probe_record fail >/dev/null
            portal_log "page health check failed; removing the gate before any restart"
            portal_down keep-watchdog || return 1
            _fails=$(portal_note_failure)
            if [ "$_fails" -ge 2 ]; then
                portal_retry_pause
                portal_watchdog_start || true
                return 1
            fi
            portal_arm && return 0
            portal_watchdog_start || true
            return 1
        fi
        # Registration expiry takes effect while armed, not at next arm.
        _rc_sync=0
        portal_sync_registrations || _rc_sync=1
        portal_watchdog_start || true
        return "$_rc_sync"
    fi
    # down / degraded: sweep leftovers (verified), then converge.
    if [ "$(portal_blocking)" = yes ]; then
        portal_log "blocking gate leftover with no armed record; removing it before converging"
        portal_down keep-watchdog || return 1
    else
        portal_sweep >/dev/null 2>&1
        [ $? -eq 2 ] && return 1
    fi
    portal_iface >/dev/null 2>&1 || return 0
    # The pause after two failed restarts is real: reconcile does not arm
    # again until it ends, so the log line and the behaviour agree.
    if portal_retry_paused; then
        portal_enforce_enabled && { portal_watchdog_start || true; }
        return 1
    fi
    portal_supervised_arm && return 0
    _fails=$(portal_note_failure)
    if [ "$_fails" -ge 2 ]; then
        portal_retry_pause
    fi
    portal_enforce_enabled && { portal_watchdog_start || true; }
    return 1
}

# Supervisor spelling of the same cycle.
portal_tick() {
    portal_reconcile
}

# Health-only fail-open check (audit H5 integration): the foreground
# service, boot path and app timer call this so a dead page server can
# never leave guests blocked just because the supervisor is stopped.
# It expires a stale one-device trial and removes an armed gate whose
# interface, gateway, kernel rules, server identity or live probe is
# unhealthy -- removal verified by portal_down. It NEVER arms the
# gate or preview and never re-arms after removing: arming stays with
# the supervisor tick/reconcile or an explicit user switch, so this
# path cannot block anyone behind a stopped supervisor. Exit 0 means
# "healthy, or gate verifiably removed, or nothing to do"; exit 1
# means removal could not be verified (removal=failed) and the caller
# must keep retrying / surface it.
portal_health_tick() {
    IPT=$(portal_iptables_resolve) || IPT=""
    _ht_trial=0
    portal_trial_expire_check || _ht_trial=1
    if ! portal_enabled; then
        if [ -f "$STATE_FILE" ] || [ -f "$PID_FILE" ] || [ "$(portal_blocking)" = yes ]; then
            portal_log "health-tick: portal disabled in settings; taking the gate down (no re-arm)"
            if portal_down keep-watchdog; then
                printf 'health-tick=gate-removed portal=disabled removal=verified\n'
                return "$_ht_trial"
            fi
            printf 'health-tick=removal-failed portal=disabled removal=failed\n'
            return 1
        fi
        portal_sweep >/dev/null 2>&1
        if [ $? -eq 2 ]; then
            printf 'health-tick=removal-failed removal=failed\n'
            return 1
        fi
        printf 'health-tick=ok portal=disabled\n'
        return "$_ht_trial"
    fi
    if [ "$(portal_state_field state)" = preview ]; then
        # Preview has no gate; preview_tick only verifies the page
        # path and takes preview down if it stopped answering. It
        # installs nothing.
        if portal_preview_tick; then
            printf 'health-tick=ok state=preview\n'
            return "$_ht_trial"
        fi
        if [ "$(portal_blocking)" = yes ]; then
            printf 'health-tick=removal-failed state=preview removal=failed\n'
            return 1
        fi
        printf 'health-tick=preview-down state=down\n'
        return "$_ht_trial"
    fi
    if portal_armed; then
        _ht_why=""
        if ! portal_enforce_enabled; then
            _ht_why="enforce-off"
        else
            _ht_if=$(portal_state_field iface 2>/dev/null) || _ht_if=""
            _ht_now=$(portal_iface 2>/dev/null) || _ht_now=""
            _ht_gw=$(portal_state_field gw 2>/dev/null) || _ht_gw=""
            _ht_gw_now=""
            [ -n "$_ht_now" ] && _ht_gw_now=$(portal_gateway "$_ht_now" 2>/dev/null)
            _ht_rules=$(portal_gate_rules_state)
            _ht_v6=$(portal_v6_state)
            if [ -z "$_ht_now" ] || { [ -n "$_ht_if" ] && [ "$_ht_if" != "$_ht_now" ]; }; then
                _ht_why="interface-gone-or-changed"
            elif [ -n "$_ht_gw" ] && [ -n "$_ht_gw_now" ] && [ "$_ht_gw" != "$_ht_gw_now" ]; then
                _ht_why="gateway-changed"
            elif [ "$_ht_rules" != present ] || [ "$_ht_v6" = missing ] || [ "$_ht_v6" = partial ]; then
                _ht_why="rules-$_ht_rules-v6-$_ht_v6"
            elif ! portal_server_pid >/dev/null 2>&1; then
                _ht_why="server-dead-or-stale-pid"
            elif ! portal_probe_run; then
                portal_probe_record fail >/dev/null
                _ht_why="probe-failed"
            fi
        fi
        if [ -n "$_ht_why" ]; then
            portal_log "health-tick: armed gate unhealthy ($_ht_why); removing it fail-open, not re-arming"
            if portal_down keep-watchdog; then
                printf 'health-tick=gate-removed reason=%s removal=verified\n' "$_ht_why"
                return "$_ht_trial"
            fi
            printf 'health-tick=removal-failed reason=%s removal=failed\n' "$_ht_why"
            return 1
        fi
        portal_probe_record ok >/dev/null
        _ht_sync=0
        portal_sync_registrations || _ht_sync=1
        portal_watchdog_start || true
        printf 'health-tick=ok state=armed rules=present blocking=yes watchdog=%s registration_sync=%s\n' \
            "$(portal_watchdog_word)" "$([ "$_ht_sync" -eq 0 ] && printf ok || printf failed)"
        [ "$_ht_trial" -eq 0 ] && return "$_ht_sync"
        return 1
    fi
    # down / degraded: a blocking leftover with no armed record is
    # removed (verified); nothing is armed here.
    if [ "$(portal_blocking)" = yes ]; then
        portal_log "health-tick: blocking leftover with no armed record; removing it, not re-arming"
        if portal_down keep-watchdog; then
            printf 'health-tick=gate-removed reason=leftover removal=verified\n'
            return "$_ht_trial"
        fi
        printf 'health-tick=removal-failed reason=leftover removal=failed\n'
        return 1
    fi
    portal_sweep >/dev/null 2>&1
    if [ $? -eq 2 ]; then
        printf 'health-tick=removal-failed removal=failed\n'
        return 1
    fi
    printf 'health-tick=ok state=%s\n' "$(portal_state_field state 2>/dev/null || printf down)"
    return "$_ht_trial"
}

# Numeric counters report packets/bytes without DNS, and do not change rules
# or reset counters. A nonzero match is packet evidence, not proof of HTML.
portal_diagnose() {
    portal_status
    _pdiag_iface=$(portal_state_field iface 2>/dev/null)
    [ -n "$_pdiag_iface" ] || _pdiag_iface=$(portal_iface 2>/dev/null)
    if scgkeg_valid_iface "$_pdiag_iface"; then
        printf '\n-- hotspot neighbours on %s --\n' "$_pdiag_iface"
        "$SCGKEG_IP" neigh show dev "$_pdiag_iface"
    fi
    _pdiag_ipt=$(portal_iptables_resolve) || _pdiag_ipt=""
    if [ -z "$_pdiag_ipt" ]; then
        printf '\n(iptables unavailable)\n'
        return 0
    fi
    printf '\n-- IPv4 NAT PREROUTING: hotspot jump and prior rules --\n'
    # shellcheck disable=SC2086
    $_pdiag_ipt -w 5 -t nat -L PREROUTING -vnx --line-numbers
    printf '\n-- IPv4 portal NAT: REDIRECT matches --\n'
    # shellcheck disable=SC2086
    $_pdiag_ipt -w 5 -t nat -L "$NAT_CHAIN" -vnx --line-numbers
    printf '\n-- IPv4 INPUT: locally delivered packets after NAT --\n'
    # shellcheck disable=SC2086
    $_pdiag_ipt -w 5 -L INPUT -vnx --line-numbers
    printf '\n-- IPv4 FORWARD: traffic that was not delivered locally --\n'
    # shellcheck disable=SC2086
    $_pdiag_ipt -w 5 -L FORWARD -vnx --line-numbers
    printf '\n-- IPv4 portal filter: admitted and blocked traffic --\n'
    # shellcheck disable=SC2086
    $_pdiag_ipt -w 5 -L "$CHAIN" -vnx --line-numbers
    _pdiag_ip6=$(portal_ip6tables_resolve) || _pdiag_ip6=""
    if [ -n "$_pdiag_ip6" ]; then
        printf '\n-- IPv6 portal filter: admitted and blocked traffic --\n'
        # shellcheck disable=SC2086
        $_pdiag_ip6 -w 5 -L "$CHAIN6" -vnx --line-numbers
    fi
    printf '\n-- TCP port 80 sockets (local, remote, state; hex) --\n'
    if [ -r /proc/net/tcp ]; then
        "$SCGKEG_AWK" 'NR > 1 && $2 ~ /:0050$/ { print $2, $3, $4 }' /proc/net/tcp
    else
        printf '(socket table unavailable)\n'
    fi
    printf '\n-- requests observed by portal CGI (client IP only) --\n'
    for _pdiag_log in "$SCGKEG_LOG_FILE" "$SCGKEG_LOG_DIR/service.log"; do
        [ -f "$_pdiag_log" ] || continue
        "$SCGKEG_GREP" -E 'portal: (request reached CGI|page reached from client)' "$_pdiag_log" | "$SCGKEG_TAIL" -n 20
        [ "$SCGKEG_LOG_FILE" != "$SCGKEG_LOG_DIR/service.log" ] || break
    done
    printf 'No CGI entry is not proof that the socket never received a connection.\n'
}

portal_supervised_arm() {
    # Preview (page by link/QR only, net open) unless the user has
    # explicitly switched portal_enforce on. portal_arm itself is
    # the health gate: server resolved, started and fetched twice
    # before any rule is installed, read back after.
    if portal_enforce_enabled; then portal_arm; else portal_arm preview; fi
}

# enforce-set 0|1: the switch behind "internet for unregistered".
# Turning blocking ON applies immediately through portal_arm; if
# arming fails the setting is rolled back to 0 and the failing step
# is named, so the switch never claims blocked while the net is
# open. Turning it OFF removes the gate first, then re-serves the
# page in preview. No rules are ever installed before the server
# health check inside portal_arm passes (fail-open).
portal_enforce_set() {
    case "${1:-}" in
        0 | 1) ;;
        *)
            printf 'portal.sh: enforce-set needs 0 (open) or 1 (blocked until registered)\n' >&2
            return 2
            ;;
    esac
    if [ "$1" = 1 ]; then
        if ! portal_enabled; then
            printf 'portal.sh: enforce refused: the portal is switched off; enable the portal first\n' >&2
            return 1
        fi
        if portal_armed; then
            # Already recorded armed is not proof: health-check the
            # server (identity + live probe) and the kernel rules
            # before claiming blocked. Unhealthy -> verified down and
            # a fresh health-checked arm below.
            IPT=$(portal_iptables_resolve) || IPT=""
            if [ "$(portal_gate_rules_state)" = present ] &&
               portal_server_pid >/dev/null 2>&1 && portal_probe_run; then
                scgkeg_set_config "$SETTINGS" portal_enforce 1 || return 1
                _pes_sync=ok
                portal_sync_registrations || _pes_sync=failed
                portal_watchdog_start || true
                printf 'portal_enforce=1 state=armed gate_method=all-http-redirect v6=%s private_dns=blocked watchdog=%s registration_sync=%s\n' "$(portal_v6_state)" "$(portal_watchdog_word)" "$_pes_sync"
                return 0
            fi
            portal_log "enforce-set 1 while recorded armed but unhealthy (rules=$(portal_gate_rules_state)); re-arming health-checked"
        fi
        scgkeg_set_config "$SETTINGS" portal_enforce 1 || return 1
        if ! portal_down keep-watchdog; then
            scgkeg_set_config "$SETTINGS" portal_enforce 0 || true
            printf 'portal.sh: enforce refused: existing rules could not be removed and verified (removal=failed)\n' >&2
            return 1
        fi
        if portal_arm; then
            printf 'portal_enforce=1 state=armed gate_method=all-http-redirect v6=%s private_dns=blocked watchdog=%s\n' "$(portal_v6_state)" "$(portal_watchdog_word)"
            return 0
        fi
        scgkeg_set_config "$SETTINGS" portal_enforce 0 || true
        _pes_why=$("$SCGKEG_CAT" "$ERROR_FILE" 2>/dev/null)
        printf 'portal.sh: enforce refused: the gate could not arm safely (%s); internet stays open for everyone\n' "${_pes_why:-unknown step}" >&2
        portal_log "enforce-set 1 refused and rolled back to open: ${_pes_why:-unknown step}"
        # Best effort: bring the page back in preview so the link/QR
        # keep working after the refusal.
        portal_arm preview >/dev/null 2>&1 || true
        return 1
    fi
    # Turning blocking off: the gate comes out (verified) first; only
    # then is the setting written. If removal cannot be verified the
    # setting stays 1 -- the truth is still blocked, removal=failed.
    if portal_armed || [ "$(portal_blocking)" = yes ]; then
        if ! portal_down; then
            printf 'portal.sh: enforce-set 0 failed: gate removal could not be verified; blocking may still be on (removal=failed)\n' >&2
            return 1
        fi
    fi
    scgkeg_set_config "$SETTINGS" portal_enforce 0 || return 1
    if portal_enabled; then
        portal_arm preview >/dev/null 2>&1 || true
    fi
    printf 'portal_enforce=0 state=%s private_dns=open\n' "$(portal_state_field state 2>/dev/null || printf down)"
    return 0
}

# ensure = reconcile: health-checked convergence, not a state-file nod.
portal_ensure() {
    portal_reconcile
}

# --- main -------------------------------------------------------------------

if [ -z "${SCGKEG_NO_MAIN:-}" ]; then
    scgkeg_init_state || { printf 'portal.sh: cannot create the state directory\n' >&2; exit 1; }
    IPT=""
    case "${1:-}" in
        arm) shift; portal_arm "${1:-}" ;;
        down) shift; portal_down ;;
        ensure | reconcile | health) shift; portal_reconcile ;;
        health-tick) shift; portal_health_tick ;;
        tick) shift; portal_tick ;;
        watchdog-loop) portal_watchdog_loop ;;
        register) shift; portal_register "${1:-}" "${2:-}" "${3:-}" ;;
        unregister) shift; portal_unregister "${1:-}" ;;
        delete) shift; portal_delete "${1:-}" ;;
        whoami) shift; portal_whoami "${1:-}" "${2:-}" ;;
        list) shift; portal_list ;;
        status) shift; portal_status ;;
        diagnose) shift; portal_diagnose ;;
        preview-mode) portal_state_field state ;;
        resolve) shift; portal_httpd_resolve ;;
        sweep) shift; IPT=$(portal_iptables_resolve) || IPT=""; portal_sweep ;;
        mac-for-ip) shift; scgkeg_mac_for_ip "${1:-}" ;;
        client-request) shift; portal_client_receipt "${1:-}" "${2:-}" ;;
        trial) shift; portal_trial "${1:-}" "${2:-}" ;;
        method) portal_trial_method ;;
        enforce-set)
            shift
            portal_enforce_set "${1:-}"
            ;;
        method-set)
            shift
            if portal_armed; then
                printf 'portal.sh: method-set refused while blocking is on; set internet for unregistered to open first\n' >&2
                exit 1
            fi
            if portal_trial_method_valid "${1:-}"; then
                scgkeg_set_config "$SETTINGS" portal_method "$1" || exit 1
                printf 'portal_method=%s\n' "$1"
            else
                printf 'portal.sh: unknown interception method: %s (valid: redirect dnat-gateway dnat-loopback redirect-altport redirect-all probe probe-ips all-http-redirect)\n' "${1:-}" >&2
                exit 2
            fi
            ;;
        reply) portal_reply_style ;;
        reply-set)
            shift
            if portal_armed; then
                printf 'portal.sh: reply-set refused while blocking is on; set internet for unregistered to open first\n' >&2
                exit 1
            fi
            if portal_reply_valid "${1:-}"; then
                scgkeg_set_config "$SETTINGS" portal_reply "$1" || exit 1
                printf 'portal_reply=%s\n' "$1"
            else
                printf 'portal.sh: unknown probe reply style: %s (valid: 200 302)\n' "${1:-}" >&2
                exit 2
            fi
            ;;
        trial-report) portal_trial_report ;;
        trial-evidence) portal_trial_evidence_show ;;
        trial-stop)
            IPT=$(portal_iptables_resolve) || IPT=""
            portal_trial_clear
            _ts_rc=$?
            portal_armed || portal_watchdog_stop
            exit "$_ts_rc"
            ;;
        pending) shift; portal_pending ;;
        enable)
            shift
            scgkeg_set_config "$SETTINGS" portal 1 || exit 1
            printf 'portal=1\n'
            # Converge now (preview, or gate when enforce is on) rather
            # than depending on a supervisor cycle that may not exist.
            # No hotspot yet is not an error: reconcile at boot/app tick.
            if portal_iface >/dev/null 2>&1; then
                portal_reconcile
            fi
            ;;
        disable)
            shift
            scgkeg_set_config "$SETTINGS" portal 0 || exit 1
            if ! portal_down; then
                printf 'portal.sh: portal disabled in settings but gate removal could not be verified; it may still block (removal=failed, reconcile keeps retrying)\n' >&2
                exit 1
            fi
            scgkeg_set_config "$SETTINGS" portal_enforce 0 || exit 1
            printf 'portal=0 portal_enforce=0\n'
            ;;
        '' | -h | --help | help) usage ;;
        *) usage >&2; exit 2 ;;
    esac
fi
