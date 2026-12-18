package com.geka.scgkeg

import android.graphics.Bitmap
import android.graphics.Color
import io.nayuki.qrcodegen.QrCode

/**
 * Offline QR generation for the Portal page (v0.3.14, audit fix
 * M18): a Wi-Fi join QR and a registration-page QR, side by side.
 * One QR carries one payload only — the join QR cannot also open
 * the registration URL, which is why there are two.
 *
 * Encoder: Nayuki QR Code generator (MIT, vendored under
 * io.nayuki.qrcodegen, see THIRD_PARTY_NOTICES). Rendering is ours:
 * black on white always (never themed), 4-module quiet zone,
 * integer pixels per module so edges stay sharp for scanning.
 * No network is involved; both codes work with the guest's
 * internet blocked, because the registration page is served by
 * this phone on the hotspot itself.
 *
 * Security honesty (M18): the payload type comes from the actual
 * hotspot security, never from "password empty means open". A
 * secured (or unknown-security) network with no password yields
 * NO payload — the UI must say the password is missing instead of
 * showing an open-network code for a secured hotspot. Pure
 * WPA3-SAE emits T:SAE; a WPA2/WPA3 transition hotspot emits
 * T:WPA, which every scanner can join (the AP still accepts
 * WPA2-PSK), while T:SAE would lock out WPA2-only guests.
 * A hidden SSID emits H:true.
 */
object Qr {

    enum class WifiSecurity {
        OPEN, WPA, WPA2, WPA2_WPA3, WPA3_SAE, WEP,
        OWE, OWE_TRANSITION, UNKNOWN;

        val needsPassword: Boolean
            get() = this == WPA || this == WPA2 || this == WPA2_WPA3 ||
                this == WPA3_SAE || this == WEP

        /** Stable token for prefs, matching hotspot_config.sh. */
        fun token(): String = when (this) {
            OPEN -> "open"
            WPA -> "wpa"
            WPA2 -> "wpa2"
            WPA2_WPA3 -> "wpa2-wpa3"
            WPA3_SAE -> "wpa3-sae"
            WEP -> "wep"
            OWE -> "owe"
            OWE_TRANSITION -> "owe-transition"
            UNKNOWN -> "unknown"
        }

        companion object {
            /**
             * Parses the hotspot_config.sh `security=` token (and
             * common spellings from a manual UI selector). Anything
             * unrecognized is UNKNOWN — never guessed as open.
             */
            fun parse(token: String?): WifiSecurity =
                when (token?.trim()?.lowercase()?.replace('_', '-')) {
                    "open", "nopass", "none" -> OPEN
                    "wpa" -> WPA
                    "wpa2", "wpa2-psk", "rsn" -> WPA2
                    "wpa2-wpa3", "wpa3-sae-transition",
                    "sae-transition", "transition" -> WPA2_WPA3
                    "wpa3-sae", "wpa3", "sae" -> WPA3_SAE
                    "wep" -> WEP
                    "owe" -> OWE
                    "owe-transition" -> OWE_TRANSITION
                    else -> UNKNOWN
                }
        }
    }

    /**
     * Result of building a join payload. [payload] is null when no
     * honest payload exists; [refusal] then holds a stable key the
     * UI translates. [exact] is false for best-effort payloads
     * (unknown security with a password, unknown hidden state,
     * transition/OWE-transition compatibility payloads) so the UI
     * can warn instead of claiming certainty. [warnings] holds
     * stable keys for non-fatal oddities.
     */
    data class WifiPayloadResult(
        val payload: String?,
        val security: WifiSecurity,
        val hidden: Boolean?,
        val exact: Boolean,
        val refusal: String? = null,
        val warnings: List<String> = emptyList()
    )

    /** Escape the characters that are structural in a WIFI: payload. */
    fun escapeWifi(value: String): String {
        val sb = StringBuilder()
        for (c in value) {
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"')
                sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }

    /**
     * Standard Wi-Fi join payload for a known security type.
     * Anyone who scans it learns the password — the UI says so in
     * plain language next to the code.
     *
     * [hidden] is nullable: null means "not detectable", which
     * omits H:true and marks the result inexact rather than
     * asserting the SSID is broadcast.
     */
    fun wifiPayloadResult(
        ssid: String,
        password: String,
        security: WifiSecurity,
        hidden: Boolean? = null
    ): WifiPayloadResult {
        val warnings = mutableListOf<String>()
        if (ssid.isEmpty())
            return WifiPayloadResult(null, security, hidden,
                exact = false, refusal = "ssid-empty")
        if (security.needsPassword && password.isEmpty())
            return WifiPayloadResult(null, security, hidden,
                exact = false, refusal = "secured-password-missing")
        if (security == WifiSecurity.UNKNOWN && password.isEmpty())
            return WifiPayloadResult(null, security, hidden,
                exact = false,
                refusal = "security-unknown-password-missing")
        if (security == WifiSecurity.OWE)
            return WifiPayloadResult(null, security, hidden,
                exact = false, refusal = "owe-unsupported")

        val type: String
        var exact = hidden != null
        when (security) {
            WifiSecurity.OPEN, WifiSecurity.OWE_TRANSITION -> {
                type = "nopass"
                if (password.isNotEmpty())
                    warnings += "password-ignored-open-network"
                if (security == WifiSecurity.OWE_TRANSITION) {
                    // Joins the open side of the transition pair.
                    exact = false
                    warnings += "owe-transition-open-side"
                }
            }
            WifiSecurity.WPA3_SAE -> type = "SAE"
            WifiSecurity.WEP -> type = "WEP"
            WifiSecurity.WPA, WifiSecurity.WPA2 -> type = "WPA"
            WifiSecurity.WPA2_WPA3 -> {
                // Compatibility payload: transition APs accept
                // WPA2-PSK from every guest, SAE only from some.
                type = "WPA"
                warnings += "transition-uses-wpa2-payload"
            }
            WifiSecurity.UNKNOWN -> {
                // Password present, type unreadable: WPA is the
                // best effort, but a WPA3-only hotspot may refuse
                // it. Never claim this is exact.
                type = "WPA"
                exact = false
                warnings += "security-unknown-best-effort"
            }
            WifiSecurity.OWE -> type = "nopass" // refused above
        }
        if ((security == WifiSecurity.WPA2 ||
                security == WifiSecurity.WPA2_WPA3 ||
                security == WifiSecurity.WPA3_SAE) &&
            password.length !in 8..63 &&
            !(password.length == 64 &&
                password.all { it in '0'..'9' || it in 'a'..'f' ||
                    it in 'A'..'F' }))
            warnings += "password-length-unusual"

        val sb = StringBuilder("WIFI:T:").append(type)
            .append(";S:").append(escapeWifi(ssid)).append(';')
        if (type != "nopass")
            sb.append("P:").append(escapeWifi(password)).append(';')
        if (hidden == true) sb.append("H:true;")
        sb.append(';')
        return WifiPayloadResult(sb.toString(), security, hidden,
            exact, warnings = warnings)
    }

    /**
     * Convenience payload or null when no honest payload exists.
     * Callers that can show a reason should use [wifiPayloadResult]
     * and surface its refusal/warnings.
     */
    fun wifiPayload(
        ssid: String,
        password: String,
        security: WifiSecurity = WifiSecurity.UNKNOWN,
        hidden: Boolean? = null
    ): String? = wifiPayloadResult(ssid, password, security, hidden)
        .payload

    fun registrationUrl(gateway: String): String =
        "http://$gateway/cgi-bin/register"

    /**
     * Renders [payload] as a square bitmap of about [targetPx]
     * pixels (exact size is a whole number of pixels per module).
     * Returns null if the payload cannot be encoded.
     */
    fun bitmap(payload: String, targetPx: Int): Bitmap? {
        if (payload.isBlank()) return null
        val qr = try {
            QrCode.encodeText(payload, QrCode.Ecc.MEDIUM)
        } catch (_: Exception) {
            return null
        }
        val border = 4
        val modules = qr.size + border * 2
        val scale = maxOf(1, targetPx / modules)
        val size = modules * scale
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        for (y in 0 until qr.size) {
            for (x in 0 until qr.size) {
                if (!qr.getModule(x, y)) continue
                val px = (x + border) * scale
                val py = (y + border) * scale
                for (dy in 0 until scale)
                    for (dx in 0 until scale)
                        bmp.setPixel(px + dx, py + dy, Color.BLACK)
            }
        }
        return bmp
    }
}
