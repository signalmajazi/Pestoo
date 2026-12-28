package ir.pestoo.myket.data

import android.content.Context

/**
 * Non-secret settings.
 *
 * Nothing here is sensitive: the lock method, whether biometric is enrolled,
 * and the disguise code. The disguise code is not the vault key — it only
 * navigates from the cover screen to the lock — so storing it in plain
 * preferences does not weaken the vault. It still lives in app-private
 * storage that no other app can read.
 */
enum class LockMethod { PIN, PATTERN }

/**
 * How long the vault may stay unlocked after the app leaves the foreground.
 *
 * IMMEDIATE is the default because a vault that can be reopened from recents
 * without a passcode is not a vault.
 */
enum class AutoLockDelay(val millis: Long) {
    IMMEDIATE(0L),
    THIRTY_SECONDS(30_000L),
    ONE_MINUTE(60_000L),
}

enum class DisguiseType(val labelFa: String, val labelEn: String) {
    CALCULATOR("ماشین‌حساب", "Calculator"),
    CALENDAR("تقویم", "Calendar"),
    NOTES("یادداشت", "Notes"),
    FLASHLIGHT("چراغ‌قوه", "Flashlight"),
    TIMER("تایمر", "Timer"),
    GAME("بازی ۲۰۴۸", "2048 game"),
    CLOCK("ساعت جهانی", "World clock"),
    CONVERTER("مبدل واحد", "Unit converter"),
    BATTERY("باتری", "Battery"),
    HIDDEN("آیکون نامرئی", "Invisible icon"),
    COUNTDOWN("زمان‌سنج", "Countdown"),
    DIALER("تلفن", "Dialer"),
    SCIENTIFIC("ماشین‌حساب علمی", "Scientific calculator"),
}

class LockPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("pestoo.settings", Context.MODE_PRIVATE)

    var lockMethod: LockMethod
        get() = if (prefs.getString(KEY_METHOD, null) == LockMethod.PATTERN.name) {
            LockMethod.PATTERN
        } else {
            LockMethod.PIN
        }
        set(value) = prefs.edit().putString(KEY_METHOD, value.name).apply()

    var biometricEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC, false)
        set(value) = prefs.edit().putBoolean(KEY_BIOMETRIC, value).apply()

    var disguiseType: DisguiseType
        get() = runCatching {
            DisguiseType.valueOf(prefs.getString(KEY_DISGUISE_TYPE, null) ?: "")
        }.getOrDefault(DisguiseType.CALCULATOR)
        set(value) = prefs.edit().putString(KEY_DISGUISE_TYPE, value.name).apply()

    var disguiseEnabled: Boolean
        get() = prefs.getBoolean(KEY_DISGUISE_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_DISGUISE_ON, value).apply()

    var disguiseCode: String
        get() = prefs.getString(KEY_DISGUISE_CODE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DISGUISE_CODE, value).apply()

    var autoLockDelay: AutoLockDelay
        get() = runCatching {
            AutoLockDelay.valueOf(prefs.getString(KEY_AUTO_LOCK, null) ?: "")
        }.getOrDefault(AutoLockDelay.IMMEDIATE)
        set(value) = prefs.edit().putString(KEY_AUTO_LOCK, value.name).apply()

    /**
     * Whether Pestoo appears in other apps' share sheets.
     *
     * On by default: sharing a photo from a gallery straight into the vault is
     * the main way files get in. It can be turned off because the share sheet
     * shows the app's name to anyone looking at the phone.
     */
    var shareTargetEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHARE_TARGET, true)
        set(value) = prefs.edit().putBoolean(KEY_SHARE_TARGET, value).apply()

    /**
     * Screenshot allowance, used only to capture store screenshots.
     *
     * While it is on, FLAG_SECURE is lifted so the app can be captured by the
     * screenshot tool. It is deliberately temporary: the vault is visible to
     * any screen recorder during that time, so it switches itself off after
     * [SCREENSHOT_WINDOW_MILLIS].
     */
    var screenshotsAllowed: Boolean
        get() = prefs.getBoolean(KEY_SCREENSHOTS, false)
        set(value) = prefs.edit()
            .putBoolean(KEY_SCREENSHOTS, value)
            .putLong(KEY_SCREENSHOTS_AT, if (value) System.currentTimeMillis() else 0L)
            .apply()

    val screenshotsRemainingMillis: Long
        get() {
            if (!screenshotsAllowed) return 0L
            val allowedAt = prefs.getLong(KEY_SCREENSHOTS_AT, 0L)
            return (allowedAt + SCREENSHOT_WINDOW_MILLIS - System.currentTimeMillis())
                .coerceAtLeast(0L)
        }

    /** Turns the allowance off once its window has passed; true when it did. */
    fun expireScreenshots(): Boolean {
        if (!screenshotsAllowed) return false
        if (screenshotsRemainingMillis > 0L) return false
        screenshotsAllowed = false
        return true
    }

    /**
     * Whether the gallery copy is deleted after a file enters the vault.
     *
     * On by default: a vault that leaves every photo visible in the gallery
     * protects nothing. The old build kept this as screen-local state that
     * reset on every start and defaulted to off, so most users never found it.
     */
    var deleteOriginals: Boolean
        get() = prefs.getBoolean(KEY_DELETE_ORIGINALS, true)
        set(value) = prefs.edit().putBoolean(KEY_DELETE_ORIGINALS, value).apply()

    /** True once the first-run explanation of the above has been shown. */
    var deleteOriginalsHintSeen: Boolean
        get() = prefs.getBoolean(KEY_DELETE_HINT, false)
        set(value) = prefs.edit().putBoolean(KEY_DELETE_HINT, value).apply()

    /** Lock the vault as soon as the phone is shaken. Off by default. */
    var shakeToLock: Boolean
        get() = prefs.getBoolean(KEY_SHAKE_LOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_SHAKE_LOCK, value).apply()

    /** Change the cover screen every time the vault locks. Off by default. */
    var autoRotateDisguise: Boolean
        get() = prefs.getBoolean(KEY_ROTATE_DISGUISE, false)
        set(value) = prefs.edit().putBoolean(KEY_ROTATE_DISGUISE, value).apply()

    /** True once the short first-run tour has been shown in the vault. */
    var tourSeen: Boolean
        get() = prefs.getBoolean(KEY_TOUR_SEEN, false)
        set(value) = prefs.edit().putBoolean(KEY_TOUR_SEEN, value).apply()

    /**
     * Timestamps of recent failed unlock attempts, newest first, capped at
     * [MAX_FAILED_ATTEMPTS]. Only times are stored — never the secret that was
     * tried — so the log is safe to show on the settings screen.
     */
    var failedAttempts: List<Long>
        get() {
            val raw = prefs.getString(KEY_FAILED_ATTEMPTS, null) ?: return emptyList()
            return runCatching {
                val array = org.json.JSONArray(raw)
                (0 until array.length()).mapNotNull { index ->
                    array.optLong(index, 0L).takeIf { it > 0L }
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val trimmed = value.take(MAX_FAILED_ATTEMPTS)
            val array = org.json.JSONArray()
            trimmed.forEach { array.put(it) }
            prefs.edit().putString(KEY_FAILED_ATTEMPTS, array.toString()).apply()
        }

    /** Adds one attempt, newest first, keeping the list bounded. */
    fun recordFailedAttempt(at: Long = System.currentTimeMillis()): List<Long> {
        val next = (listOf(at) + failedAttempts).take(MAX_FAILED_ATTEMPTS)
        failedAttempts = next
        return next
    }

    fun clearFailedAttempts() {
        prefs.edit().remove(KEY_FAILED_ATTEMPTS).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val MAX_FAILED_ATTEMPTS = 20
        const val KEY_METHOD = "lock.method"
        const val KEY_BIOMETRIC = "lock.biometric"
        const val KEY_DISGUISE_ON = "disguise.on"
        const val KEY_DISGUISE_CODE = "disguise.code"
        const val KEY_DISGUISE_TYPE = "disguise.type"
        const val KEY_AUTO_LOCK = "lock.auto.delay"
        const val KEY_SCREENSHOTS = "lock.screenshots"
        const val KEY_SCREENSHOTS_AT = "lock.screenshots.at"
        const val KEY_DELETE_ORIGINALS = "import.delete.originals"
        const val KEY_DELETE_HINT = "import.delete.hint"
        const val KEY_SHARE_TARGET = "share.target"
        const val KEY_SHAKE_LOCK = "lock.shake"
        const val KEY_ROTATE_DISGUISE = "disguise.rotate"
        const val KEY_TOUR_SEEN = "tour.seen"
        const val KEY_FAILED_ATTEMPTS = "lock.failed.attempts"
        const val SCREENSHOT_WINDOW_MILLIS = 10 * 60 * 1000L
    }
}
