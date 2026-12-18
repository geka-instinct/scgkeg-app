#!/system/bin/sh
# SCGKEG app — read the system hotspot (SoftAP) SSID/password if
# accessible (app-side script, v0.3.14 audit fix H8/M17/M18/L9).
# Read-only. Output is base64 so any characters survive.
# The caller (the app) must never log or display this raw output:
# the password goes into the Wi-Fi QR the user asked for, nowhere
# else. It is excluded from export/import.
#
# SOURCES: SoftAP configuration only. The client's saved-network
# store is NEVER read: it holds networks this phone joined, not
# the hotspot this phone broadcasts, and presenting one of those
# as "the hotspot" would hand guests the wrong SSID/password.
# If no SoftAP source yields an SSID the result is an explicit
# found=no / source=none, never a guess from another store.
#
# Output contract (one key=value per line, always all keys):
#   found=yes|partial|no
#     yes     SSID plus everything a join QR needs
#     partial SSID found, but password and/or security type not
#             readable — the caller must NOT overwrite a saved
#             password with the empty one and must NOT emit an
#             open-network QR for it
#     no      no SoftAP SSID readable anywhere
#   source=<path>|none
#   reason=ok|password-missing-for-secured-hotspot|
#          security-unknown|security-unknown-password-missing|
#          softap-ssid-not-found|softap-config-not-found
#   ssid_b64=, password_b64=        (base64, may be empty)
#   password_present=yes|no         (a password value was read)
#   password_known=yes|no           (present, or known unneeded
#                                    because security is open/OWE)
#   security=open|wpa|wpa2|wpa2-wpa3|wpa3-sae|owe|
#            owe-transition|wep|unknown
#   security_known=yes|no
#   hidden=yes|no|unknown
#   hidden_known=yes|no
#   qr_usable=yes|no                (a join payload can be built:
#                                    found=yes except pure OWE,
#                                    which no standard QR joins, or
#                                    partial with a password read
#                                    but security unknown — best
#                                    effort, caller must warn)
# An empty password is therefore never silently "open": open is
# reported only when the SoftAP config itself says so.

b64() { printf '%s' "$1" | base64 2>/dev/null | tr -d '\n'; }

xml_unescape() {
    printf '%s' "$1" | sed \
        -e 's/&quot;/"/g' -e "s/&apos;/'/g" \
        -e 's/&#34;/"/g' -e 's/&#39;/'"'"'/g' \
        -e 's/&#x22;/"/g' -e 's/&#x27;/'"'"'/g' \
        -e 's/&lt;/</g' -e 's/&gt;/>/g' -e 's/&amp;/\&/g'
}

# Strip exactly one pair of surrounding double quotes, preserving
# any quotes inside the value (L9: never delete every quote).
strip_outer_quotes() {
    _v=$1
    case "$_v" in
        \"*\")
            _v=${_v#\"}
            _v=${_v%\"}
            ;;
    esac
    printf '%s' "$_v"
}

# XML extraction without greedy matching (H8): every '<' becomes a
# newline first, so each element is its own segment and an anchored
# match can only capture that element's own value, even when the
# whole file is one line with many <string> elements.
xml_string() { # file key -> value of first <string name="key">
    tr '<' '\n' < "$1" 2>/dev/null |
        sed -n "s/^string name=\"$2\">\\(.*\\)\$/\\1/p" | head -n 1
}

xml_has_string() { # file key
    tr '<' '\n' < "$1" 2>/dev/null |
        grep -q "^string name=\"$2\">"
}

xml_attr() { # file tag key -> value="..." of <tag name="key" ...>
    tr '<' '\n' < "$1" 2>/dev/null | sed -n \
        -e "s/^$2 name=\"$3\" value=\"\\([^\"]*\\)\".*/\\1/p" \
        -e "s/^$2 value=\"\\([^\"]*\\)\" name=\"$3\".*/\\1/p" |
        head -n 1
}

lower() { printf '%s' "$1" | tr 'ABCDEFGHIJKLMNOPQRSTUVWXYZ' \
    'abcdefghijklmnopqrstuvwxyz'; }

# Map a textual security description to a contract token.
security_from_text() { # text -> token or empty
    _t=$(lower "$1")
    case "$_t" in
        *sae*transition*|*transition*sae*|*wpa2*wpa3*|*wpa3*wpa2*)
            printf 'wpa2-wpa3' ;;
        *sae*|*wpa3*) printf 'wpa3-sae' ;;
        *owe*transition*|*transition*owe*) printf 'owe-transition' ;;
        *owe*) printf 'owe' ;;
        *wpa2*|*rsn*) printf 'wpa2' ;;
        *wep*) printf 'wep' ;;
        *wpa*) printf 'wpa' ;;
        *open*|*none*|*nopass*) printf 'open' ;;
        *) printf '' ;;
    esac
}

# SoftApConfiguration security-type ints (AOSP): 0 open,
# 1 WPA2-PSK, 2 WPA3-SAE transition, 3 WPA3-SAE,
# 4 WPA3-OWE transition, 5 WPA3-OWE.
security_from_int() {
    case "$1" in
        0) printf 'open' ;;
        1) printf 'wpa2' ;;
        2) printf 'wpa2-wpa3' ;;
        3) printf 'wpa3-sae' ;;
        4) printf 'owe-transition' ;;
        5) printf 'owe' ;;
        *) printf '' ;;
    esac
}

hidden_from_text() { # text -> yes|no|empty
    case "$(lower "$1")" in
        true|1|yes) printf 'yes' ;;
        false|0|no) printf 'no' ;;
        *) printf '' ;;
    esac
}

# Result globals; SCORE ranks candidates so a complete config in a
# later source beats a partial one in an earlier source:
#   3 = SSID + known security + password if secured
#   2 = SSID + password, security unknown
#   1 = SSID only
SSID=""; PASS=""; SOURCE="none"; SECURITY="unknown"; HIDDEN="unknown"
SCORE=0; ANY_READABLE=0

consider() { # ssid pass security hidden source score
    [ "$6" -gt "$SCORE" ] || return 0
    SSID=$1; PASS=$2; SECURITY=$3; HIDDEN=$4; SOURCE=$5; SCORE=$6
}

score_of() { # pass security
    case "$2" in
        open|owe|owe-transition) printf '3' ;;
        unknown) [ -n "$1" ] && printf '2' || printf '1' ;;
        *) [ -n "$1" ] && printf '3' || printf '1' ;;
    esac
}

try_xml() { # file (SoftAP store only — caller enforces)
    [ -r "$1" ] || return 1
    ANY_READABLE=1
    _ssid=""; _ssid_key=""
    for _k in SSID ssid Ssid; do
        if xml_has_string "$1" "$_k"; then
            _ssid=$(xml_string "$1" "$_k"); _ssid_key=$_k; break
        fi
    done
    [ -n "$_ssid_key" ] || return 1
    _ssid=$(xml_unescape "$_ssid")
    [ -n "$_ssid" ] || return 1

    _pass=""; _pass_key=""
    for _k in Passphrase passphrase PreSharedKey preSharedKey \
              SaePassword sae_password PSK psk Password password; do
        if xml_has_string "$1" "$_k"; then
            _pass=$(xml_string "$1" "$_k"); _pass_key=$_k; break
        fi
    done
    _pass=$(xml_unescape "$_pass")
    # WifiConfiguration-style files quote SSID and PreSharedKey;
    # SoftApConfiguration-style files store both raw. Strip the
    # quote pair only where that convention is in evidence, so a
    # passphrase that itself begins/ends with a quote survives.
    case "$_pass_key" in
        PreSharedKey|preSharedKey)
            _pass=$(strip_outer_quotes "$_pass")
            _ssid=$(strip_outer_quotes "$_ssid")
            ;;
    esac
    [ -n "$_ssid" ] || return 1

    _sec=""
    for _k in SecurityType securityType security_type; do
        _v=$(xml_attr "$1" int "$_k")
        [ -n "$_v" ] && { _sec=$(security_from_int "$_v"); break; }
        if xml_has_string "$1" "$_k"; then
            _sec=$(security_from_text "$(xml_string "$1" "$_k")")
            [ -n "$_sec" ] && break
        fi
    done
    if [ -z "$_sec" ]; then
        for _k in AllowedKeyManagement KeyMgmt key_mgmt \
                  Security security; do
            if xml_has_string "$1" "$_k"; then
                _sec=$(security_from_text "$(xml_string "$1" "$_k")")
                [ -n "$_sec" ] && break
            fi
        done
    fi
    [ -n "$_sec" ] || _sec="unknown"

    _hid=""
    for _k in HiddenSSID hiddenSSID HiddenSsid hidden_ssid \
              hiddenSsid; do
        _v=$(xml_attr "$1" boolean "$_k")
        [ -n "$_v" ] || _v=$(xml_attr "$1" int "$_k")
        [ -n "$_v" ] || { xml_has_string "$1" "$_k" &&
            _v=$(xml_string "$1" "$_k"); }
        if [ -n "$_v" ]; then
            _hid=$(hidden_from_text "$_v")
            [ -n "$_hid" ] && break
        fi
    done
    [ -n "$_hid" ] || _hid="unknown"

    consider "$_ssid" "$_pass" "$_sec" "$_hid" "$1" \
        "$(score_of "$_pass" "$_sec")"
    [ "$SCORE" -ge 3 ]
}

# hostapd/softap.conf style key=value. Last occurrence wins (as in
# hostapd). Values keep every character except a trailing CR and
# one surrounding quote pair (L9); '=' and '#' inside a value are
# part of the value, and only whole-line comments are skipped.
conf_get() { # file key -> CONF_VALUE, CONF_PRESENT
    CONF_VALUE=""; CONF_PRESENT=0
    _cr=$(printf '\r')
    while IFS= read -r _line || [ -n "$_line" ]; do
        case "$_line" in
            '#'*) continue ;;
            *=*) ;;
            *) continue ;;
        esac
        _k=${_line%%=*}
        # Trim spaces/tabs around the key only, never the value.
        _k=$(printf '%s' "$_k" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
        [ "$_k" = "$2" ] || continue
        _v=${_line#*=}
        _v=${_v%"$_cr"}
        CONF_VALUE=$(strip_outer_quotes "$_v")
        CONF_PRESENT=1
    done < "$1"
}

try_conf() { # file (softap.conf / hostapd.conf only)
    [ -r "$1" ] || return 1
    ANY_READABLE=1
    conf_get "$1" ssid
    [ "$CONF_PRESENT" = 1 ] && [ -n "$CONF_VALUE" ] || return 1
    _ssid=$CONF_VALUE

    _pass=""; _pass_key=""
    for _k in wpa_passphrase sae_password psk passphrase \
              wep_key0; do
        conf_get "$1" "$_k"
        if [ "$CONF_PRESENT" = 1 ]; then
            _pass=$CONF_VALUE; _pass_key=$_k; break
        fi
    done

    conf_get "$1" wpa_key_mgmt; _mgmt=$CONF_VALUE
    conf_get "$1" wpa; _wpa=$CONF_VALUE; _wpa_present=$CONF_PRESENT
    _sec=""
    _m=$(lower "$_mgmt")
    case "$_m" in
        *sae*wpa-psk*|*wpa-psk*sae*) _sec="wpa2-wpa3" ;;
        *sae*) _sec="wpa3-sae" ;;
        *owe*) _sec="owe" ;;
        *wpa-psk*)
            case "$_wpa" in
                1) _sec="wpa" ;;
                *) _sec="wpa2" ;;
            esac ;;
        *none*) _sec="open" ;;
    esac
    if [ -z "$_sec" ]; then
        case "$_wpa" in
            0) _sec="open" ;;
            1) _sec="wpa" ;;
            2) _sec="wpa2" ;;
            3) _sec="wpa2-wpa3" ;;
        esac
    fi
    if [ -z "$_sec" ] && [ "$_pass_key" = "wep_key0" ]; then
        _sec="wep"
    fi
    # No wpa/key-mgmt evidence: a present passphrase means secured
    # with unknown type; no passphrase means unknown, NOT open.
    [ -n "$_sec" ] || _sec="unknown"
    : "${_wpa_present:=0}"

    _hid="unknown"
    conf_get "$1" ignore_broadcast_ssid
    if [ "$CONF_PRESENT" = 1 ]; then
        case "$CONF_VALUE" in
            0) _hid="no" ;;
            1|2) _hid="yes" ;;
        esac
    fi
    if [ "$_hid" = "unknown" ]; then
        for _k in hidden_ssid hiddenSSID hide_ssid; do
            conf_get "$1" "$_k"
            if [ "$CONF_PRESENT" = 1 ]; then
                _h=$(hidden_from_text "$CONF_VALUE")
                [ -n "$_h" ] && { _hid=$_h; break; }
            fi
        done
    fi

    consider "$_ssid" "$_pass" "$_sec" "$_hid" "$1" \
        "$(score_of "$_pass" "$_sec")"
    [ "$SCORE" -ge 3 ]
}

# SoftAP sources only, most authoritative first. Deliberately
# absent: the client saved-network store in either directory.
for _f in \
    /data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml \
    /data/misc/wifi/WifiConfigStoreSoftAp.xml
do
    try_xml "$_f" && break
done
if [ "$SCORE" -lt 3 ]; then
    for _f in \
        /data/misc/wifi/softap.conf \
        /data/misc/wifi/hostapd.conf \
        /data/vendor/wifi/hostapd/hostapd.conf \
        /data/vendor/wifi/softap.conf
    do
        try_conf "$_f" && break
    done
fi

if [ "$SCORE" -eq 0 ]; then
    SSID=""; PASS=""; SOURCE="none"
    SECURITY="unknown"; HIDDEN="unknown"
    FOUND="no"
    if [ "$ANY_READABLE" = 1 ]; then
        REASON="softap-ssid-not-found"
    else
        REASON="softap-config-not-found"
    fi
elif [ "$SCORE" -ge 3 ]; then
    FOUND="yes"; REASON="ok"
else
    FOUND="partial"
    if [ "$SECURITY" = "unknown" ] && [ -z "$PASS" ]; then
        REASON="security-unknown-password-missing"
    elif [ "$SECURITY" = "unknown" ]; then
        REASON="security-unknown"
    else
        REASON="password-missing-for-secured-hotspot"
    fi
fi

case "$SECURITY" in
    open|owe|owe-transition) _pass_known="yes" ;;
    *) [ -n "$PASS" ] && _pass_known="yes" || _pass_known="no" ;;
esac
[ "$SECURITY" = "unknown" ] && _sec_known="no" || _sec_known="yes"
[ "$HIDDEN" = "unknown" ] && _hid_known="no" || _hid_known="yes"
if { [ "$FOUND" = "yes" ] && [ "$SECURITY" != "owe" ]; } ||
   { [ "$FOUND" = "partial" ] && [ -n "$PASS" ]; }; then
    _qr="yes"
else
    _qr="no"
fi

printf 'found=%s\n' "$FOUND"
printf 'source=%s\n' "$SOURCE"
printf 'reason=%s\n' "$REASON"
printf 'ssid_b64=%s\n' "$(b64 "$SSID")"
printf 'password_b64=%s\n' "$(b64 "$PASS")"
printf 'password_present=%s\n' "$([ -n "$PASS" ] && printf yes || printf no)"
printf 'password_known=%s\n' "$_pass_known"
printf 'security=%s\n' "$SECURITY"
printf 'security_known=%s\n' "$_sec_known"
printf 'hidden=%s\n' "$HIDDEN"
printf 'hidden_known=%s\n' "$_hid_known"
printf 'qr_usable=%s\n' "$_qr"
