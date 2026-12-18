package com.geka.scgkeg

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Optional app privacy lock (v0.3.14, audit fixes M19-M22,
 * L10, L12). Off by default.
 *
 * Secret (PIN or password) is never stored: only a salted
 * PBKDF2-HMAC-SHA256 hash, wrapped with an AndroidKeyStore
 * AES-GCM key when the keystore is available on the device
 * (recorded honestly in lock_keystore).
 *
 * Recovery (M22): setting a secret also generates a shown-once
 * recovery code (80-bit, grouped Crockford base32). Only its
 * salted PBKDF2 hash is stored, deliberately NOT keystore-wrapped
 * so it still works if the keystore key is lost — that is exactly
 * the case it exists for. Resetting with it consumes it and
 * issues a new one. Keystore loss is a distinct state
 * ([SecretState.KEYSTORE_KEY_LOST]), never reported as a wrong
 * PIN, and never silently "repaired" by minting a fresh key
 * (which would make the stored hash permanently undecryptable
 * while looking like a wrong secret).
 *
 * Throttling (L10): consecutive failures escalate — 30 s after
 * the 3rd, doubling per further failure to a 30-minute cap; the
 * counter is NOT reset when a wait is imposed (only success,
 * recovery or disable clears it). Deadlines use
 * [SystemClock.elapsedRealtime] (monotonic), so changing the
 * wall clock cannot shorten a wait, and the remaining wait is
 * capped at the imposed duration so a reboot cannot extend it
 * beyond that duration either (nor clear it: after reboot the
 * full duration is served again).
 *
 * Background safety (M21): [beginAuth]/[completeAuth] plus the
 * onActivity* lifecycle functions form the auth state machine.
 * Backgrounding always stamps the monotonic background time,
 * even mid-authentication, and invalidates the in-flight auth
 * token, so neither a cancelled biometric prompt nor a slow
 * secret verification can unlock the app after a background
 * trip. The UI must drive its overlay from these decisions
 * instead of its own authInProgress/backgroundAt flags.
 *
 * Device credential (M20): the biometric prompt also accepts
 * the phone's screen-lock credential unless the user turns that
 * off ([KEY_DEVICE_CREDENTIAL]). [deviceCredentialDisclosure]
 * is the single source the UI must display, and
 * [promptAuthenticators]/[legacyDeviceCredentialAllowed] the
 * single source it must configure the prompt from, so the
 * disclosure cannot drift from the behaviour.
 *
 * Honest limit: this protects opening the app. It does not encrypt
 * the root engine state under /data/adb/scgkeg-app, and anyone with
 * root on the phone can read or remove those files. Lock settings,
 * hashes and recovery data are excluded from export/import.
 */
object AppLock {

    const val KEY_ENABLED = "lock_enabled"
    const val KEY_TYPE = "lock_secret_type"      // pin | password
    const val KEY_BIOMETRIC = "lock_biometric"
    const val KEY_DEVICE_CREDENTIAL = "lock_device_credential"
    const val KEY_TIMING = "lock_timing"         // immediate|background|timeout1|timeout5|timeout15
    private const val KEY_SALT = "lock_salt"
    private const val KEY_HASH = "lock_hash"
    private const val KEY_WRAP_IV = "lock_wrap_iv"
    private const val KEY_KEYSTORE = "lock_keystore"
    private const val KEY_FAILS = "lock_fail_count"
    private const val KEY_WAIT_UNTIL = "lock_wait_until" // legacy wall-clock, dropped
    private const val KEY_WAIT_UNTIL_ELAPSED = "lock_wait_until_elapsed"
    private const val KEY_WAIT_DURATION = "lock_wait_duration_ms"
    private const val KEY_RECOVERY_SALT = "lock_recovery_salt"
    private const val KEY_RECOVERY_HASH = "lock_recovery_hash"
    private const val KEY_RECOVERY_CREATED = "lock_recovery_created_ms"
    private const val KEY_ALIAS = "scgkeg_lock_wrap"
    private const val ITERATIONS = 120_000

    const val THROTTLE_THRESHOLD = 3
    const val THROTTLE_BASE_SECONDS = 30L
    const val THROTTLE_CAP_SECONDS = 1_800L

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("scgkeg", Context.MODE_PRIVATE)

    fun enabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_ENABLED, false) && hasSecret(p)

    fun hasSecret(p: SharedPreferences): Boolean =
        !p.getString(KEY_HASH, null).isNullOrEmpty()

    fun secretType(p: SharedPreferences): String =
        p.getString(KEY_TYPE, "pin")?.takeIf { it == "password" } ?: "pin"

    fun biometricWanted(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_BIOMETRIC, false)

    /** Phone screen-lock credential accepted by the prompt (M20). */
    fun deviceCredentialWanted(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_DEVICE_CREDENTIAL, true)

    fun timing(p: SharedPreferences): String =
        p.getString(KEY_TIMING, "background")
            ?.takeIf { it in setOf("immediate", "background",
                "timeout1", "timeout5", "timeout15") } ?: "background"

    fun keystoreBacked(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_KEYSTORE, false)

    /** Milliseconds of background time after which to lock. */
    fun graceMs(p: SharedPreferences): Long = graceMsForTiming(timing(p))

    fun graceMsForTiming(timing: String): Long = when (timing) {
        "timeout1" -> 60_000L
        "timeout5" -> 300_000L
        "timeout15" -> 900_000L
        else -> 0L // immediate, background
    }

    /** Format rule shared by set-secret and type-change checks. */
    fun secretMatchesType(type: String, secret: String): Boolean =
        if (type == "password") secret.length >= 6
        else secret.matches(Regex("[0-9]{4,12}"))

    // ---- secret storage -------------------------------------------------

    enum class SecretState {
        NOT_SET, OK, KEYSTORE_KEY_LOST, KEYSTORE_UNAVAILABLE, CORRUPT
    }

    private fun derive(secret: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
    }

    private fun b64Decode(v: String): ByteArray? = try {
        Base64.decode(v, Base64.DEFAULT)
    } catch (_: Exception) { null }

    /**
     * Distinct secret health (M22). KEYSTORE_KEY_LOST means the
     * wrapping key is gone: the correct secret can never verify,
     * and the UI must offer recovery/biometric instead of
     * "wrong PIN". Checking never creates a replacement key.
     */
    fun secretState(p: SharedPreferences): SecretState {
        if (!hasSecret(p)) return SecretState.NOT_SET
        val salt = p.getString(KEY_SALT, null)?.let { b64Decode(it) }
            ?: return SecretState.CORRUPT
        if (salt.isEmpty()) return SecretState.CORRUPT
        val hashB64 = p.getString(KEY_HASH, null)
            ?: return SecretState.CORRUPT
        if (!keystoreBacked(p))
            return if (b64Decode(hashB64) != null) SecretState.OK
            else SecretState.CORRUPT
        val iv = p.getString(KEY_WRAP_IV, null)
            ?: return SecretState.CORRUPT
        return unwrapWithAlias(KEY_ALIAS, iv, hashB64).second
    }

    private fun storedHash(p: SharedPreferences):
            Pair<ByteArray?, SecretState> {
        val hashB64 = p.getString(KEY_HASH, null)
            ?: return null to SecretState.NOT_SET
        if (!keystoreBacked(p)) {
            val raw = b64Decode(hashB64)
            return raw to if (raw != null) SecretState.OK
                else SecretState.CORRUPT
        }
        val iv = p.getString(KEY_WRAP_IV, null)
            ?: return null to SecretState.CORRUPT
        return unwrapWithAlias(KEY_ALIAS, iv, hashB64)
    }

    data class SetSecretResult(
        val saved: Boolean,
        /** Shown-once recovery code; null unless [saved]. The UI
         *  must display it exactly once and never store it. */
        val recoveryCode: String?,
        val keystoreBacked: Boolean,
        val refusal: String? = null
    )

    /**
     * Sets (or replaces) the secret and enables the lock, issuing
     * a fresh recovery code (any previous code stops working).
     * Caller must already have authenticated when a lock existed,
     * except via [resetWithRecovery] which authenticates itself.
     */
    fun setSecret(p: SharedPreferences, type: String, secret: String,
                  biometric: Boolean, timing: String,
                  deviceCredential: Boolean? = null): SetSecretResult {
        val normType = if (type == "password") "password" else "pin"
        if (!secretMatchesType(normType, secret))
            return SetSecretResult(false, null, keystoreBacked(p),
                refusal = "secret-format")
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(secret, salt)
        val wrapped = wrapWithAlias(KEY_ALIAS, hash)
        val e = p.edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_TYPE, normType)
            .putBoolean(KEY_BIOMETRIC, biometric)
            .putBoolean(KEY_DEVICE_CREDENTIAL,
                deviceCredential ?: deviceCredentialWanted(p))
            .putString(KEY_TIMING, timing)
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putInt(KEY_FAILS, 0)
            .remove(KEY_WAIT_UNTIL)
            .remove(KEY_WAIT_UNTIL_ELAPSED)
            .remove(KEY_WAIT_DURATION)
        if (wrapped != null) {
            e.putString(KEY_WRAP_IV, wrapped.first)
                .putString(KEY_HASH, wrapped.second)
                .putBoolean(KEY_KEYSTORE, true)
        } else {
            e.remove(KEY_WRAP_IV)
                .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
                .putBoolean(KEY_KEYSTORE, false)
        }
        val recovery = stageRecoveryCode(e)
        val saved = e.commit()
        if (saved) markLockEnabledWhileUnlocked()
        return SetSecretResult(saved,
            if (saved) recovery else null, wrapped != null,
            refusal = if (saved) null else "prefs-commit-failed")
    }

    /**
     * Persists options without changing the secret. A non-null
     * [type] IS persisted (L12) — but the caller must first check
     * the current secret fits the new type (see
     * [secretMatchesType] against the typed current secret) or
     * supply a new secret via [setSecret]; switching to PIN while
     * the secret contains letters would otherwise make it
     * untypeable on the numeric lock pad.
     */
    fun updateOptions(p: SharedPreferences, biometric: Boolean,
                      timing: String, type: String? = null,
                      deviceCredential: Boolean? = null): Boolean {
        val e = p.edit()
            .putBoolean(KEY_BIOMETRIC, biometric)
            .putString(KEY_TIMING, timing)
        if (type != null)
            e.putString(KEY_TYPE,
                if (type == "password") "password" else "pin")
        if (deviceCredential != null)
            e.putBoolean(KEY_DEVICE_CREDENTIAL, deviceCredential)
        return e.commit()
    }

    /** Caller must already have authenticated. */
    fun disable(p: SharedPreferences): Boolean {
        val ok = p.edit().putBoolean(KEY_ENABLED, false)
            .remove(KEY_SALT).remove(KEY_HASH).remove(KEY_WRAP_IV)
            .remove(KEY_FAILS).remove(KEY_WAIT_UNTIL)
            .remove(KEY_WAIT_UNTIL_ELAPSED).remove(KEY_WAIT_DURATION)
            .remove(KEY_RECOVERY_SALT).remove(KEY_RECOVERY_HASH)
            .remove(KEY_RECOVERY_CREATED)
            .putBoolean(KEY_BIOMETRIC, false)
            .commit()
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry(KEY_ALIAS)
        } catch (_: Exception) { /* already gone */ }
        if (ok) markLockDisabled()
        return ok
    }

    // ---- throttling (L10) ----------------------------------------------

    data class ThrottlePolicy(
        val threshold: Int = THROTTLE_THRESHOLD,
        val baseSeconds: Long = THROTTLE_BASE_SECONDS,
        val capSeconds: Long = THROTTLE_CAP_SECONDS,
        val disclosureKey: String = "lock-throttle-policy",
        val plainText: String =
            "After 3 wrong tries the lock waits 30 seconds, and " +
            "each further wrong try doubles the wait up to " +
            "30 minutes. Changing the phone clock does not " +
            "shorten the wait."
    )

    fun throttlePolicy(): ThrottlePolicy = ThrottlePolicy()

    /** Wait imposed after [fails] consecutive failures. */
    fun waitSecondsForFails(fails: Int): Long {
        if (fails < THROTTLE_THRESHOLD) return 0L
        var wait = THROTTLE_BASE_SECONDS
        repeat(minOf(fails - THROTTLE_THRESHOLD, 10)) {
            wait = minOf(wait * 2, THROTTLE_CAP_SECONDS)
        }
        return minOf(wait, THROTTLE_CAP_SECONDS)
    }

    fun consecutiveFails(p: SharedPreferences): Int =
        p.getInt(KEY_FAILS, 0)

    /**
     * Seconds the user must still wait. Monotonic deadline,
     * capped at the imposed duration (reboot-safe both ways).
     */
    fun waitSeconds(p: SharedPreferences,
                    nowElapsed: Long = SystemClock.elapsedRealtime()):
            Long {
        if (p.contains(KEY_WAIT_UNTIL))
            p.edit().remove(KEY_WAIT_UNTIL).apply() // legacy wall clock
        val until = p.getLong(KEY_WAIT_UNTIL_ELAPSED, 0L)
        if (until <= 0L) return 0L
        val duration = p.getLong(KEY_WAIT_DURATION, 0L)
        val remainingMs = until - nowElapsed
        if (remainingMs <= 0L) {
            // Wait served; failure count stays for escalation.
            p.edit().remove(KEY_WAIT_UNTIL_ELAPSED)
                .remove(KEY_WAIT_DURATION).apply()
            return 0L
        }
        val cappedMs = if (duration > 0) minOf(remainingMs, duration)
            else remainingMs
        return (cappedMs + 999) / 1000
    }

    private fun recordFailure(p: SharedPreferences,
                              nowElapsed: Long): VerifyResult {
        val fails = consecutiveFails(p) + 1
        val wait = waitSecondsForFails(fails)
        val e = p.edit().putInt(KEY_FAILS, fails)
        if (wait > 0) {
            e.putLong(KEY_WAIT_UNTIL_ELAPSED, nowElapsed + wait * 1000)
                .putLong(KEY_WAIT_DURATION, wait * 1000)
        }
        e.commit()
        return VerifyResult(VerifyStatus.WRONG, waitSeconds = wait,
            consecutiveFails = fails,
            nextWaitSeconds = waitSecondsForFails(fails + 1))
    }

    private fun recordSuccess(p: SharedPreferences) {
        p.edit().putInt(KEY_FAILS, 0)
            .remove(KEY_WAIT_UNTIL).remove(KEY_WAIT_UNTIL_ELAPSED)
            .remove(KEY_WAIT_DURATION).commit()
    }

    // ---- verification ----------------------------------------------------

    enum class VerifyStatus {
        SUCCESS, WRONG, WAIT, NOT_SET,
        KEYSTORE_KEY_LOST, KEYSTORE_UNAVAILABLE, CORRUPT,
        NO_RECOVERY_CODE
    }

    data class VerifyResult(
        val status: VerifyStatus,
        val waitSeconds: Long = 0L,
        val consecutiveFails: Int = 0,
        val nextWaitSeconds: Long = 0L
    ) {
        val success: Boolean get() = status == VerifyStatus.SUCCESS
    }

    private fun stateStatus(state: SecretState): VerifyStatus? =
        when (state) {
            SecretState.OK -> null
            SecretState.NOT_SET -> VerifyStatus.NOT_SET
            SecretState.KEYSTORE_KEY_LOST ->
                VerifyStatus.KEYSTORE_KEY_LOST
            SecretState.KEYSTORE_UNAVAILABLE ->
                VerifyStatus.KEYSTORE_UNAVAILABLE
            SecretState.CORRUPT -> VerifyStatus.CORRUPT
        }

    /**
     * Verifies a secret in constant time, with escalating
     * throttling. Keystore loss is reported distinctly and does
     * not count as a wrong guess.
     */
    fun verifyDetailed(p: SharedPreferences, secret: String,
                       nowElapsed: Long = SystemClock.elapsedRealtime()):
            VerifyResult {
        val (stored, state) = storedHash(p)
        stateStatus(state)?.let {
            return VerifyResult(it,
                consecutiveFails = consecutiveFails(p))
        }
        val wait = waitSeconds(p, nowElapsed)
        if (wait > 0) return VerifyResult(VerifyStatus.WAIT,
            waitSeconds = wait, consecutiveFails = consecutiveFails(p),
            nextWaitSeconds =
                waitSecondsForFails(consecutiveFails(p) + 1))
        val salt = p.getString(KEY_SALT, null)?.let { b64Decode(it) }
            ?: return VerifyResult(VerifyStatus.CORRUPT)
        val ok = stored != null &&
            MessageDigest.isEqual(derive(secret, salt), stored)
        return if (ok) {
            recordSuccess(p)
            VerifyResult(VerifyStatus.SUCCESS)
        } else recordFailure(p, nowElapsed)
    }

    fun verify(p: SharedPreferences, secret: String): Boolean =
        verifyDetailed(p, secret).success

    // ---- recovery code (M22) --------------------------------------------

    // Crockford base32: no I, L, O, U to misread.
    private const val RECOVERY_ALPHABET =
        "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val RECOVERY_CODE_LENGTH = 16 // 80 bits

    private fun generateRecoveryPlain(): String {
        val rnd = SecureRandom()
        val sb = StringBuilder(RECOVERY_CODE_LENGTH)
        repeat(RECOVERY_CODE_LENGTH) {
            sb.append(RECOVERY_ALPHABET[rnd.nextInt(32)])
        }
        return sb.toString()
    }

    private fun formatRecovery(plain: String): String =
        plain.chunked(4).joinToString("-")

    /**
     * Normalizes typed input (case, spaces, hyphens, and the
     * usual O/0, I/L/1, U/V confusions). Null if not a code.
     */
    fun normalizeRecoveryCode(input: String): String? {
        val sb = StringBuilder()
        for (c in input.uppercase()) {
            when {
                c == ' ' || c == '-' || c == '\t' -> Unit
                c == 'O' -> sb.append('0')
                c == 'I' || c == 'L' -> sb.append('1')
                c == 'U' -> sb.append('V')
                c in RECOVERY_ALPHABET -> sb.append(c)
                else -> return null
            }
        }
        return sb.toString().takeIf { it.length == RECOVERY_CODE_LENGTH }
    }

    fun isRecoveryCodeFormat(input: String): Boolean =
        normalizeRecoveryCode(input) != null

    /** Stages a fresh code into [e]; returns it formatted. */
    private fun stageRecoveryCode(e: SharedPreferences.Editor): String {
        val plain = generateRecoveryPlain()
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        e.putString(KEY_RECOVERY_SALT,
                Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_RECOVERY_HASH, Base64.encodeToString(
                derive(plain, salt), Base64.NO_WRAP))
            .putLong(KEY_RECOVERY_CREATED, System.currentTimeMillis())
        return formatRecovery(plain)
    }

    fun hasRecoveryCode(p: SharedPreferences): Boolean =
        !p.getString(KEY_RECOVERY_HASH, null).isNullOrEmpty()

    fun recoveryCodeCreatedAtMs(p: SharedPreferences): Long =
        p.getLong(KEY_RECOVERY_CREATED, 0L)

    /**
     * Issues a new recovery code, invalidating the old one.
     * Caller must already have authenticated. Returns the
     * shown-once formatted code, or null if no lock is set or
     * the write failed (old code then remains valid).
     */
    fun regenerateRecoveryCode(p: SharedPreferences): String? {
        if (!hasSecret(p)) return null
        val e = p.edit()
        val code = stageRecoveryCode(e)
        return if (e.commit()) code else null
    }

    /**
     * Verifies a recovery code under the same throttling as the
     * secret. Does not consume it: consumption happens in
     * [resetWithRecovery]/[disableWithRecovery]/
     * [regenerateRecoveryCode], so the UI flow must go through
     * one of those after a successful recovery entry.
     */
    fun verifyRecoveryDetailed(
        p: SharedPreferences, code: String,
        nowElapsed: Long = SystemClock.elapsedRealtime()
    ): VerifyResult {
        val hashB64 = p.getString(KEY_RECOVERY_HASH, null)
            ?: return VerifyResult(VerifyStatus.NO_RECOVERY_CODE)
        val wait = waitSeconds(p, nowElapsed)
        if (wait > 0) return VerifyResult(VerifyStatus.WAIT,
            waitSeconds = wait, consecutiveFails = consecutiveFails(p),
            nextWaitSeconds =
                waitSecondsForFails(consecutiveFails(p) + 1))
        val plain = normalizeRecoveryCode(code)
        val salt = p.getString(KEY_RECOVERY_SALT, null)
            ?.let { b64Decode(it) }
        val stored = b64Decode(hashB64)
        val ok = plain != null && salt != null && stored != null &&
            MessageDigest.isEqual(derive(plain, salt), stored)
        return if (ok) {
            recordSuccess(p)
            VerifyResult(VerifyStatus.SUCCESS)
        } else recordFailure(p, nowElapsed)
    }

    data class ResetResult(
        val verify: VerifyResult,
        val set: SetSecretResult?
    ) {
        val success: Boolean get() = set?.saved == true
    }

    /**
     * Forgotten-secret / lost-keystore path: verifies the
     * recovery code, then sets the new secret, which consumes
     * the code and issues a fresh shown-once one in the result.
     */
    fun resetWithRecovery(p: SharedPreferences, code: String,
                          type: String, newSecret: String,
                          biometric: Boolean, timing: String,
                          deviceCredential: Boolean? = null):
            ResetResult {
        val v = verifyRecoveryDetailed(p, code)
        if (!v.success) return ResetResult(v, null)
        val set = setSecret(p, type, newSecret, biometric, timing,
            deviceCredential)
        return ResetResult(v, set)
    }

    /** Recovery-verified disable; consumes the code with the lock. */
    fun disableWithRecovery(p: SharedPreferences, code: String):
            VerifyResult {
        val v = verifyRecoveryDetailed(p, code)
        if (!v.success) return v
        return if (disable(p)) v
        else VerifyResult(VerifyStatus.CORRUPT)
    }

    // ---- device-credential disclosure (M20) -----------------------------

    data class DeviceCredentialDisclosure(
        val apiLevel: Int,
        val deviceCredentialAllowed: Boolean,
        val weakBiometricAllowed: Boolean,
        val strongBiometricRequired: Boolean,
        val canAuthorizeLockChanges: Boolean,
        val disclosureKey: String,
        val plainText: String
    )

    /**
     * What the prompt really accepts, for display on the lock
     * card (not only in FAQ). Configure the prompt from
     * [promptAuthenticators]/[legacyDeviceCredentialAllowed] so
     * this stays true.
     */
    fun deviceCredentialDisclosure(p: SharedPreferences? = null):
            DeviceCredentialDisclosure {
        val wanted = p?.let { deviceCredentialWanted(it) } ?: true
        val api = Build.VERSION.SDK_INT
        val deviceCred = wanted && api >= 29
        val text = when {
            api < 28 ->
                "Biometric unlock needs Android 9 or newer on " +
                "this phone; only the app PIN or password opens it."
            api == 28 ->
                "Fingerprint or face here is weak biometric. The " +
                "phone screen-lock code is not accepted by this " +
                "prompt on Android 9."
            !wanted ->
                "Fingerprint or face here is weak biometric. The " +
                "phone screen-lock code is not accepted, because " +
                "you turned that off; changing or disabling this " +
                "lock needs the app PIN or password, or biometric."
            else ->
                "Fingerprint or face here is weak biometric, and " +
                "the prompt also accepts this phone's screen-lock " +
                "PIN, pattern or password. Anyone who knows the " +
                "phone unlock code can open SCGKEG and can also " +
                "change or disable this lock without the app PIN " +
                "or password."
        }
        return DeviceCredentialDisclosure(
            apiLevel = api,
            deviceCredentialAllowed = deviceCred,
            weakBiometricAllowed = api >= 28,
            strongBiometricRequired = false,
            canAuthorizeLockChanges = deviceCred,
            disclosureKey = "lock-device-credential-disclosure",
            plainText = text)
    }

    /** Authenticator mask for API 30+; null below that. */
    fun promptAuthenticators(p: SharedPreferences): Int? {
        if (Build.VERSION.SDK_INT < 30) return null
        val weak = android.hardware.biometrics.BiometricManager
            .Authenticators.BIOMETRIC_WEAK
        return if (deviceCredentialWanted(p))
            weak or android.hardware.biometrics.BiometricManager
                .Authenticators.DEVICE_CREDENTIAL
        else weak
    }

    /** setDeviceCredentialAllowed value for API 29. */
    fun legacyDeviceCredentialAllowed(p: SharedPreferences): Boolean =
        Build.VERSION.SDK_INT == 29 && deviceCredentialWanted(p)

    /**
     * A negative button is required when the prompt cannot fall
     * back to the device credential, and forbidden when it can.
     */
    fun promptNeedsNegativeButton(p: SharedPreferences): Boolean =
        !deviceCredentialDisclosure(p).deviceCredentialAllowed

    /**
     * Framework biometric availability, honestly: API 28+ for
     * BiometricPrompt; BiometricManager.canAuthenticate on 29+;
     * feature flags as the 28 fallback. Returns a reason key when
     * unavailable, null when a prompt can be shown.
     */
    fun biometricUnavailableReason(context: Context): String? =
        biometricUnavailableReason(context, null)

    /**
     * As above, but when [p] allows the device credential the
     * check asks about the exact authenticator set the prompt
     * will use, so a phone with a screen lock but no enrolled
     * biometric is not reported as having no prompt at all.
     */
    fun biometricUnavailableReason(context: Context,
                                   p: SharedPreferences?): String? {
        if (Build.VERSION.SDK_INT < 28)
            return "Biometric unlock needs Android 9 or newer on this phone."
        if (Build.VERSION.SDK_INT >= 29) {
            return try {
                val bm = context.getSystemService(
                    android.hardware.biometrics.BiometricManager::class.java)
                val result = if (Build.VERSION.SDK_INT >= 30 && p != null)
                    bm?.canAuthenticate(promptAuthenticators(p) ?: 0)
                else bm?.canAuthenticate()
                when (result) {
                    android.hardware.biometrics.BiometricManager
                        .BIOMETRIC_SUCCESS -> null
                    android.hardware.biometrics.BiometricManager
                        .BIOMETRIC_ERROR_NONE_ENROLLED ->
                        "No fingerprint or face is enrolled on this phone yet."
                    android.hardware.biometrics.BiometricManager
                        .BIOMETRIC_ERROR_NO_HARDWARE ->
                        "This phone has no fingerprint or face hardware."
                    else -> "Biometric unlock is not available right now."
                }
            } catch (_: Exception) {
                "Biometric unlock is not available right now."
            }
        }
        val pm = context.packageManager
        val has = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ||
            pm.hasSystemFeature("android.hardware.biometrics.face")
        return if (has) null
        else "This phone has no fingerprint or face hardware."
    }

    // ---- auth state machine (M21) ---------------------------------------
    //
    // The UI owns only the overlay view; every lock/unlock decision
    // comes from here. Rules that close the audit holes:
    //  * onActivityStop always stamps background time, even while
    //    authenticating, and invalidates the auth token.
    //  * completeAuth with an invalidated/stale token, or while
    //    backgrounded, never unlocks and never authorizes a change.
    //  * A biometric prompt pausing the activity is not
    //    backgrounding; onStop is. Secret entry pausing under
    //    "immediate" timing does lock and invalidate.
    //  * Activity recreation locks (when enabled).

    enum class AuthPurpose { UNLOCK, AUTHORIZE_CHANGE }
    enum class AuthKind { BIOMETRIC_PROMPT, SECRET_ENTRY }
    enum class LockPhase { LOCKED, UNLOCKED, AUTHENTICATING }

    data class AuthSnapshot(
        val phase: LockPhase,
        val coverRequired: Boolean,
        val lockedByBackground: Boolean,
        val authenticating: Boolean,
        val authInvalidatedByBackground: Boolean,
        val backgroundSinceElapsed: Long?
    )

    data class LockDecision(
        val showLock: Boolean,
        val hideLock: Boolean,
        val reason: String,
        val awayMs: Long = 0L,
        val phase: LockPhase
    )

    data class AuthCompletion(
        val accepted: Boolean,
        val authorizedChange: Boolean,
        val showLock: Boolean,
        val hideLock: Boolean,
        val reason: String
    )

    private val stateLock = Any()
    private var phase: LockPhase = LockPhase.UNLOCKED
    private var phaseBeforeAuth: LockPhase = LockPhase.UNLOCKED
    private var coverRequired = false
    private var lockedByBackground = false
    private var activeToken: Long? = null
    private var activePurpose: AuthPurpose? = null
    private var activeKind: AuthKind? = null
    private var authInvalidated = false
    private var tokenCounter = 0L
    private var backgroundSinceElapsed: Long? = null
    private var suppressNextBackground = false

    fun authSnapshot(): AuthSnapshot = synchronized(stateLock) {
        AuthSnapshot(phase, coverRequired, lockedByBackground,
            activeToken != null, authInvalidated,
            backgroundSinceElapsed)
    }

    fun isCoverRequired(): Boolean = synchronized(stateLock) {
        coverRequired
    }

    /** Call from onCreate; recreation locks when enabled. */
    fun onActivityCreated(p: SharedPreferences,
                          nowElapsed: Long =
                              SystemClock.elapsedRealtime()):
            LockDecision = onActivityCreated(enabled(p), nowElapsed)

    fun onActivityCreated(lockEnabled: Boolean,
                          nowElapsed: Long =
                              SystemClock.elapsedRealtime()):
            LockDecision = synchronized(stateLock) {
        activeToken = null; activePurpose = null; activeKind = null
        authInvalidated = false
        backgroundSinceElapsed = null
        suppressNextBackground = false
        lockedByBackground = false
        if (lockEnabled) {
            phase = LockPhase.LOCKED; coverRequired = true
            LockDecision(true, false, "created-locked", phase = phase)
        } else {
            phase = LockPhase.UNLOCKED; coverRequired = false
            LockDecision(false, true, "lock-disabled", phase = phase)
        }
    }

    /**
     * Call from onPause. Only "immediate" timing locks here, and
     * never for a biometric prompt's own pause.
     */
    fun onActivityPause(p: SharedPreferences,
                        nowElapsed: Long = SystemClock.elapsedRealtime()):
            LockDecision =
        onActivityPause(enabled(p), timing(p), nowElapsed)

    fun onActivityPause(lockEnabled: Boolean, timing: String,
                        nowElapsed: Long = SystemClock.elapsedRealtime()):
            LockDecision = synchronized(stateLock) {
        if (!lockEnabled)
            return@synchronized LockDecision(false, true,
                "lock-disabled", phase = phase)
        if (activeToken != null &&
            activeKind == AuthKind.BIOMETRIC_PROMPT &&
            !authInvalidated)
            return@synchronized LockDecision(false, false,
                "auth-prompt-pause", phase = phase)
        if (timing == "immediate" && phase != LockPhase.LOCKED) {
            if (activeToken != null) authInvalidated = true
            phase = LockPhase.LOCKED
            coverRequired = true
            lockedByBackground = false
            return@synchronized LockDecision(true, false,
                "immediate-pause", phase = phase)
        }
        LockDecision(coverRequired, false, "pause", phase = phase)
    }

    /**
     * Call from onStop. Always stamps background time — including
     * mid-authentication (the M21 hole) — invalidates any auth
     * token, and covers the UI for the recents snapshot.
     */
    fun onActivityStop(p: SharedPreferences,
                       nowElapsed: Long = SystemClock.elapsedRealtime()):
            LockDecision =
        onActivityStop(enabled(p), timing(p), nowElapsed)

    fun onActivityStop(lockEnabled: Boolean, timing: String,
                       nowElapsed: Long = SystemClock.elapsedRealtime()):
            LockDecision = synchronized(stateLock) {
        if (!lockEnabled) {
            backgroundSinceElapsed = null
            return@synchronized LockDecision(false, true,
                "lock-disabled", phase = phase)
        }
        backgroundSinceElapsed = nowElapsed
        if (activeToken != null) authInvalidated = true
        val wasUnlocked = phase == LockPhase.UNLOCKED ||
            (phase == LockPhase.AUTHENTICATING &&
                phaseBeforeAuth == LockPhase.UNLOCKED)
        lockedByBackground = wasUnlocked
        coverRequired = true
        if (wasUnlocked && graceMsForTiming(timing) == 0L &&
            phase == LockPhase.UNLOCKED)
            phase = LockPhase.LOCKED
        LockDecision(true, false,
            if (authInvalidated) "background-during-auth"
            else "background-cover", phase = phase)
    }

    /**
     * Call from onResume. Decides show/hide from the monotonic
     * background stamp and the timing grace; an auth that was
     * backgrounded is cancelled here, never completed.
     */
    fun onActivityForeground(p: SharedPreferences,
                             nowElapsed: Long =
                                 SystemClock.elapsedRealtime()):
            LockDecision =
        onActivityForeground(enabled(p), timing(p), nowElapsed)

    fun onActivityForeground(lockEnabled: Boolean, timing: String,
                             nowElapsed: Long =
                                 SystemClock.elapsedRealtime()):
            LockDecision = synchronized(stateLock) {
        if (!lockEnabled) {
            phase = LockPhase.UNLOCKED; coverRequired = false
            backgroundSinceElapsed = null
            suppressNextBackground = false
            return@synchronized LockDecision(false, true,
                "lock-disabled", phase = phase)
        }
        val since = backgroundSinceElapsed
        val away = if (since != null) maxOf(0L, nowElapsed - since)
            else 0L
        if (activeToken != null && !authInvalidated && since == null)
            return@synchronized LockDecision(false, false,
                "auth-in-progress", away, phase)
        backgroundSinceElapsed = null
        val grace = graceMsForTiming(timing)
        val wasUnlocked = phase == LockPhase.UNLOCKED ||
            (phase == LockPhase.AUTHENTICATING &&
                phaseBeforeAuth == LockPhase.UNLOCKED)
        if (suppressNextBackground) {
            suppressNextBackground = false
            activeToken = null; activePurpose = null; activeKind = null
            authInvalidated = false
            return@synchronized if (wasUnlocked) {
                phase = LockPhase.UNLOCKED; coverRequired = false
                lockedByBackground = false
                LockDecision(false, true, "suppressed-return",
                    away, phase)
            } else {
                phase = LockPhase.LOCKED; coverRequired = true
                LockDecision(true, false, "suppressed-return-locked",
                    away, phase)
            }
        }
        if (since == null) {
            // Resume from pause only; no background trip.
            return@synchronized when (phase) {
                LockPhase.LOCKED -> LockDecision(true, false,
                    "resume-locked", away, phase)
                LockPhase.UNLOCKED -> {
                    coverRequired = false
                    LockDecision(false, true, "resume-unlocked",
                        away, phase)
                }
                LockPhase.AUTHENTICATING -> LockDecision(false,
                    false, "auth-in-progress", away, phase)
            }
        }
        // Returned from background: any in-flight auth is dead.
        val authWasInvalidated = activeToken != null && authInvalidated
        activeToken = null; activePurpose = null; activeKind = null
        authInvalidated = false
        when {
            !wasUnlocked -> {
                phase = LockPhase.LOCKED; coverRequired = true
                LockDecision(true, false,
                    if (authWasInvalidated) "auth-backgrounded"
                    else "return-locked", away, phase)
            }
            grace > 0 && away < grace -> {
                phase = LockPhase.UNLOCKED; coverRequired = false
                lockedByBackground = false
                LockDecision(false, true,
                    if (authWasInvalidated)
                        "within-grace-auth-cancelled"
                    else "within-grace", away, phase)
            }
            else -> {
                phase = LockPhase.LOCKED; coverRequired = true
                lockedByBackground = false
                LockDecision(true, false, "grace-expired",
                    away, phase)
            }
        }
    }

    /**
     * Starts an authentication attempt and returns its token, or
     * null if one is already in flight. The token must be handed
     * to [completeAuth]/[cancelAuth]; results without the current
     * token are ignored.
     */
    fun beginAuth(purpose: AuthPurpose, kind: AuthKind): Long? =
        synchronized(stateLock) {
            if (activeToken != null) return@synchronized null
            val token = ++tokenCounter
            phaseBeforeAuth = if (phase == LockPhase.AUTHENTICATING)
                LockPhase.LOCKED else phase
            phase = LockPhase.AUTHENTICATING
            activeToken = token
            activePurpose = purpose
            activeKind = kind
            authInvalidated = false
            token
        }

    /**
     * Completes an attempt. Rejected (never unlocks, never
     * authorizes) if the token is stale, was invalidated by
     * backgrounding, or the app is currently backgrounded; the
     * foreground decision then settles the phase.
     */
    fun completeAuth(token: Long, success: Boolean): AuthCompletion =
        synchronized(stateLock) {
            if (token != activeToken)
                return@synchronized AuthCompletion(false, false,
                    coverRequired, false, "stale-token")
            if (authInvalidated || backgroundSinceElapsed != null)
                return@synchronized AuthCompletion(false, false,
                    true, false, "backgrounded-during-auth")
            val purpose = activePurpose
            activeToken = null; activePurpose = null; activeKind = null
            authInvalidated = false
            if (success) {
                phase = LockPhase.UNLOCKED
                coverRequired = false
                lockedByBackground = false
                AuthCompletion(true,
                    purpose == AuthPurpose.AUTHORIZE_CHANGE,
                    false, true, "authenticated")
            } else {
                phase = phaseBeforeAuth
                coverRequired = phase == LockPhase.LOCKED
                AuthCompletion(false, false, coverRequired,
                    !coverRequired, "auth-failed-or-cancelled")
            }
        }

    fun cancelAuth(token: Long): AuthCompletion =
        completeAuth(token, success = false)

    /**
     * One background trip (e.g. the system document picker) does
     * not relock. Set immediately before launching it; the stamp
     * is still recorded and the cover still shows in recents.
     */
    fun suppressNextBackground() {
        synchronized(stateLock) { suppressNextBackground = true }
    }

    fun markLockDisabled() {
        synchronized(stateLock) {
            phase = LockPhase.UNLOCKED
            coverRequired = false
            lockedByBackground = false
            activeToken = null; activePurpose = null; activeKind = null
            authInvalidated = false
            backgroundSinceElapsed = null
        }
    }

    fun markLockEnabledWhileUnlocked() {
        synchronized(stateLock) {
            if (phase != LockPhase.LOCKED) {
                phase = LockPhase.UNLOCKED
                coverRequired = false
            }
        }
    }
}

// ---- keystore helpers (shared with SecretVault) -------------------------

private fun keystoreLookup(alias: String):
        Pair<SecretKey?, AppLock.SecretState> = try {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val entry = ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
    if (entry == null) null to AppLock.SecretState.KEYSTORE_KEY_LOST
    else entry.secretKey to AppLock.SecretState.OK
} catch (_: Exception) {
    null to AppLock.SecretState.KEYSTORE_UNAVAILABLE
}

private fun keystoreCreate(alias: String): SecretKey? = try {
    val gen = KeyGenerator.getInstance(
        KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    gen.init(KeyGenParameterSpec.Builder(alias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build())
    gen.generateKey()
} catch (_: Exception) { null }

/** Wraps with the existing key, creating it only if absent. */
private fun wrapWithAlias(alias: String, plain: ByteArray):
        Pair<String, String>? {
    val (existing, _) = keystoreLookup(alias)
    val key = existing ?: keystoreCreate(alias) ?: return null
    return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        Base64.encodeToString(cipher.iv, Base64.NO_WRAP) to
            Base64.encodeToString(cipher.doFinal(plain),
                Base64.NO_WRAP)
    } catch (_: Exception) { null }
}

/**
 * Unwraps with the EXISTING key only. Absence is reported as
 * KEYSTORE_KEY_LOST and no replacement key is created, so loss
 * can never masquerade as a wrong secret (M22).
 */
private fun unwrapWithAlias(alias: String, ivB64: String, ctB64: String):
        Pair<ByteArray?, AppLock.SecretState> {
    val (key, state) = keystoreLookup(alias)
    if (key == null) return null to state
    val iv = try { Base64.decode(ivB64, Base64.DEFAULT) }
        catch (_: Exception) {
            return null to AppLock.SecretState.CORRUPT
        }
    val ct = try { Base64.decode(ctB64, Base64.DEFAULT) }
        catch (_: Exception) {
            return null to AppLock.SecretState.CORRUPT
        }
    return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(128, iv))
        cipher.doFinal(ct) to AppLock.SecretState.OK
    } catch (_: AEADBadTagException) {
        // Key present but not the key that wrapped this data.
        null to AppLock.SecretState.CORRUPT
    } catch (_: Exception) {
        null to AppLock.SecretState.KEYSTORE_UNAVAILABLE
    }
}

/**
 * Keystore-wrapped storage for app secrets that are not the lock
 * secret — currently the Wi-Fi hotspot password (M19), which was
 * plaintext in prefs. Uses its own keystore alias, so disabling
 * the privacy lock does not destroy it, and it is excluded from
 * export/import like the lock data.
 *
 * [store] never falls back to plaintext: if the keystore is
 * unavailable it returns false and leaves any previous value
 * untouched, so the UI can say honestly that the password was
 * not saved encrypted. [read] still returns a legacy plaintext
 * value so the UI can migrate it with [migratePlaintext] and
 * then stop reading plaintext.
 */
object SecretVault {

    private const val KEY_ALIAS = "scgkeg_secret_vault"

    private fun ivKey(key: String) = key + "_vault_iv"
    private fun ctKey(key: String) = key + "_vault_ct"

    fun isWrapped(p: SharedPreferences, key: String): Boolean =
        !p.getString(ctKey(key), null).isNullOrEmpty()

    fun hasPlaintext(p: SharedPreferences, key: String): Boolean =
        p.contains(key)

    fun state(p: SharedPreferences, key: String):
            AppLock.SecretState {
        val ct = p.getString(ctKey(key), null)
            ?: return AppLock.SecretState.NOT_SET
        val iv = p.getString(ivKey(key), null)
            ?: return AppLock.SecretState.CORRUPT
        return unwrapWithAlias(KEY_ALIAS, iv, ct).second
    }

    /** Stores [value] wrapped and removes any plaintext copy. */
    fun store(p: SharedPreferences, key: String, value: String):
            Boolean {
        if (value.isEmpty()) return clear(p, key)
        val wrapped = wrapWithAlias(KEY_ALIAS,
            value.toByteArray(Charsets.UTF_8)) ?: return false
        return p.edit()
            .putString(ivKey(key), wrapped.first)
            .putString(ctKey(key), wrapped.second)
            .remove(key)
            .commit()
    }

    /**
     * Wrapped value if present; legacy plaintext if that is all
     * there is (caller should migrate); null if absent or the
     * vault key is lost/corrupt (see [state]).
     */
    fun read(p: SharedPreferences, key: String): String? {
        val ct = p.getString(ctKey(key), null)
        if (ct != null) {
            val iv = p.getString(ivKey(key), null) ?: return null
            val (plain, _) = unwrapWithAlias(KEY_ALIAS, iv, ct)
            return plain?.toString(Charsets.UTF_8)
        }
        return p.getString(key, null)
    }

    /**
     * Moves a legacy plaintext value into the vault. True when
     * no plaintext remains afterwards.
     */
    fun migratePlaintext(p: SharedPreferences, key: String): Boolean {
        val plain = p.getString(key, null) ?: return true
        if (plain.isEmpty()) {
            p.edit().remove(key).commit()
            return true
        }
        return store(p, key, plain)
    }

    fun clear(p: SharedPreferences, key: String): Boolean =
        p.edit().remove(key).remove(ivKey(key)).remove(ctKey(key))
            .commit()
}
