#!/system/bin/sh
# SCGKEG app — upload-limit method trials (app-side script, v0.3.15)
# Author: GEKA (@GEKA_EP)
#
# Why this exists: on some phones hotspot upload traffic bypasses the
# kernel shaper (hardware tethering offload / IPA, then BPF tethering
# offload), so an upload limit can be installed and still not hold.
# These are one-at-a-time, time-boxed trials the user runs on their
# own device to find which method their phone honours.
#
# Recovery contract (v0.3.15, after the v0.3.14 audit H1-H4/M5-M10/L18):
#   - A durable INTENT record (method, token, interfaces, previous
#     tether_offload_disabled value, previous upstream root qdisc,
#     counter baselines, wall-clock AND uptime deadlines, boot id)
#     plus a separate hardware-setting leftover record are persisted
#     in the DATA dir BEFORE any mutation. Kill -9 / timeout / reboot
#     therefore always leave a record a later `reconcile` can act on.
#   - Arming failures (and INT/TERM/HUP during arming) roll back and
#     verify the rollback; a refusal says exactly what changed and
#     whether it was put back. Nothing is "changed silently".
#   - The watchdog pid is saved in the state and verified alive
#     (pid + cmdline token) before success is printed; if it cannot
#     be verified the trial is rolled back instead of claimed armed.
#   - `reconcile` is the supervisor/boot/app recovery entrypoint:
#     expired trial, stale intent, dead watchdog, restore-failed
#     state, post-reboot leftover and orphaned hardware-setting
#     leftover are all restored (verified) or reported incomplete.
#     `status`/`counters` run a bounded reconcile first, so every
#     app refresh is also a recovery point. The supervisor should
#     still call `reconcile` once per cycle and at boot.
#   - Restore is VERIFIED by read-back (hardware setting value,
#     HTB/classes gone and previous root qdisc kind back, every
#     deleted tethering BPF filter present again). State is cleared
#     only when every part verifies; otherwise phase=restore_failed,
#     exit is non-zero and the output names the failing part. There
#     is no success line for an unverified restore.
#   - Trial-bpf deletes ONLY filters identifiable as the system
#     tethering program (name/path contains "tether"); other BPF
#     filters are never touched. Partial deletion is rolled back;
#     if rollback cannot re-add a filter the refusal says a hotspot
#     restart is needed and the state stays for reconcile to verify
#     after that restart.
#   - Proof counters use baselines taken BEFORE arming. Pass-through
#     is only a number with >=1 MiB of client upload and <=110%;
#     above that it is reported invalid (phone/other traffic in the
#     numerator), never as proof. Method 2 has its own police-counter
#     proof; it never borrows method 1's pass-through claim.
#   - One lock serialises arm/stop/watchdog/reconcile; expiry is
#     wall-clock OR uptime, whichever comes first (a clock change
#     cannot extend a trial past its uptime deadline).
#
# Methods:
#   trial-hw RATE_KBIT [SECONDS]
#       Hardware acceleration off (Settings.Global
#       tether_offload_disabled=1, previous value saved) + an HTB
#       root qdisc on the UPSTREAM interface egress. Global limit
#       only: after NAT the client identity is gone on IPv4, and the
#       phone's own upstream traffic shares the class, so run the
#       proof upload with the phone itself idle. Refuses when the
#       previous upstream root qdisc kind cannot be restored.
#   trial-bpf [SECONDS]
#       Hardware acceleration off + remove the system's BPF
#       tethering-offload tc ingress filter(s) from the hotspot
#       interface, so packets fall back to the normal kernel path
#       where the existing per-device ingress police limits apply.
#       On some ROMs clients may lose internet until stop / hotspot
#       restart; the watchdog bounds that to the trial length.
#   probe / probe-ebpf / probe-ownap   read-only discovery.
#   status / counters / stop / reconcile
#
# Safety: one trial at a time; a foreign HTB root qdisc on the
# upstream is never replaced or deleted; nothing here touches
# iptables, the portal, or the module's state.

STATE_DIR="${SCGKEG_STATE_DIR:-/data/adb/scgkeg-app/state}"
RUN_DIR="${SCGKEG_RUN_DIR:-$STATE_DIR/run}"
DATA_DIR="${SCGKEG_DATA_DIR:-$STATE_DIR/data}"
# Durable trial state lives in DATA (survives reboot / run-dir
# cleanup); the v0.3.14 location in RUN is adopted on sight.
TRIAL_STATE="$DATA_DIR/upload_trial.state"
LEGACY_STATE="$RUN_DIR/upload_trial.state"
LEFTOVER_STATE="$DATA_DIR/upload_hw_leftover.state"
SAVED_FILTERS="$DATA_DIR/upload_trial.filters"
DELETED_FILTERS="$DATA_DIR/upload_trial.deleted"
EVIDENCE="$DATA_DIR/upload_trial.evidence"
HEARTBEAT="$RUN_DIR/upload_watchdog.heartbeat"
LOCK_DIR="$RUN_DIR/upload_trial.lock"
SETTINGS_CMD="${SCGKEG_SETTINGS:-/system/bin/settings}"
SH_BIN="${SCGKEG_SH:-/system/bin/sh}"
SYS_NET="${SCGKEG_SYS_NET:-/sys/class/net}"
PROC_DIR="${SCGKEG_PROC:-/proc}"
DATE_CMD="${SCGKEG_DATE:-date}"
WATCHDOG_POLL="${SCGKEG_WATCHDOG_POLL:-5}"
LOCK_WAIT="${SCGKEG_LOCK_WAIT:-30}"
HW_KEY=tether_offload_disabled
MIN_PROOF_BYTES=1048576
EVIDENCE_MAX=65536

umask 077
mkdir -p "$RUN_DIR" "$DATA_DIR" 2>/dev/null || true

ARMING=0
LOCK_HELD=0
ROLLBACK_DONE=0

valid_iface() {
    case "${1:-}" in
        '' | *[!A-Za-z0-9_.-]*) return 1 ;;
    esac
    [ "${#1}" -le 15 ]
}

valid_uint() {
    case "${1:-}" in
        '' | *[!0-9]*) return 1 ;;
    esac
    return 0
}

now_wall() {
    _w=$("$DATE_CMD" +%s 2>/dev/null)
    valid_uint "${_w:-}" && printf '%s\n' "$_w"
}

now_uptime() {
    _u=$(awk '{ print int($1) }' "$PROC_DIR/uptime" 2>/dev/null)
    valid_uint "${_u:-}" && printf '%s\n' "$_u"
}

boot_id_now() {
    cat "$PROC_DIR/sys/kernel/random/boot_id" 2>/dev/null | head -n 1
}

tc_bin() {
    if [ -n "${SCGKEG_TC:-}" ]; then printf '%s\n' "$SCGKEG_TC"; return 0; fi
    for _t in /system/bin/tc /system/xbin/tc; do
        [ -x "$_t" ] && { printf '%s\n' "$_t"; return 0; }
    done
    command -v tc 2>/dev/null
}

ip_bin() {
    if [ -n "${SCGKEG_IP:-}" ]; then printf '%s\n' "$SCGKEG_IP"; return 0; fi
    for _i in /system/bin/ip /system/xbin/ip; do
        [ -x "$_i" ] && { printf '%s\n' "$_i"; return 0; }
    done
    command -v ip 2>/dev/null
}

rotate_evidence() {
    [ -f "$EVIDENCE" ] || return 0
    _ev_sz=$(wc -c < "$EVIDENCE" 2>/dev/null | tr -d ' ')
    if valid_uint "${_ev_sz:-}" && [ "$_ev_sz" -gt "$EVIDENCE_MAX" ]; then
        if tail -n 200 "$EVIDENCE" 2>/dev/null | tail -c 32768 > "$EVIDENCE.tmp.$$"; then
            chmod 0600 "$EVIDENCE.tmp.$$" 2>/dev/null || true
            mv "$EVIDENCE.tmp.$$" "$EVIDENCE" 2>/dev/null || rm -f "$EVIDENCE.tmp.$$"
        else
            rm -f "$EVIDENCE.tmp.$$"
        fi
    fi
}

evidence() {
    _ev_msg=$(printf '%s' "$*" | cut -c1-600)
    printf '%s %s\n' "$(now_wall || printf '?')" "$_ev_msg" >> "$EVIDENCE" 2>/dev/null || true
    chmod 0600 "$EVIDENCE" 2>/dev/null || true
    rotate_evidence
}

# --- lock -------------------------------------------------------------------
# mkdir is atomic on every filesystem we care about. The owner file
# carries pid+epoch; a lock whose owner is dead (or whose pid was
# recycled by an unrelated process, or which is older than 300 s)
# is stolen with an evidence line, never silently.

pid_cmdline() { # pid -> cmdline with spaces, empty if unreadable
    [ -r "$PROC_DIR/$1/cmdline" ] || return 0
    tr '\0' ' ' < "$PROC_DIR/$1/cmdline" 2>/dev/null
}

pid_alive() { # pid [must-contain]
    valid_uint "${1:-}" || return 1
    kill -0 "$1" 2>/dev/null || return 1
    if [ -n "${2:-}" ] && [ -r "$PROC_DIR/$1/cmdline" ]; then
        case "$(pid_cmdline "$1")" in
            *"$2"*) : ;;
            *) return 1 ;;
        esac
    fi
    return 0
}

acquire_lock() { # wait_seconds
    _wait=${1:-$LOCK_WAIT}
    valid_uint "$_wait" || _wait=30
    _tried=0
    while :; do
        if mkdir "$LOCK_DIR" 2>/dev/null; then
            printf '%s %s\n' "$$" "$(now_wall || printf 0)" > "$LOCK_DIR/owner" 2>/dev/null
            LOCK_HELD=1
            return 0
        fi
        _owner=$(cat "$LOCK_DIR/owner" 2>/dev/null | head -n 1)
        _opid=$(printf '%s' "$_owner" | awk '{ print $1 }')
        _oepoch=$(printf '%s' "$_owner" | awk '{ print $2 }')
        _now=$(now_wall || printf 0)
        _steal=0
        if ! valid_uint "${_opid:-}"; then
            _steal=1
        elif ! kill -0 "$_opid" 2>/dev/null; then
            _steal=1
        elif ! pid_alive "$_opid" "upload_methods" && \
             valid_uint "${_oepoch:-}" && [ "$_now" -gt 0 ] && \
             [ $(( _now - _oepoch )) -gt 30 ]; then
            # Pid alive but not our script for >30 s: recycled pid.
            _steal=1
        elif valid_uint "${_oepoch:-}" && [ "$_now" -gt 0 ] && \
             [ $(( _now - _oepoch )) -gt 300 ]; then
            _steal=1
        fi
        if [ "$_steal" = "1" ]; then
            if mv "$LOCK_DIR" "$LOCK_DIR.stale.$$" 2>/dev/null; then
                evidence "stole stale upload lock owner=[$_owner]"
                rm -rf "$LOCK_DIR.stale.$$"
                continue
            fi
        fi
        [ "$_tried" -ge "$_wait" ] && return 1
        sleep 1
        _tried=$(( _tried + 1 ))
    done
}

release_lock() {
    [ "$LOCK_HELD" = "1" ] || return 0
    _owner=$(cat "$LOCK_DIR/owner" 2>/dev/null | head -n 1 | awk '{ print $1 }')
    if [ "$_owner" = "$$" ]; then
        rm -f "$LOCK_DIR/owner" 2>/dev/null
        rmdir "$LOCK_DIR" 2>/dev/null || rm -rf "$LOCK_DIR"
    fi
    LOCK_HELD=0
}

# --- durable state ----------------------------------------------------------
# Fixed field set, loaded into S_* globals. write_state is atomic
# (tmp.$$ + mv) and, for intent/leftover records, followed by sync
# so the record survives a power cut as far as sh allows.

S_phase= S_method= S_rate=0 S_token= S_armer_pid= S_watchdog_pid=
S_started_wall= S_deadline_wall= S_started_up= S_deadline_up= S_seconds=
S_down= S_up= S_up_detection= S_hw_prev= S_prev_root= S_prev_kind=
S_prev_handle= S_down_rx0=0 S_up_tx0=0 S_police0=0 S_boot= S_bpf_count=0
S_last_error=

state_get_file() { # file key
    [ -f "$1" ] || return 1
    sed -n "s/^$2=//p" "$1" 2>/dev/null | head -n 1
}

load_state() {
    [ -f "$TRIAL_STATE" ] || return 1
    S_phase=$(state_get_file "$TRIAL_STATE" phase)
    S_method=$(state_get_file "$TRIAL_STATE" method)
    S_rate=$(state_get_file "$TRIAL_STATE" rate_kbit)
    S_token=$(state_get_file "$TRIAL_STATE" token)
    S_armer_pid=$(state_get_file "$TRIAL_STATE" armer_pid)
    S_watchdog_pid=$(state_get_file "$TRIAL_STATE" watchdog_pid)
    S_started_wall=$(state_get_file "$TRIAL_STATE" started_wall)
    [ -n "$S_started_wall" ] || S_started_wall=$(state_get_file "$TRIAL_STATE" started)
    S_deadline_wall=$(state_get_file "$TRIAL_STATE" deadline_wall)
    [ -n "$S_deadline_wall" ] || S_deadline_wall=$(state_get_file "$TRIAL_STATE" deadline)
    S_started_up=$(state_get_file "$TRIAL_STATE" started_uptime)
    S_deadline_up=$(state_get_file "$TRIAL_STATE" deadline_uptime)
    S_seconds=$(state_get_file "$TRIAL_STATE" seconds)
    S_down=$(state_get_file "$TRIAL_STATE" down)
    S_up=$(state_get_file "$TRIAL_STATE" up)
    S_up_detection=$(state_get_file "$TRIAL_STATE" up_detection)
    S_hw_prev=$(state_get_file "$TRIAL_STATE" hw_prev)
    S_prev_root=$(state_get_file "$TRIAL_STATE" prev_root_qdisc)
    S_prev_kind=$(state_get_file "$TRIAL_STATE" prev_root_kind)
    S_prev_handle=$(state_get_file "$TRIAL_STATE" prev_root_handle)
    S_down_rx0=$(state_get_file "$TRIAL_STATE" down_rx0)
    S_up_tx0=$(state_get_file "$TRIAL_STATE" up_tx0)
    S_police0=$(state_get_file "$TRIAL_STATE" police_bytes0)
    S_boot=$(state_get_file "$TRIAL_STATE" boot_id)
    S_bpf_count=$(state_get_file "$TRIAL_STATE" bpf_deleted_count)
    S_last_error=$(state_get_file "$TRIAL_STATE" last_error)
    valid_uint "${S_rate:-}" || S_rate=0
    valid_uint "${S_down_rx0:-}" || S_down_rx0=0
    valid_uint "${S_up_tx0:-}" || S_up_tx0=0
    valid_uint "${S_police0:-}" || S_police0=0
    valid_uint "${S_bpf_count:-}" || S_bpf_count=0
    [ -n "$S_phase" ] || S_phase=armed
    return 0
}

write_state() { # [sync]
    _tmp="$TRIAL_STATE.tmp.$$"
    {
        printf 'version=2\n'
        printf 'phase=%s\n' "$S_phase"
        printf 'method=%s\n' "$S_method"
        printf 'rate_kbit=%s\n' "$S_rate"
        printf 'token=%s\n' "$S_token"
        printf 'armer_pid=%s\n' "$S_armer_pid"
        printf 'watchdog_pid=%s\n' "$S_watchdog_pid"
        printf 'started_wall=%s\n' "$S_started_wall"
        printf 'deadline_wall=%s\n' "$S_deadline_wall"
        printf 'started_uptime=%s\n' "$S_started_up"
        printf 'deadline_uptime=%s\n' "$S_deadline_up"
        printf 'seconds=%s\n' "$S_seconds"
        printf 'down=%s\n' "$S_down"
        printf 'up=%s\n' "$S_up"
        printf 'up_detection=%s\n' "$S_up_detection"
        printf 'hw_prev=%s\n' "$S_hw_prev"
        printf 'prev_root_qdisc=%s\n' "$S_prev_root"
        printf 'prev_root_kind=%s\n' "$S_prev_kind"
        printf 'prev_root_handle=%s\n' "$S_prev_handle"
        printf 'down_rx0=%s\n' "$S_down_rx0"
        printf 'up_tx0=%s\n' "$S_up_tx0"
        printf 'police_bytes0=%s\n' "$S_police0"
        printf 'boot_id=%s\n' "$S_boot"
        printf 'bpf_deleted_count=%s\n' "$S_bpf_count"
        printf 'last_error=%s\n' "$S_last_error"
    } > "$_tmp" 2>/dev/null || { rm -f "$_tmp"; return 1; }
    chmod 0600 "$_tmp" 2>/dev/null || true
    mv "$_tmp" "$TRIAL_STATE" 2>/dev/null || { rm -f "$_tmp"; return 1; }
    [ "${1:-}" = "sync" ] && sync 2>/dev/null
    return 0
}

# The leftover record mirrors the intent fields needed for cleanup,
# so reconcile can still remove our HTB / re-add filters and restore
# the hardware setting even if the trial state file itself is lost.
write_leftover() { # uses S_* globals (token already set)
    _tmp="$LEFTOVER_STATE.tmp.$$"
    {
        printf 'hw_prev=%s\n' "$S_hw_prev"
        printf 'token=%s\n' "$S_token"
        printf 'method=%s\n' "$S_method"
        printf 'rate_kbit=%s\n' "$S_rate"
        printf 'down=%s\n' "$S_down"
        printf 'up=%s\n' "$S_up"
        printf 'prev_root_kind=%s\n' "$S_prev_kind"
        printf 'prev_root_handle=%s\n' "$S_prev_handle"
        printf 'bpf_deleted_count=%s\n' "$S_bpf_count"
        printf 'boot_id=%s\n' "$(boot_id_now)"
        printf 'created_wall=%s\n' "$(now_wall || printf unknown)"
    } > "$_tmp" 2>/dev/null || { rm -f "$_tmp"; return 1; }
    chmod 0600 "$_tmp" 2>/dev/null || true
    mv "$_tmp" "$LEFTOVER_STATE" 2>/dev/null || { rm -f "$_tmp"; return 1; }
    sync 2>/dev/null
    return 0
}

clear_leftover_if_token() { # token
    [ -f "$LEFTOVER_STATE" ] || return 0
    if [ "$(state_get_file "$LEFTOVER_STATE" token)" = "$1" ]; then
        rm -f "$LEFTOVER_STATE"
    fi
}

adopt_legacy_state() {
    if [ ! -f "$TRIAL_STATE" ] && [ -f "$LEGACY_STATE" ]; then
        if cp "$LEGACY_STATE" "$TRIAL_STATE.tmp.$$" 2>/dev/null; then
            chmod 0600 "$TRIAL_STATE.tmp.$$" 2>/dev/null || true
            mv "$TRIAL_STATE.tmp.$$" "$TRIAL_STATE" 2>/dev/null && \
                rm -f "$LEGACY_STATE"
            evidence "adopted legacy v0.3.14 trial state from run dir"
        fi
    fi
}

new_token() {
    _r=$(od -An -N8 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')
    if [ -n "${_r:-}" ]; then
        printf '%s-%s\n' "$_r" "$$"
    else
        printf '%s-%s-%s\n' "$(now_wall || printf 0)" "$$" "$(now_uptime || printf 0)"
    fi
}

# --- hardware-acceleration setting ------------------------------------------

hw_value() {
    [ -x "$SETTINGS_CMD" ] || { printf 'unavailable\n'; return 0; }
    _v=$("$SETTINGS_CMD" get global "$HW_KEY" 2>/dev/null | head -n 1)
    case "${_v:-}" in
        '' | null) printf 'null\n' ;;
        *) printf '%s\n' "$_v" ;;
    esac
}

# Set the setting to an exact value and verify by read-back.
# prev semantics: "null" = key absent (delete), anything else = put.
hw_set_verified() { # value
    case "$1" in
        null)
            "$SETTINGS_CMD" delete global "$HW_KEY" >/dev/null 2>&1 ;;
        *)
            "$SETTINGS_CMD" put global "$HW_KEY" "$1" >/dev/null 2>&1 ;;
    esac
    [ "$(hw_value)" = "$1" ]
}

hw_restore_verified() { # prev -> 0 verified, 1 not
    case "${1:-}" in
        '' | unavailable) return 1 ;;
    esac
    if [ "$(hw_value)" = "$1" ]; then return 0; fi
    hw_set_verified "$1"
}

# --- interfaces -------------------------------------------------------------

down_iface() {
    _d=$(cat "$RUN_DIR/active_iface" 2>/dev/null | head -n 1)
    valid_iface "${_d:-}" || return 1
    [ -d "$SYS_NET/$_d" ] || return 1
    printf '%s\n' "$_d"
}

route_get_dev() { # extra ip-route-get args...
    _ip=$(ip_bin)
    [ -n "${_ip:-}" ] || return 1
    _out=$("$_ip" route get 8.8.8.8 "$@" 2>/dev/null | head -n 1)
    case "$_out" in
        local\ * | broadcast\ * | multicast\ * | '' ) return 1 ;;
    esac
    _dev=$(printf '%s\n' "$_out" | awk \
        '{ for (i = 1; i < NF; i++) if ($i == "dev") { print $(i + 1); exit } }')
    valid_iface "${_dev:-}" || return 1
    printf '%s\n' "$_dev"
}

# Upstream = the device a forwarded client packet would leave by:
# route-get from a real client address (then the hotspot gateway
# address) with iif=hotspot, then plain route-get, then a SINGLE
# default route. Multiple defaults with no route-get answer is
# ambiguous and refused, never guessed (audit M9: shaping mobile
# data while calling it the hotspot upstream).
# Sets UP_IFACE / UP_DETECTION; returns 1 unknown, 2 ambiguous.
detect_upstream() { # down
    _down=$1
    _ip=$(ip_bin)
    UP_IFACE= UP_DETECTION=
    [ -n "${_ip:-}" ] || return 1
    _client=$("$_ip" neigh show dev "$_down" 2>/dev/null | awk \
        '$1 ~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$/ &&
         $0 !~ /FAILED|INCOMPLETE/ { print $1; exit }')
    if [ -n "${_client:-}" ]; then
        _u=$(route_get_dev from "$_client" iif "$_down") && \
            [ "$_u" != "$_down" ] && [ -d "$SYS_NET/$_u" ] && {
                UP_IFACE=$_u; UP_DETECTION=route-get-client; return 0; }
    fi
    _gw=$("$_ip" -4 addr show dev "$_down" 2>/dev/null | awk \
        '$1 == "inet" { split($2, a, "/"); print a[1]; exit }')
    if [ -n "${_gw:-}" ]; then
        _u=$(route_get_dev from "$_gw" iif "$_down") && \
            [ "$_u" != "$_down" ] && [ -d "$SYS_NET/$_u" ] && {
                UP_IFACE=$_u; UP_DETECTION=route-get-gateway; return 0; }
    fi
    _u=$(route_get_dev) && [ "$_u" != "$_down" ] && [ -d "$SYS_NET/$_u" ] && {
        UP_IFACE=$_u; UP_DETECTION=route-get; return 0; }
    _defaults=$("$_ip" route show default 2>/dev/null | awk \
        '$1 == "default" { for (i = 1; i < NF; i++)
            if ($i == "dev") { print $(i + 1); break } }')
    _n=$(printf '%s\n' "$_defaults" | grep -c . )
    if [ "$_n" = "1" ]; then
        _u=$(printf '%s\n' "$_defaults" | head -n 1)
        if valid_iface "${_u:-}" && [ "$_u" != "$_down" ] && [ -d "$SYS_NET/$_u" ]; then
            UP_IFACE=$_u; UP_DETECTION=default-single; return 0
        fi
        return 1
    fi
    [ "$_n" -gt 1 ] && return 2
    return 1
}

iface_bytes() { # iface rx|tx
    _b=$(cat "$SYS_NET/$1/statistics/$2_bytes" 2>/dev/null | head -n 1)
    valid_uint "${_b:-}" && printf '%s\n' "$_b" || printf '0\n'
}

# --- tc helpers -------------------------------------------------------------

root_qdisc_line() { # iface
    _tc=$(tc_bin)
    [ -n "${_tc:-}" ] || return 1
    "$_tc" qdisc show dev "$1" root 2>/dev/null | head -n 1
}

# Parse "qdisc KIND HANDLE: ..." into Q_KIND / Q_HANDLE.
parse_qdisc_line() {
    Q_KIND=none Q_HANDLE=
    [ -n "${1:-}" ] || return 0
    Q_KIND=$(printf '%s\n' "$1" | awk '$1 == "qdisc" { print $2; exit }')
    Q_HANDLE=$(printf '%s\n' "$1" | awk '$1 == "qdisc" { print $3; exit }')
    [ -n "$Q_KIND" ] || Q_KIND=unknown
}

restorable_root_kind() {
    case "$1" in
        none | noqueue | fq | fq_codel | codel | sfq | pfifo_fast | \
        pfifo | bfifo | cake | mq) return 0 ;;
        *) return 1 ;;
    esac
}

rate_to_kbit() { # tc rate token -> kbit integer
    printf '%s\n' "$1" | awk '{
        v = $0; unit = v;
        sub(/^[0-9.]+/, "", unit); sub(/[^0-9.].*$/, "", v);
        if (v == "") exit 1;
        if (unit ~ /^Gbit/) k = v * 1000000;
        else if (unit ~ /^Mbit/) k = v * 1000;
        else if (unit ~ /^Kbit/) k = v;
        else if (unit ~ /^bit/) k = v / 1000;
        else if (unit ~ /^Gbps/) k = v * 1000000;
        else if (unit ~ /^Mbps/) k = v * 1000;
        else if (unit ~ /^Kbps/) k = v;
        else if (unit ~ /^bps/) k = v / 1000;
        else exit 1;
        printf "%d\n", k + 0.5;
    }'
}

# class_rate_kbit IFACE CLASSID rate|ceil
class_rate_kbit() {
    _tc=$(tc_bin)
    _tok=$("$_tc" class show dev "$1" 2>/dev/null | awk -v cid="$2" -v what="$3" '
        $1 == "class" && $3 == cid {
            for (i = 1; i < NF; i++) if ($i == what) { print $(i + 1); exit }
        }')
    [ -n "${_tok:-}" ] || return 1
    rate_to_kbit "$_tok"
}

rate_matches() { # actual expected
    valid_uint "${1:-}" && valid_uint "${2:-}" || return 1
    _tol=$(( $2 / 50 + 1 ))
    [ "$1" -ge $(( $2 - _tol )) ] && [ "$1" -le $(( $2 + _tol )) ]
}

# Full HTB verification: qdisc 1: with default 10, classes 1:1 and
# 1:10 present with rate AND ceil at the trial rate (audit M10).
htb_verify() { # up rate_kbit
    _line=$(root_qdisc_line "$1")
    case "$_line" in
        *"qdisc htb 1:"*) : ;;
        *) return 1 ;;
    esac
    case "$_line" in
        *"default 10"* | *"default 0x10"*) : ;;
        *) return 1 ;;
    esac
    for _cid in 1:1 1:10; do
        _r=$(class_rate_kbit "$1" "$_cid" rate) || return 1
        _c=$(class_rate_kbit "$1" "$_cid" ceil) || return 1
        rate_matches "$_r" "$2" || return 1
        rate_matches "$_c" "$2" || return 1
    done
    return 0
}

htb_class_bytes() { # up
    _tc=$(tc_bin)
    _cb=$("$_tc" -s class show dev "$1" 2>/dev/null | awk '
        /class htb 1:10 / { found = 1; next }
        found && /Sent/ { print $2; exit }')
    if ! valid_uint "${_cb:-}"; then
        _cb=$("$_tc" -s class show dev "$1" 2>/dev/null | awk '
            /class htb 1:1 / { found = 1; next }
            found && /Sent/ { print $2; exit }')
    fi
    valid_uint "${_cb:-}" && printf '%s\n' "$_cb" || printf '0\n'
}

# Per-device upload limits are ingress police filters on the hotspot
# interface (engine qos_engine.sh). Sets POLICE_COUNT / POLICE_BYTES
# / POLICE_RATE_KBIT (minimum police rate, 0 if none/unparsed).
police_stats() { # down
    _tc=$(tc_bin)
    POLICE_COUNT=0 POLICE_BYTES=0 POLICE_RATE_KBIT=0
    [ -n "${_tc:-}" ] && valid_iface "${1:-}" || return 0
    _out=$("$_tc" -s filter show dev "$1" ingress 2>/dev/null)
    POLICE_COUNT=$(printf '%s\n' "$_out" | grep -c 'police' || true)
    valid_uint "${POLICE_COUNT:-}" || POLICE_COUNT=0
    POLICE_BYTES=$(printf '%s\n' "$_out" | awk '
        /police/ { inp = 1; next }
        inp && /Sent/ { sum += $2; inp = 0 }
        END { printf "%d\n", sum }')
    valid_uint "${POLICE_BYTES:-}" || POLICE_BYTES=0
    _rates=$(printf '%s\n' "$_out" | awk '
        /police/ { for (i = 1; i < NF; i++)
            if ($i == "rate") print $(i + 1) }')
    for _tok in $_rates; do
        _k=$(rate_to_kbit "$_tok") || continue
        if [ "$POLICE_RATE_KBIT" = "0" ] || [ "$_k" -lt "$POLICE_RATE_KBIT" ]; then
            POLICE_RATE_KBIT=$_k
        fi
    done
}

# --- BPF tethering filters --------------------------------------------------
# Only filters identifiable as the system tethering program are ever
# deleted: the header line must mention "tether" (program name or
# object path, e.g. tethering_ingress.o). Any other BPF filter is
# somebody else's and is left exactly as found (audit H4).

ingress_filter_headers() { # down
    _tc=$(tc_bin)
    "$_tc" filter show dev "$1" ingress 2>/dev/null | grep '^filter ' || true
}

is_tethering_bpf_line() {
    case "$1" in
        *[Bb][Pp][Ff]*) : ;;
        *) return 1 ;;
    esac
    _low=$(printf '%s' "$1" | tr 'A-Z' 'a-z')
    case "$_low" in
        *tether*) return 0 ;;
        *) return 1 ;;
    esac
}

tethering_filter_lines() { # down
    ingress_filter_headers "$1" | while IFS= read -r _l; do
        is_tethering_bpf_line "$_l" && printf '%s\n' "$_l"
    done
}

bpf_filter_count() { # down -> all BPF ingress headers
    ingress_filter_headers "$1" | grep -ci 'bpf' || true
}

# Parse a filter header into F_pref F_proto F_handle F_obj F_sec F_da.
parse_filter_line() {
    F_pref= F_proto= F_handle= F_obj= F_sec= F_da=0
    _prev=
    for _tok in $1; do
        case "$_prev" in
            pref) F_pref=$_tok ;;
            protocol) F_proto=$_tok ;;
            handle) F_handle=$_tok ;;
            obj) F_obj=$_tok ;;
            sec) F_sec=$_tok ;;
        esac
        case "$_tok" in
            direct-action | da) F_da=1 ;;
            *.o:\[*)
                F_obj=$(printf '%s' "$_tok" | sed 's/:\[.*//')
                F_sec=$(printf '%s' "$_tok" | sed 's/.*:\[//; s/\].*//')
                ;;
        esac
        _prev=$_tok
    done
}

# Is a filter matching pref+proto+(handle or obj) currently present?
filter_present() { # down pref proto handle obj
    ingress_filter_headers "$1" | while IFS= read -r _l; do
        parse_filter_line "$_l"
        if [ "$F_pref" = "$2" ] && [ "$F_proto" = "$3" ]; then
            if [ -n "${4:-}" ] && [ "$F_handle" = "$4" ]; then
                printf 'yes\n'; exit 0
            fi
            if [ -n "${5:-}" ] && [ "$F_obj" = "$5" ]; then
                printf 'yes\n'; exit 0
            fi
            if [ -z "${4:-}" ] && [ -z "${5:-}" ]; then
                printf 'yes\n'; exit 0
            fi
        fi
    done | grep -q yes
}

# Delete every tethering BPF filter on down. Sets DEL_OK (count
# verified gone) and DEL_LEFT (tethering filters still present).
delete_tethering_filters() { # down
    _tc=$(tc_bin)
    DEL_OK=0 DEL_LEFT=0
    _lines=$(tethering_filter_lines "$1")
    [ -n "$_lines" ] || return 0
    printf '%s\n' "$_lines" | while IFS= read -r _l; do
        parse_filter_line "$_l"
        [ -n "$F_pref" ] && [ -n "$F_proto" ] || continue
        if [ -n "$F_handle" ]; then
            "$_tc" filter del dev "$1" ingress pref "$F_pref" \
                protocol "$F_proto" handle "$F_handle" bpf 2>/dev/null
        else
            "$_tc" filter del dev "$1" ingress pref "$F_pref" \
                protocol "$F_proto" bpf 2>/dev/null
        fi
    done
    _left=$(tethering_filter_lines "$1")
    if [ -n "$_left" ]; then
        DEL_LEFT=$(printf '%s\n' "$_left" | grep -c .)
    fi
    _total=$(printf '%s\n' "$_lines" | grep -c .)
    DEL_OK=$(( _total - DEL_LEFT ))
    [ "$DEL_OK" -lt 0 ] && DEL_OK=0
    return 0
}

# Re-add every filter recorded in DELETED_FILTERS that is not already
# present, verifying each by read-back. Sets READD_OK / READD_TOTAL /
# READD_MISSING (first missing description). Direct-action is used
# only when the original line had it (audit M10).
readd_deleted_filters() { # down
    _tc=$(tc_bin)
    READD_OK=0 READD_TOTAL=0 READD_MISSING=
    [ -f "$DELETED_FILTERS" ] || return 0
    while IFS= read -r _l; do
        [ -n "$_l" ] || continue
        READD_TOTAL=$(( READD_TOTAL + 1 ))
        parse_filter_line "$_l"
        if filter_present "$1" "$F_pref" "$F_proto" "$F_handle" "$F_obj"; then
            READD_OK=$(( READD_OK + 1 ))
            continue
        fi
        _added=0
        if [ -n "${F_obj:-}" ] && [ -f "$F_obj" ] && \
           [ -n "$F_pref" ] && [ -n "$F_proto" ]; then
            _da_arg=
            [ "$F_da" = "1" ] && _da_arg=da
            if [ -n "$F_handle" ]; then
                "$_tc" filter add dev "$1" ingress pref "$F_pref" \
                    protocol "$F_proto" handle "$F_handle" \
                    bpf $_da_arg obj "$F_obj" sec "${F_sec:-ingress}" \
                    2>/dev/null && _added=1
            fi
            if [ "$_added" = "0" ]; then
                "$_tc" filter add dev "$1" ingress pref "$F_pref" \
                    protocol "$F_proto" \
                    bpf $_da_arg obj "$F_obj" sec "${F_sec:-ingress}" \
                    2>/dev/null && _added=1
            fi
        fi
        if [ "$_added" = "1" ] && \
           filter_present "$1" "$F_pref" "$F_proto" "$F_handle" "$F_obj"; then
            READD_OK=$(( READD_OK + 1 ))
        else
            [ -n "$READD_MISSING" ] || \
                READD_MISSING="pref=${F_pref:-?} protocol=${F_proto:-?} obj=${F_obj:-unknown}"
        fi
    done < "$DELETED_FILTERS"
    return 0
}

# --- counters and proof -----------------------------------------------------
# Baselines were taken BEFORE arming. The numerator of pass-through
# is ALL upstream egress through the HTB class (phone traffic, ACKs,
# other clients), the denominator is hotspot rx; the verdict rules
# below keep that honest: too little data, >110%, an unsaturated
# upload, or a speed above the cap are never reported as proof.

trial_elapsed() {
    _up_now=$(now_uptime)
    if valid_uint "${_up_now:-}" && valid_uint "${S_started_up:-}"; then
        _e=$(( _up_now - S_started_up ))
    else
        _w=$(now_wall)
        if valid_uint "${_w:-}" && valid_uint "${S_started_wall:-}"; then
            _e=$(( _w - S_started_wall ))
        else
            _e=0
        fi
    fi
    [ "$_e" -lt 0 ] && _e=0
    printf '%s\n' "$_e"
}

trial_expired() {
    _w=$(now_wall); _u=$(now_uptime)
    if valid_uint "${_w:-}" && valid_uint "${S_deadline_wall:-}" && \
       [ "$_w" -ge "$S_deadline_wall" ]; then
        return 0
    fi
    if valid_uint "${_u:-}" && valid_uint "${S_deadline_up:-}" && \
       [ "$_u" -ge "$S_deadline_up" ]; then
        return 0
    fi
    return 1
}

trial_seconds_left() {
    _left=
    _w=$(now_wall); _u=$(now_uptime)
    if valid_uint "${_w:-}" && valid_uint "${S_deadline_wall:-}"; then
        _left=$(( S_deadline_wall - _w ))
    fi
    if valid_uint "${_u:-}" && valid_uint "${S_deadline_up:-}"; then
        _lu=$(( S_deadline_up - _u ))
        if [ -z "$_left" ] || [ "$_lu" -lt "$_left" ]; then _left=$_lu; fi
    fi
    [ -n "$_left" ] || _left=0
    [ "$_left" -lt 0 ] && _left=0
    printf '%s\n' "$_left"
}

counters_print() { # label
    _label=$1
    _drx=0 _utx=0
    valid_iface "${S_down:-}" && _drx=$(iface_bytes "$S_down" rx)
    valid_iface "${S_up:-}" && _utx=$(iface_bytes "$S_up" tx)
    _dd=$(( _drx - S_down_rx0 )); [ "$_dd" -lt 0 ] && _dd=0
    _ud=$(( _utx - S_up_tx0 )); [ "$_ud" -lt 0 ] && _ud=0
    _elapsed=$(trial_elapsed)
    printf '%s_down_rx_delta=%s\n' "$_label" "$_dd"
    printf '%s_up_tx_delta=%s\n' "$_label" "$_ud"
    printf '%s_elapsed_seconds=%s\n' "$_label" "$_elapsed"
    _observed=0
    if [ "$_elapsed" -gt 0 ]; then
        _observed=$(( _dd * 8 / _elapsed / 1000 ))
    fi
    printf '%s_observed_upload_kbit=%s\n' "$_label" "$_observed"

    if [ "$S_method" = "hw-upstream" ]; then
        _cb=0
        valid_iface "${S_up:-}" && _cb=$(htb_class_bytes "$S_up")
        printf '%s_htb_class_bytes=%s\n' "$_label" "$_cb"
        printf '%s_cap_kbit=%s\n' "$_label" "$S_rate"
        if [ "$_dd" -lt "$MIN_PROOF_BYTES" ] || [ "$_elapsed" -lt 5 ]; then
            printf '%s_passthrough_pct=insufficient-data\n' "$_label"
            printf 'proof_verdict=insufficient-data\n'
            printf 'proof_note=upload at least 1 MiB from one client with the phone idle, then read counters again\n'
            return 0
        fi
        _pct=$(( _cb * 100 / _dd ))
        printf '%s_passthrough_pct_raw=%s\n' "$_label" "$_pct"
        if [ "$_pct" -gt 110 ]; then
            printf '%s_passthrough_pct=invalid-over-100\n' "$_label"
            printf 'proof_verdict=invalid-phone-or-other-traffic\n'
            printf 'proof_note=shaper saw more than the hotspot sent, so phone or other traffic dominates the counter; this is not proof - repeat with the phone idle and one client uploading\n'
            return 0
        fi
        printf '%s_passthrough_pct=%s\n' "$_label" "$_pct"
        if [ "$_pct" -ge 95 ]; then
            if [ "$_observed" -gt $(( S_rate * 5 / 4 + 64 )) ]; then
                printf 'proof_verdict=not-proven-rate-above-cap\n'
                printf 'proof_note=counter sees the traffic but the observed upload speed is above the cap, so the limit is not holding\n'
            elif [ "$_observed" -lt $(( S_rate / 2 )) ]; then
                printf 'proof_verdict=inconclusive-not-saturated\n'
                printf 'proof_note=counter sees the traffic but the upload never reached half the cap, so limiting is not proven; upload something bigger/faster\n'
            else
                printf 'proof_verdict=proven\n'
                printf 'proof_note=shaper counter saw at least 95%% of the hotspot upload and the observed speed stayed near the cap\n'
            fi
        elif [ "$_pct" -ge 40 ]; then
            printf 'proof_verdict=partial\n'
            printf 'proof_note=only part of the upload passes the shaper; the rest bypasses control\n'
        else
            printf 'proof_verdict=not-proven\n'
            printf 'proof_note=the shaper counter barely sees the upload; this method does not hold on this phone\n'
        fi
        return 0
    fi

    if [ "$S_method" = "bpf-off" ]; then
        # Method 2 proof is the per-device ingress police counters,
        # never method 1's pass-through number (audit M6).
        police_stats "$S_down"
        _pd=$(( POLICE_BYTES - S_police0 )); [ "$_pd" -lt 0 ] && _pd=0
        _passed=0
        if [ "$_elapsed" -gt 0 ]; then
            _passed=$(( _pd * 8 / _elapsed / 1000 ))
        fi
        printf '%s_police_filter_count=%s\n' "$_label" "$POLICE_COUNT"
        printf '%s_police_bytes_delta=%s\n' "$_label" "$_pd"
        printf '%s_police_passed_kbit=%s\n' "$_label" "$_passed"
        printf '%s_police_rate_kbit=%s\n' "$_label" "$POLICE_RATE_KBIT"
        if [ "$POLICE_COUNT" = "0" ]; then
            printf 'proof_verdict=inconclusive-no-per-device-limit-detected\n'
            printf 'proof_note=no per-device upload police filter found on the hotspot interface; set a per-device upload limit first, then repeat - without one there is nothing to prove\n'
            return 0
        fi
        if [ "$_dd" -lt "$MIN_PROOF_BYTES" ] || [ "$_elapsed" -lt 5 ]; then
            printf '%s_police_seen_pct=insufficient-data\n' "$_label"
            printf 'proof_verdict=insufficient-data\n'
            printf 'proof_note=upload at least 1 MiB from the limited client, then read counters again\n'
            return 0
        fi
        _pct=$(( _pd * 100 / _dd ))
        printf '%s_police_seen_pct_raw=%s\n' "$_label" "$_pct"
        if [ "$_pct" -gt 110 ]; then
            printf '%s_police_seen_pct=invalid-over-100\n' "$_label"
            printf 'proof_verdict=invalid-counter-mismatch\n'
            printf 'proof_note=police counter moved more than the hotspot received; counters do not line up, repeat with one client uploading\n'
            return 0
        fi
        printf '%s_police_seen_pct=%s\n' "$_label" "$_pct"
        if [ "$_pd" = "0" ]; then
            printf 'proof_verdict=not-proven\n'
            printf 'proof_note=the per-device police counter did not move at all; upload traffic still bypasses the kernel path\n'
        elif [ "$POLICE_RATE_KBIT" -gt 0 ] && \
             [ "$_observed" -gt $(( POLICE_RATE_KBIT * 5 / 4 + 64 )) ] && \
             [ "$_passed" -le $(( POLICE_RATE_KBIT * 5 / 4 + 64 )) ]; then
            printf 'proof_verdict=proven\n'
            printf 'proof_note=client sent above the per-device rate while the police counter passed traffic at about the rate; the excess was dropped by the kernel path\n'
        elif [ "$_pct" -ge 95 ]; then
            printf 'proof_verdict=inconclusive-not-saturated\n'
            printf 'proof_note=police counter sees the upload, but the client never sent clearly above its limit, so holding is not proven; upload faster/bigger\n'
        elif [ "$POLICE_RATE_KBIT" -gt 0 ] && \
             [ "$_passed" -gt $(( POLICE_RATE_KBIT * 5 / 4 + 64 )) ]; then
            printf 'proof_verdict=not-proven-rate-above-cap\n'
            printf 'proof_note=police counter passed traffic well above the per-device rate, so the limit is not holding\n'
        else
            printf 'proof_verdict=partial\n'
            printf 'proof_note=police counter sees only part of the upload; some traffic may still bypass, or the policer is dropping excess - compare passed speed with the limit\n'
        fi
        return 0
    fi
    printf 'proof_verdict=unknown-method\n'
}

# --- verified restore -------------------------------------------------------
# Assumes the lock is held and state is loaded. Prints restore_*
# lines; returns 0 only when EVERY part verified by read-back.
# State/leftover are cleared only on complete success (leftover as
# soon as the hardware setting itself verifies).

restore_internal() { # reason
    _reason=$1
    _tc=$(tc_bin)
    _boot_now=$(boot_id_now)
    _same_boot=1
    if [ -n "${S_boot:-}" ] && [ -n "${_boot_now:-}" ] && \
       [ "$S_boot" != "$_boot_now" ]; then
        _same_boot=0
    fi
    _ok=1
    _hw_ok=0 _qdisc_state=not-applicable _bpf_state=not-applicable

    if [ "$_same_boot" = "1" ]; then
        counters_print after
    else
        printf 'after_counters=invalid-after-reboot\n'
        printf 'proof_verdict=invalid-after-reboot\n'
    fi

    # Hardware setting: the only part that survives a reboot.
    if hw_restore_verified "$S_hw_prev"; then
        _hw_ok=1
        printf 'restore_hw=verified value=%s\n' "$(hw_value)"
        clear_leftover_if_token "$S_token"
    else
        _ok=0
        printf 'restore_hw=FAILED wanted=%s read_back=%s\n' \
            "${S_hw_prev:-unknown}" "$(hw_value)"
    fi

    if [ "$S_method" = "hw-upstream" ]; then
        if [ "$_same_boot" = "0" ]; then
            # Kernel state reset at reboot; any HTB now present is
            # not ours and must not be deleted (audit H3).
            _qdisc_state=not-touched-after-reboot
        elif ! valid_iface "${S_up:-}" || [ -z "${_tc:-}" ]; then
            _ok=0
            _qdisc_state=FAILED-upstream-or-tc-unavailable
        else
            _line=$(root_qdisc_line "$S_up")
            parse_qdisc_line "$_line"
            if [ "$Q_KIND" = "htb" ] && [ "$Q_HANDLE" = "1:" ]; then
                _ours=0
                _r10=$(class_rate_kbit "$S_up" 1:10 rate)
                if [ -z "${_r10:-}" ]; then
                    # Partial arm (qdisc without classes) from our
                    # own intent record: still ours to remove.
                    [ "$S_phase" != "armed" ] && _ours=1
                elif rate_matches "$_r10" "$S_rate"; then
                    _ours=1
                fi
                if [ "$_ours" = "1" ]; then
                    "$_tc" qdisc del dev "$S_up" root 2>/dev/null
                    _line2=$(root_qdisc_line "$S_up")
                    parse_qdisc_line "$_line2"
                    if [ "$Q_KIND" = "htb" ] && [ "$Q_HANDLE" = "1:" ]; then
                        _ok=0
                        _qdisc_state=FAILED-htb-still-present
                    else
                        _qdisc_state=htb-removed
                    fi
                else
                    _ok=0
                    _qdisc_state=FAILED-foreign-htb-not-deleted
                fi
            elif [ "$Q_KIND" = "htb" ]; then
                _ok=0
                _qdisc_state=FAILED-foreign-htb-not-deleted
            else
                _qdisc_state=htb-already-gone
            fi
            # Previous root qdisc kind back (audit M8). Exact
            # parameters of the old qdisc are not recreated; the
            # kind is, and the output says so when we had to add it.
            if [ "$_ok" = "1" ] || [ "$_qdisc_state" = "htb-removed" ] || \
               [ "$_qdisc_state" = "htb-already-gone" ]; then
                _line=$(root_qdisc_line "$S_up")
                parse_qdisc_line "$_line"
                case "${S_prev_kind:-none}" in
                    none | noqueue)
                        if [ "$Q_KIND" = "htb" ]; then
                            _ok=0; _qdisc_state=FAILED-htb-still-present
                        else
                            _qdisc_state="$_qdisc_state prev-root=kernel-default-$Q_KIND"
                        fi
                        ;;
                    *)
                        if [ "$Q_KIND" = "$S_prev_kind" ]; then
                            _qdisc_state="$_qdisc_state prev-root=verified-$Q_KIND"
                        elif restorable_root_kind "$S_prev_kind"; then
                            "$_tc" qdisc replace dev "$S_up" root \
                                handle "$S_prev_handle" "$S_prev_kind" \
                                2>/dev/null || \
                            "$_tc" qdisc replace dev "$S_up" root \
                                "$S_prev_kind" 2>/dev/null
                            _line=$(root_qdisc_line "$S_up")
                            parse_qdisc_line "$_line"
                            if [ "$Q_KIND" = "$S_prev_kind" ]; then
                                _qdisc_state="$_qdisc_state prev-root=kind-restored-default-params-$Q_KIND"
                            else
                                _ok=0
                                _qdisc_state="$_qdisc_state prev-root=FAILED-wanted-$S_prev_kind-got-$Q_KIND"
                            fi
                        else
                            _ok=0
                            _qdisc_state="$_qdisc_state prev-root=FAILED-unrestorable-$S_prev_kind"
                        fi
                        ;;
                esac
            fi
        fi
        printf 'restore_qdisc=%s\n' "$_qdisc_state"
    fi

    if [ "$S_method" = "bpf-off" ]; then
        if [ "$_same_boot" = "0" ]; then
            # The deletion was kernel state only; the framework
            # reinstalls its filter when the hotspot next starts.
            _bpf_state=framework-reinstalls-after-reboot
        elif ! valid_iface "${S_down:-}" || [ -z "${_tc:-}" ]; then
            _ok=0
            _bpf_state=FAILED-hotspot-or-tc-unavailable
        else
            readd_deleted_filters "$S_down"
            if [ "$READD_TOTAL" = "0" ]; then
                # Nothing recorded as deleted: verify no tethering
                # filter is missing is impossible; say what we know.
                if [ "$S_bpf_count" = "0" ]; then
                    _bpf_state=nothing-was-deleted
                else
                    _ok=0
                    _bpf_state=FAILED-deleted-record-lost
                fi
            elif [ "$READD_OK" = "$READD_TOTAL" ]; then
                _bpf_state="verified-all-$READD_TOTAL-readded"
            else
                _ok=0
                _bpf_state="FAILED-readded-$READD_OK-of-$READD_TOTAL missing:$READD_MISSING"
            fi
        fi
        printf 'restore_bpf=%s\n' "$_bpf_state"
        if [ "$_ok" = "0" ]; then
            printf 'note=BPF tethering filter restore is incomplete; restart the hotspot once so the system reinstalls it, then run reconcile/status to verify. Clients may have no internet until then on some ROMs.\n'
        fi
    fi

    if [ "$_ok" = "1" ]; then
        _wd_pid=$S_watchdog_pid
        rm -f "$TRIAL_STATE" "$SAVED_FILTERS" "$DELETED_FILTERS" "$HEARTBEAT"
        clear_leftover_if_token "$S_token"
        evidence "restore complete reason=$_reason method=$S_method hw=$_hw_ok qdisc=$_qdisc_state bpf=$_bpf_state"
        # End the watchdog promptly, but only the exact process we
        # recorded (pid + token in cmdline), never a recycled pid.
        if [ -n "${_wd_pid:-}" ] && [ "$_wd_pid" != "$$" ] && \
           pid_alive "$_wd_pid" "$S_token"; then
            kill "$_wd_pid" 2>/dev/null || true
        fi
        printf 'trial=stopped\nmethod=%s\nrestore=complete\nhw_setting=%s\n' \
            "$S_method" "$(hw_value)"
        return 0
    fi

    S_phase=restore_failed
    S_last_error="restore-incomplete reason=$_reason hw_ok=$_hw_ok qdisc=$_qdisc_state bpf=$_bpf_state"
    write_state sync
    evidence "restore INCOMPLETE reason=$_reason method=$S_method $S_last_error"
    printf 'trial=restore-failed\nmethod=%s\nrestore=incomplete\nhw_setting=%s\n' \
        "$S_method" "$(hw_value)"
    printf 'note=restore could not be verified; state kept so reconcile/stop can retry. Do not start another trial until this is clean.\n'
    return 1
}

# --- watchdog ---------------------------------------------------------------

watchdog_alive() {
    [ -n "${S_watchdog_pid:-}" ] || return 1
    pid_alive "$S_watchdog_pid" "$S_token"
}

spawn_watchdog() {
    _self=$0
    case "$_self" in
        /*) : ;;
        *) _self="$(pwd)/$_self" ;;
    esac
    if command -v setsid >/dev/null 2>&1; then
        setsid "$SH_BIN" "$_self" watchdog "$S_token" \
            </dev/null >/dev/null 2>&1 &
    else
        nohup "$SH_BIN" "$_self" watchdog "$S_token" \
            </dev/null >/dev/null 2>&1 &
    fi
    SPAWNED_PID=$!
}

# Spawn (or respawn) and verify alive before claiming anything.
# Saves pid + phase=armed in the durable state first.
spawn_watchdog_verified() {
    _attempt=1
    while [ "$_attempt" -le 2 ]; do
        spawn_watchdog
        S_watchdog_pid=$SPAWNED_PID
        S_phase=armed
        write_state sync || return 1
        sleep 1
        if watchdog_alive; then
            printf 'watchdog_pid=%s\nwatchdog=alive-verified\n' "$S_watchdog_pid"
            return 0
        fi
        evidence "watchdog spawn attempt $_attempt pid=$SPAWNED_PID not verified alive"
        _attempt=$(( _attempt + 1 ))
    done
    return 1
}

do_watchdog() { # token
    _token=$1
    _clock_fail=0
    valid_uint "$WATCHDOG_POLL" && [ "$WATCHDOG_POLL" -ge 1 ] || WATCHDOG_POLL=5
    while :; do
        [ -f "$TRIAL_STATE" ] || exit 0
        load_state || exit 0
        [ "$S_token" = "$_token" ] || exit 0
        touch "$HEARTBEAT" 2>/dev/null || true
        _w=$(now_wall); _u=$(now_uptime)
        if [ -z "${_w:-}" ] && [ -z "${_u:-}" ]; then
            _clock_fail=$(( _clock_fail + 1 ))
            if [ "$_clock_fail" -ge 12 ]; then
                # No clock at all: fail safe by reverting, never by
                # exiting and leaving the trial armed forever.
                evidence "watchdog clock unreadable 12 times; failing safe with restore"
                if acquire_lock 30; then
                    load_state && [ "$S_token" = "$_token" ] && \
                        restore_internal watchdog-clock-failure >> "$EVIDENCE" 2>&1
                    release_lock
                fi
                exit 0
            fi
            sleep "$WATCHDOG_POLL"
            continue
        fi
        _clock_fail=0
        if trial_expired || [ "$S_phase" = "restore_failed" ]; then
            if acquire_lock 30; then
                load_state
                if [ "$S_token" = "$_token" ]; then
                    if restore_internal watchdog >> "$EVIDENCE" 2>&1; then
                        release_lock
                        exit 0
                    fi
                else
                    release_lock
                    exit 0
                fi
                release_lock
            fi
            # Restore incomplete: keep retrying with backoff; the
            # state stays restore_failed for reconcile meanwhile.
            sleep $(( WATCHDOG_POLL * 3 ))
            continue
        fi
        if [ "$S_method" = "bpf-off" ] && [ "$S_phase" = "armed" ] && \
           valid_iface "${S_down:-}"; then
            if [ -n "$(tethering_filter_lines "$S_down")" ]; then
                if acquire_lock 10; then
                    load_state
                    if [ "$S_token" = "$_token" ] && \
                       [ "$S_phase" = "armed" ] && ! trial_expired; then
                        delete_tethering_filters "$S_down"
                        evidence "watchdog re-removed re-added tethering BPF filter deleted=$DEL_OK left=$DEL_LEFT"
                    fi
                    release_lock
                fi
            fi
        fi
        sleep "$WATCHDOG_POLL"
    done
}

# --- reconcile --------------------------------------------------------------
# Assumes lock held. Prints reconcile_action=...; returns 0 when the
# world is clean or a healthy trial is running, 1 when a restore is
# incomplete and needs attention (hotspot restart / retry).

reconcile_internal() {
    adopt_legacy_state
    if [ ! -f "$TRIAL_STATE" ]; then
        if [ -f "$LEFTOVER_STATE" ]; then
            # Trial state lost but leftover survived: rebuild the
            # cleanup context from the leftover record and run the
            # same verified restore (hw setting, our HTB, filters).
            S_phase=restore_failed
            S_method=$(state_get_file "$LEFTOVER_STATE" method)
            S_rate=$(state_get_file "$LEFTOVER_STATE" rate_kbit)
            S_token=$(state_get_file "$LEFTOVER_STATE" token)
            S_watchdog_pid=
            S_started_wall= S_deadline_wall= S_started_up= S_deadline_up=
            S_down=$(state_get_file "$LEFTOVER_STATE" down)
            S_up=$(state_get_file "$LEFTOVER_STATE" up)
            S_hw_prev=$(state_get_file "$LEFTOVER_STATE" hw_prev)
            S_prev_kind=$(state_get_file "$LEFTOVER_STATE" prev_root_kind)
            S_prev_handle=$(state_get_file "$LEFTOVER_STATE" prev_root_handle)
            S_down_rx0=0 S_up_tx0=0 S_police0=0
            S_boot=$(state_get_file "$LEFTOVER_STATE" boot_id)
            S_bpf_count=$(state_get_file "$LEFTOVER_STATE" bpf_deleted_count)
            valid_uint "${S_rate:-}" || S_rate=0
            valid_uint "${S_bpf_count:-}" || S_bpf_count=0
            printf 'reconcile_action=restoring-orphaned-leftover\n'
            if restore_internal reconcile-leftover; then
                printf 'reconcile_result=leftover-restored\n'
                return 0
            fi
            printf 'reconcile_result=leftover-restore-FAILED\n'
            return 1
        fi
        printf 'reconcile_action=none\n'
        return 0
    fi

    load_state || { printf 'reconcile_action=state-unreadable\n'; return 1; }
    _boot_now=$(boot_id_now)
    if [ -n "${S_boot:-}" ] && [ -n "${_boot_now:-}" ] && \
       [ "$S_boot" != "$_boot_now" ]; then
        printf 'reconcile_action=restoring-after-reboot\n'
        restore_internal reconcile-after-reboot
        return $?
    fi
    if trial_expired; then
        printf 'reconcile_action=restoring-expired-trial\n'
        restore_internal reconcile-expired
        return $?
    fi
    case "$S_phase" in
        intent)
            if pid_alive "$S_armer_pid" "upload_methods"; then
                printf 'reconcile_action=arming-in-progress\n'
                return 0
            fi
            printf 'reconcile_action=rolling-back-stale-intent\n'
            restore_internal reconcile-stale-intent
            return $?
            ;;
        restore_failed | restoring)
            printf 'reconcile_action=retrying-restore\n'
            restore_internal reconcile-retry
            return $?
            ;;
        armed)
            if watchdog_alive; then
                printf 'reconcile_action=trial-running-watchdog-alive\n'
                return 0
            fi
            printf 'reconcile_action=watchdog-dead-respawning\n'
            if spawn_watchdog_verified; then
                evidence "reconcile respawned dead watchdog pid=$S_watchdog_pid"
                return 0
            fi
            printf 'reconcile_action=watchdog-dead-rolling-back\n'
            load_state
            restore_internal reconcile-watchdog-dead
            return $?
            ;;
        *)
            printf 'reconcile_action=unknown-phase-%s\n' "$S_phase"
            return 1
            ;;
    esac
}

# --- refusal / rollback -----------------------------------------------------
# refuse() before arming: nothing changed, and it says so.
# refuse() during arming: verified rollback first, then the refusal
# names what changed and whether it was put back (audit H2/H4).

refuse() { # exit_code message
    REFUSE_CODE=$1; REFUSE_MSG=$2
    if [ "$ARMING" = "1" ] && [ "$ROLLBACK_DONE" = "0" ]; then
        ROLLBACK_DONE=1
        ARMING=0
        load_state
        if restore_internal arm-failure; then
            printf 'changed=rolled-back-verified\n'
        else
            printf 'changed=rollback-INCOMPLETE-state-kept\n'
            printf 'note=rollback could not be fully verified; run reconcile/status, and restart the hotspot if the note above says so\n'
        fi
    else
        printf 'changed=no\n'
    fi
    printf 'upload_methods.sh: refused: %s\n' "$REFUSE_MSG" >&2
    printf 'refused=%s\n' "$REFUSE_MSG"
    evidence "refused code=$REFUSE_CODE msg=$REFUSE_MSG"
    exit "$REFUSE_CODE"
}

on_exit_trap() {
    _rc=$?
    if [ "$ARMING" = "1" ] && [ "$ROLLBACK_DONE" = "0" ]; then
        ROLLBACK_DONE=1
        ARMING=0
        load_state 2>/dev/null && restore_internal unexpected-exit
    fi
    release_lock
    exit "$_rc"
}

on_signal_trap() {
    evidence "signal during upload_methods arming=$ARMING; rolling back if needed"
    if [ "$ARMING" = "1" ] && [ "$ROLLBACK_DONE" = "0" ]; then
        ROLLBACK_DONE=1
        ARMING=0
        load_state 2>/dev/null && restore_internal signal
    fi
    release_lock
    exit 143
}

trap on_exit_trap EXIT
trap on_signal_trap INT TERM HUP

# --- arming -----------------------------------------------------------------

trial_seconds_valid() { # arg -> sets TRIAL_SECS or returns 1
    TRIAL_SECS=${1:-300}
    valid_uint "$TRIAL_SECS" || return 1
    [ "$TRIAL_SECS" -ge 60 ] && [ "$TRIAL_SECS" -le 600 ]
}

# Common pre-arm checks. Assumes lock held. Reconciles any previous
# trial/leftover FIRST so a leftover hardware setting can never be
# read as the new trial's "previous value" (audit H3 poisoning).
check_clean_to_arm() {
    reconcile_internal
    _rc=$?
    if [ -f "$TRIAL_STATE" ]; then
        load_state
        if [ "$S_phase" = "restore_failed" ]; then
            refuse 1 "previous trial restore is incomplete (method=$S_method); run stop/reconcile and restart the hotspot if told to, then retry - refusing to stack a new trial on an unverified restore"
        fi
        refuse 1 "another upload trial ($S_method, phase=$S_phase) is running with $(trial_seconds_left)s left; stop it first - one method at a time"
    fi
    if [ -f "$LEFTOVER_STATE" ]; then
        refuse 1 "hardware acceleration setting leftover could not be restored yet; run reconcile and check the setting before starting a trial"
    fi
    [ "$_rc" = "0" ] || refuse 1 "reconcile reported a problem; refusing to arm until it is clean"
}

# Persist intent + leftover BEFORE any mutation. Baselines must
# already be in S_* (taken before this call). Sets ARMING=1.
persist_intent() {
    S_phase=intent
    S_armer_pid=$$
    S_watchdog_pid=
    S_token=$(new_token)
    S_boot=$(boot_id_now)
    _w=$(now_wall); _u=$(now_uptime)
    if [ -z "${_w:-}" ] && [ -z "${_u:-}" ]; then
        refuse 1 "neither wall clock nor uptime is readable; refusing to arm a trial whose deadline cannot be enforced"
    fi
    S_started_wall=${_w:-}
    S_started_up=${_u:-}
    S_deadline_wall=
    S_deadline_up=
    [ -n "${_w:-}" ] && S_deadline_wall=$(( _w + S_seconds ))
    [ -n "${_u:-}" ] && S_deadline_up=$(( _u + S_seconds ))
    if ! write_leftover; then
        refuse 1 "could not persist hardware-setting leftover record; refusing to change anything without a recovery record"
    fi
    if ! write_state sync; then
        rm -f "$LEFTOVER_STATE"
        refuse 1 "could not persist trial intent record; refusing to change anything without a recovery record"
    fi
    ARMING=1
    evidence "intent persisted method=$S_method rate=$S_rate secs=$S_seconds down=$S_down up=$S_up hw_prev=$S_hw_prev prev_root_kind=$S_prev_kind"
}

hw_off_or_refuse() {
    if [ "$(hw_value)" = "1" ]; then return 0; fi
    if ! hw_set_verified 1; then
        refuse 1 "could not set $HW_KEY=1 (read back: $(hw_value)); turn off Tethering hardware acceleration in Developer options yourself, then retry"
    fi
}

do_trial_hw() {
    _rate=${1:-}
    valid_uint "${_rate:-}" || refuse 2 "rate must be kbit/s as a number, e.g. 2048"
    [ "$_rate" -ge 64 ] && [ "$_rate" -le 1000000 ] || \
        refuse 2 "rate must be 64-1000000 kbit/s"
    trial_seconds_valid "${2:-300}" || \
        refuse 2 "trial length must be 60-600 seconds (auto-revert is mandatory)"
    check_clean_to_arm
    _down=$(down_iface) || refuse 1 "hotspot interface unknown or gone (no valid active_iface record); start the hotspot and supervisor first"
    detect_upstream "$_down"
    _drc=$?
    if [ "$_drc" = "2" ]; then
        refuse 1 "upstream interface is ambiguous (multiple default routes and route lookup failed); refusing to shape a guessed interface - connect the phone to Wi-Fi and retry"
    fi
    [ "$_drc" = "0" ] || refuse 1 "upstream interface unknown (no route for forwarded traffic); connect the phone to Wi-Fi or mobile data first"
    _up=$UP_IFACE
    _tc=$(tc_bin); [ -n "${_tc:-}" ] || refuse 1 "no tc binary on this phone"
    _root=$(root_qdisc_line "$_up")
    parse_qdisc_line "$_root"
    if [ "$Q_KIND" = "htb" ]; then
        refuse 1 "upstream $_up already has an HTB root qdisc ($_root); not replacing a shaper we did not install - clear existing limits first"
    fi
    if ! restorable_root_kind "$Q_KIND"; then
        refuse 1 "upstream $_up root qdisc kind '$Q_KIND' cannot be restored exactly after the trial; refusing rather than silently changing it (root: $_root)"
    fi
    _hw_prev=$(hw_value)
    if [ "$_hw_prev" = "unavailable" ]; then
        refuse 1 "no settings command on this phone; turn off Tethering hardware acceleration in Developer options yourself, then retry"
    fi
    # Baselines BEFORE any mutation (audit M6).
    S_method=hw-upstream S_rate=$_rate S_seconds=$TRIAL_SECS
    S_down=$_down S_up=$_up S_up_detection=$UP_DETECTION
    S_hw_prev=$_hw_prev S_prev_root=${_root:-none}
    S_prev_kind=$Q_KIND S_prev_handle=$Q_HANDLE
    S_down_rx0=$(iface_bytes "$_down" rx)
    S_up_tx0=$(iface_bytes "$_up" tx)
    police_stats "$_down"; S_police0=$POLICE_BYTES
    S_bpf_count=0 S_last_error=
    persist_intent

    hw_off_or_refuse
    if ! "$_tc" qdisc add dev "$_up" root handle 1: htb default 10 2>/dev/null; then
        refuse 1 "could not add HTB qdisc on upstream $_up"
    fi
    if ! "$_tc" class add dev "$_up" parent 1: classid 1:1 htb \
            rate "${_rate}kbit" ceil "${_rate}kbit" 2>/dev/null || \
       ! "$_tc" class add dev "$_up" parent 1:1 classid 1:10 htb \
            rate "${_rate}kbit" ceil "${_rate}kbit" 2>/dev/null; then
        refuse 1 "could not add HTB classes on upstream $_up"
    fi
    if ! htb_verify "$_up" "$_rate"; then
        refuse 1 "HTB on $_up could not be verified (qdisc default class, classes 1:1/1:10, rate/ceil ${_rate}kbit read back)"
    fi
    if ! spawn_watchdog_verified; then
        refuse 1 "auto-revert watchdog could not be verified alive; trial rolled back rather than left armed without a guaranteed revert"
    fi
    ARMING=0
    evidence "trial-hw armed rate=${_rate}kbit secs=$S_seconds down=$_down up=$_up detection=$S_up_detection hw_prev=$S_hw_prev watchdog=$S_watchdog_pid"
    printf 'trial=hw-upstream\nphase=armed\nrate_kbit=%s\nseconds=%s\ndeadline_wall=%s\ndeadline_uptime=%s\ndown=%s\nup=%s\nup_detection=%s\nhw_setting=%s\nhw_prev=%s\nprev_root_qdisc=%s\n' \
        "$_rate" "$S_seconds" "$S_deadline_wall" "$S_deadline_up" \
        "$_down" "$_up" "$S_up_detection" "$(hw_value)" "$S_hw_prev" "$S_prev_root"
    printf 'baseline_down_rx=%s\nbaseline_up_tx=%s\n' "$S_down_rx0" "$S_up_tx0"
    counters_print before
    printf 'note=restart the hotspot once if hardware acceleration was just switched off; then upload from one client with the phone idle and read counters. Auto-revert watchdog verified alive; reconcile/status also recover an expired trial.\n'
}

do_trial_bpf() {
    trial_seconds_valid "${1:-300}" || \
        refuse 2 "trial length must be 60-600 seconds (auto-revert is mandatory)"
    check_clean_to_arm
    _down=$(down_iface) || refuse 1 "hotspot interface unknown or gone (no valid active_iface record); start the hotspot and supervisor first"
    detect_upstream "$_down"
    if [ "$?" = "0" ]; then _up=$UP_IFACE; _det=$UP_DETECTION;
    else _up=none; _det=unknown; fi
    _tc=$(tc_bin); [ -n "${_tc:-}" ] || refuse 1 "no tc binary on this phone"
    _tethering=$(tethering_filter_lines "$_down")
    _bpf_total=$(bpf_filter_count "$_down")
    valid_uint "${_bpf_total:-}" || _bpf_total=0
    if [ -z "$_tethering" ]; then
        printf 'bpf_filters_total=%s\ntethering_bpf_filters=0\n' "$_bpf_total"
        refuse 1 "no BPF ingress filter identifiable as the system tethering program on $_down (found $_bpf_total BPF filter(s), none named tethering); refusing to delete another program's filter - nothing was changed. Run probe and send its output"
    fi
    _tcount=$(printf '%s\n' "$_tethering" | grep -c .)
    _hw_prev=$(hw_value)
    if [ "$_hw_prev" = "unavailable" ]; then
        refuse 1 "no settings command on this phone; turn off Tethering hardware acceleration in Developer options yourself, then retry"
    fi
    # Baselines + exact filter records BEFORE any mutation.
    S_method=bpf-off S_rate=0 S_seconds=$TRIAL_SECS
    S_down=$_down S_up=$_up S_up_detection=$_det
    S_hw_prev=$_hw_prev S_prev_root= S_prev_kind= S_prev_handle=
    S_down_rx0=$(iface_bytes "$_down" rx)
    S_up_tx0=0
    valid_iface "${_up:-}" && S_up_tx0=$(iface_bytes "$_up" tx)
    police_stats "$_down"; S_police0=$POLICE_BYTES
    _police_count=$POLICE_COUNT
    S_bpf_count=0 S_last_error=
    "$_tc" filter show dev "$_down" ingress > "$SAVED_FILTERS.tmp.$$" 2>/dev/null
    chmod 0600 "$SAVED_FILTERS.tmp.$$" 2>/dev/null || true
    mv "$SAVED_FILTERS.tmp.$$" "$SAVED_FILTERS" || \
        refuse 1 "could not save the exact ingress filter listing; refusing to delete filters without a restore record"
    printf '%s\n' "$_tethering" > "$DELETED_FILTERS.tmp.$$"
    chmod 0600 "$DELETED_FILTERS.tmp.$$" 2>/dev/null || true
    mv "$DELETED_FILTERS.tmp.$$" "$DELETED_FILTERS" || \
        refuse 1 "could not save the tethering filter record; refusing to delete filters without a restore record"
    persist_intent

    hw_off_or_refuse
    delete_tethering_filters "$_down"
    S_bpf_count=$DEL_OK
    write_state sync
    write_leftover
    if [ "$DEL_LEFT" -gt 0 ]; then
        refuse 1 "only $DEL_OK of $_tcount tethering BPF filter(s) on $_down could be deleted and $DEL_LEFT remain; trial not armed and the deleted filter(s) were rolled back - if rollback above is incomplete, restart the hotspot once to reinstall the filter"
    fi
    _bpf_after=$(bpf_filter_count "$_down")
    valid_uint "${_bpf_after:-}" || _bpf_after=0
    if [ "$_bpf_after" -ne $(( _bpf_total - _tcount )) ]; then
        refuse 1 "non-tethering BPF filter count changed during deletion (before=$_bpf_total tethering=$_tcount after=$_bpf_after); trial not armed and rolled back"
    fi
    if ! spawn_watchdog_verified; then
        refuse 1 "auto-revert watchdog could not be verified alive; trial rolled back rather than left armed without a guaranteed revert"
    fi
    ARMING=0
    evidence "trial-bpf armed secs=$S_seconds down=$_down up=$_up hw_prev=$S_hw_prev deleted=$DEL_OK police_filters=$_police_count watchdog=$S_watchdog_pid"
    printf 'trial=bpf-off\nphase=armed\nseconds=%s\ndeadline_wall=%s\ndeadline_uptime=%s\ndown=%s\nup=%s\nup_detection=%s\nhw_setting=%s\nhw_prev=%s\n' \
        "$S_seconds" "$S_deadline_wall" "$S_deadline_up" \
        "$_down" "$_up" "$S_up_detection" "$(hw_value)" "$S_hw_prev"
    printf 'deleted_tethering_filters=%s\nbpf_filters_total_before=%s\nbpf_filters_remaining=%s\n' \
        "$DEL_OK" "$_bpf_total" "$_bpf_after"
    printf 'baseline_down_rx=%s\nbaseline_up_tx=%s\nbaseline_police_bytes=%s\n' \
        "$S_down_rx0" "$S_up_tx0" "$S_police0"
    if [ "$_police_count" = "0" ]; then
        printf 'limit_presence=none-detected\n'
        printf 'note=no per-device upload limit detected on $_down; the trial still removes offload, but proof will be inconclusive until a per-device upload limit is set\n'
    else
        printf 'limit_presence=police-filters-%s\n' "$_police_count"
    fi
    counters_print before
    printf 'note=per-device limits now use the normal kernel path if this ROM honours it; upload from one limited client and read counters. On some ROMs clients may lose internet until stop or a hotspot restart; auto-revert watchdog verified alive and bounds the trial. Restore re-adds every deleted filter and verifies it, or says a hotspot restart is needed.\n'
}

# --- stop / status / reconcile / probe --------------------------------------

do_stop() {
    adopt_legacy_state
    if [ ! -f "$TRIAL_STATE" ]; then
        if [ -f "$LEFTOVER_STATE" ]; then
            reconcile_internal
            return $?
        fi
        printf 'trial=none\nrestore=not-applicable\nhw_setting=%s\n' "$(hw_value)"
        if [ "$(hw_value)" = "1" ]; then
            printf 'note=no trial record exists, but %s=1 (hardware acceleration off). It may be your own setting, so it was not touched.\n' "$HW_KEY"
        else
            printf 'note=no upload trial was running; nothing to clean\n'
        fi
        return 0
    fi
    load_state
    restore_internal stop
}

watchdog_health() {
    if [ ! -f "$TRIAL_STATE" ]; then printf 'none\n'; return 0; fi
    load_state
    if [ -z "${S_watchdog_pid:-}" ]; then printf 'none-recorded\n'; return 0; fi
    if watchdog_alive; then printf 'alive\n'; else printf 'dead\n'; fi
}

do_status() {
    rotate_evidence
    # Bounded reconcile first: every status read is a recovery
    # point for an expired trial / dead watchdog / leftover.
    if acquire_lock 3; then
        reconcile_internal
        _rrc=$?
        release_lock
    else
        printf 'reconcile_action=skipped-lock-busy\n'
        _rrc=0
    fi
    adopt_legacy_state
    if [ ! -f "$TRIAL_STATE" ]; then
        printf 'trial=none\nhw_setting=%s\nhw_leftover=%s\n' \
            "$(hw_value)" "$([ -f "$LEFTOVER_STATE" ] && printf yes || printf no)"
        return "$_rrc"
    fi
    load_state
    printf 'trial=%s\nphase=%s\nrate_kbit=%s\nseconds_left=%s\ndeadline_wall=%s\ndeadline_uptime=%s\ndown=%s\nup=%s\nup_detection=%s\nhw_setting=%s\nhw_prev=%s\nwatchdog_pid=%s\nwatchdog=%s\n' \
        "$S_method" "$S_phase" "$S_rate" "$(trial_seconds_left)" \
        "$S_deadline_wall" "$S_deadline_up" "$S_down" "$S_up" \
        "$S_up_detection" "$(hw_value)" "$S_hw_prev" \
        "${S_watchdog_pid:-none}" "$(watchdog_health)"
    if [ "$S_phase" = "restore_failed" ]; then
        printf 'restore=incomplete\nlast_error=%s\n' "$S_last_error"
        printf 'note=restore is incomplete; run stop/reconcile, restart the hotspot if the restore note said so\n'
    fi
    counters_print current
    return "$_rrc"
}

do_reconcile() {
    rotate_evidence
    reconcile_internal
    _rc=$?
    adopt_legacy_state
    if [ -f "$TRIAL_STATE" ]; then
        load_state
        printf 'trial=%s\nphase=%s\nseconds_left=%s\nwatchdog=%s\nhw_setting=%s\n' \
            "$S_method" "$S_phase" "$(trial_seconds_left)" \
            "$(watchdog_health)" "$(hw_value)"
    else
        printf 'trial=none\nhw_setting=%s\nhw_leftover=%s\n' \
            "$(hw_value)" "$([ -f "$LEFTOVER_STATE" ] && printf yes || printf no)"
    fi
    return "$_rc"
}

do_probe() {
    _down=$(down_iface) || _down=unknown
    if valid_iface "$_down"; then
        detect_upstream "$_down"
        if [ "$?" = "0" ]; then _up=$UP_IFACE; _det=$UP_DETECTION;
        else _up=none; _det=unknown-or-ambiguous; fi
    else
        _up=none; _det=unknown
    fi
    _tc=$(tc_bin)
    printf 'down_iface=%s\nup_iface=%s\nup_detection=%s\nhw_setting=%s\nhw_leftover=%s\n' \
        "$_down" "$_up" "$_det" "$(hw_value)" \
        "$([ -f "$LEFTOVER_STATE" ] && printf yes || printf no)"
    printf 'kernel=%s\n' "$(uname -r 2>/dev/null || printf unknown)"
    if valid_iface "$_down" && [ -n "${_tc:-}" ]; then
        printf -- '-- tc qdisc down --\n'
        "$_tc" qdisc show dev "$_down" 2>/dev/null
        printf -- '-- tc filter ingress down --\n'
        "$_tc" filter show dev "$_down" ingress 2>/dev/null
        printf 'bpf_ingress_filters_total=%s\n' "$(bpf_filter_count "$_down")"
        printf 'tethering_bpf_filter=%s\n' \
            "$([ -n "$(tethering_filter_lines "$_down")" ] && printf present || printf absent)"
        police_stats "$_down"
        printf 'police_filter_count=%s\npolice_rate_kbit=%s\n' \
            "$POLICE_COUNT" "$POLICE_RATE_KBIT"
    fi
    if valid_iface "$_up" && [ -n "${_tc:-}" ]; then
        printf -- '-- tc qdisc up root --\n'
        "$_tc" qdisc show dev "$_up" root 2>/dev/null
    fi
    printf -- '-- bpf maps (names only) --\n'
    _maps=""
    for _m in /sys/fs/bpf/*tether* /sys/fs/bpf/tethering/*; do
        [ -e "$_m" ] && _maps="$_maps $_m"
    done
    printf '%s\n' "${_maps:-(no tether maps visible)}"
    printf -- '-- offload services (read-only) --\n'
    getprop 2>/dev/null | grep -iE 'init\.svc\..*(tether|offload|ipa)' | head -n 10 \
        || printf '(none visible)\n'
    if [ -f "$LEGACY_STATE" ] && [ ! -f "$TRIAL_STATE" ]; then
        printf 'legacy_trial_state=yes\nnote=run reconcile/status to adopt and recover it\n'
    fi
    if [ -f "$TRIAL_STATE" ]; then
        load_state
        printf 'trial=%s\nphase=%s\nseconds_left=%s\nwatchdog=%s\n' \
            "$S_method" "$S_phase" "$(trial_seconds_left)" "$(watchdog_health)"
    else
        printf 'trial=none\n'
    fi
}

do_probe_ebpf() {
    printf 'method=own-ebpf-clsact\nimplemented=no\ndocument_only=yes\n'
    printf 'reason=no verified eBPF program is shipped in this build; loading an unverified program on clsact can drop all hotspot traffic and must be built and load-probed per kernel first\n'
    printf 'bpftool=%s\n' "$(command -v bpftool 2>/dev/null || printf absent)"
    printf 'sys_fs_bpf=%s\n' "$([ -d /sys/fs/bpf ] && printf present || printf absent)"
    printf 'kernel=%s\n' "$(uname -r 2>/dev/null || printf unknown)"
    _down=$(down_iface) || _down=unknown
    _tc=$(tc_bin)
    if valid_iface "$_down" && [ -n "${_tc:-}" ]; then
        printf -- '-- tc qdisc down (clsact presence) --\n'
        "$_tc" qdisc show dev "$_down" 2>/dev/null
    fi
}

do_probe_ownap() {
    printf 'method=own-ap-hostapd-dnsmasq\nimplemented=no\ndocument_only=yes\n'
    printf 'reason=starting our own AP can break the phone Wi-Fi (driver concurrency, SELinux, no shipped dnsmasq); discovery only in this build, never auto-started\n'
    for _b in /vendor/bin/hostapd /system/bin/hostapd /odm/bin/hostapd; do
        [ -x "$_b" ] && printf 'hostapd=%s\n' "$_b"
    done
    printf 'hostapd_path=%s\n' "$(command -v hostapd 2>/dev/null || printf not-in-path)"
    printf 'dnsmasq_path=%s\n' "$(command -v dnsmasq 2>/dev/null || printf absent)"
    printf 'iw_path=%s\n' "$(command -v iw 2>/dev/null || printf absent)"
    printf -- '-- wifi concurrency hints (read-only) --\n'
    dumpsys wifi 2>/dev/null | grep -iE 'concurr|sta.*ap|ap.*sta' | head -n 5 \
        || printf '(no concurrency info visible)\n'
}

# --- main -------------------------------------------------------------------
# Mutating commands hold the lock for their whole run. The watchdog
# takes it only for the moments it acts. Probes are read-only.

case "${1:-}" in
    status | counters)
        do_status
        exit $?
        ;;
    probe) do_probe ;;
    probe-ebpf) do_probe_ebpf ;;
    probe-ownap) do_probe_ownap ;;
    watchdog)
        shift
        do_watchdog "${1:-}"
        ;;
    trial-hw | trial-bpf | stop | reconcile)
        _cmd=$1; shift
        if ! acquire_lock "$LOCK_WAIT"; then
            printf 'refused=another upload trial operation is in progress (lock busy); wait a few seconds and retry\n'
            printf 'changed=no\n'
            exit 1
        fi
        case "$_cmd" in
            trial-hw) do_trial_hw "${1:-}" "${2:-300}" ;;
            trial-bpf) do_trial_bpf "${1:-300}" ;;
            stop) do_stop; exit $? ;;
            reconcile) do_reconcile; exit $? ;;
        esac
        ;;
    *)
        printf 'usage: upload_methods.sh status|counters|probe|probe-ebpf|probe-ownap|trial-hw RATE_KBIT [SECONDS]|trial-bpf [SECONDS]|stop|reconcile\n' >&2
        exit 2
        ;;
esac
