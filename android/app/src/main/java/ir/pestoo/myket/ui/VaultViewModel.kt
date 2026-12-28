package ir.pestoo.myket.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ir.pestoo.myket.IncomingPackage
import ir.pestoo.myket.crypto.BiometricGate
import ir.pestoo.myket.data.DisguiseType
import ir.pestoo.myket.data.FileKind
import ir.pestoo.myket.data.AutoLockDelay
import ir.pestoo.myket.data.LauncherIcons
import ir.pestoo.myket.data.LockMethod
import ir.pestoo.myket.data.LockPrefs
import ir.pestoo.myket.data.Scope
import ir.pestoo.myket.data.ShareTargets
import ir.pestoo.myket.data.SortKey
import ir.pestoo.myket.data.VaultFile
import ir.pestoo.myket.data.VaultFolder
import ir.pestoo.myket.data.VaultRepository
import ir.pestoo.myket.data.normalizeDigitsToAscii
import ir.pestoo.myket.data.BackupPackage
import ir.pestoo.myket.data.exportBackup
import ir.pestoo.myket.data.restoreBackup
import ir.pestoo.myket.data.exportToCache
import ir.pestoo.myket.data.importFrom
import ir.pestoo.myket.i18n.AppLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

sealed interface Stage {
    data object Loading : Stage
    data object Onboarding : Stage
    data object Setup : Stage
    data object ShowRecovery : Stage
    data object SetupDone : Stage
    data object Disguise : Stage
    data object Locked : Stage
    data object Vault : Stage
    data object Settings : Stage
}

/** Sub-page of the settings tab; kept in the view model so it survives a lock. */
enum class SettingsPanel { MAIN, PRIVACY, ABOUT }

/**
 * Where the user was when the app was sent to the background. Restored after
 * the next successful unlock so the same screen comes back, not the root list.
 */
private data class RestoreSnapshot(
    val stage: Stage,
    val folderId: String?,
    val search: String,
    val kinds: Set<FileKind>,
    val scope: Scope,
    val sort: SortKey,
    val favoritesOnly: Boolean,
    val settingsPanel: SettingsPanel,
    val gridMode: Boolean,
)

/**
 * Single source of truth for the UI.
 *
 * All disk and crypto work runs on Dispatchers.IO; state is assigned back on
 * the main thread so Compose never observes a half-updated vault.
 */
class VaultViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VaultRepository(application)
    private val prefs = LockPrefs(application)
    private val biometric = BiometricGate(application)

    var stage by mutableStateOf<Stage>(Stage.Loading)
        private set

    var locale by mutableStateOf(AppLocale.FA)
        private set

    var files by mutableStateOf<List<VaultFile>>(emptyList())
        private set

    var folders by mutableStateOf<List<VaultFolder>>(emptyList())
        private set

    var currentFolderId by mutableStateOf<String?>(null)
        private set

    var search by mutableStateOf("")
        private set

    var kinds by mutableStateOf<Set<FileKind>>(emptySet())
        private set

    var scope by mutableStateOf(Scope.ACTIVE)
        private set

    var sort by mutableStateOf(SortKey.DATE)
        private set

    var favoritesOnly by mutableStateOf(false)
        private set

    /** Grid or list layout of the vault; restored after a background lock. */
    var gridMode by mutableStateOf(true)
        private set

    /** Current sub-page of Settings; restored after a background lock. */
    var settingsPanel by mutableStateOf(SettingsPanel.MAIN)
        private set

    var busy by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    var recoveryCode by mutableStateOf("")
        private set

    var unlockError by mutableStateOf<String?>(null)
        private set

    var lockMethod by mutableStateOf(LockMethod.PIN)
        private set

    var biometricEnabled by mutableStateOf(false)
        private set

    var disguiseEnabled by mutableStateOf(false)
        private set

    var disguiseType by mutableStateOf(DisguiseType.CALCULATOR)
        private set

    var disguiseCode by mutableStateOf("")
        private set

    /** Rotate the cover screen each time the vault locks. Off by default. */
    var autoRotateDisguise by mutableStateOf(false)
        private set

    /** True once the short first-run tour has been dismissed. */
    var tourSeen by mutableStateOf(false)
        private set

    /** A .pestoo file handed over by another app, waiting to be imported. */
    var pendingImport by mutableStateOf<Uri?>(null)
        private set

    /** Files another app shared, cached and waiting for the vault to open. */
    var pendingShare by mutableStateOf<List<Uri>>(emptyList())
        private set

    /**
     * The original content URIs of the last share, kept only so the gallery
     * copy can be offered for deletion once the file is safely in the vault.
     * The cached copy alone would point at app storage, not at the gallery.
     */
    private var pendingShareOriginals: List<Uri> = emptyList()

    /** Original URIs of the last share; consumed once, like [pendingShare]. */
    fun consumeShareOriginals(): List<Uri> {
        val waiting = pendingShareOriginals
        pendingShareOriginals = emptyList()
        return waiting
    }

    private var backgroundedAt: Long? = null

    /** Saved position, consumed once by the next successful unlock. */
    private var restoreSnapshot: RestoreSnapshot? = null

    /**
     * True while we have deliberately handed control to another app (file
     * picker, share sheet, viewer). Returning from that must not lock, or the
     * user would lose the very flow they started.
     */
    private var externalIntentInProgress = false
    private var externalIntentAt = 0L

    var autoLockDelay by mutableStateOf(AutoLockDelay.IMMEDIATE)
        private set

    /** True only while the user has lifted FLAG_SECURE for store screenshots. */
    var screenshotsAllowed by mutableStateOf(false)
        private set

    var screenshotsRemainingMinutes by mutableStateOf(0L)
        private set

    /** Whether other apps can share files into Pestoo. */
    var shareTargetEnabled by mutableStateOf(true)
        private set

    /** Delete the gallery copy after a file enters the vault. On by default. */
    var deleteOriginals by mutableStateOf(true)
        private set

    /** Shake the phone to lock the vault instantly. Off unless chosen. */
    var shakeToLock by mutableStateOf(false)
        private set

    /**
     * Folder currently waiting for the passcode before it may be opened.
     * Kept in memory only: a locked folder must be asked for again after lock.
     */
    var lockedFolderId by mutableStateOf<String?>(null)
        private set

    /** Most recent failed unlock attempts, newest first, for the security log. */
    var failedAttempts by mutableStateOf<List<Long>>(emptyList())
        private set

    /** True once the first-run explanation of that setting has been shown. */
    var deleteOriginalsHintSeen by mutableStateOf(false)
        private set

    /**
     * Bumped on every lock so the lock screen knows to offer the fingerprint
     * prompt again. A plain Boolean would not change when the app re-locks onto
     * an already-locked stage.
     */
    var lockGeneration by mutableStateOf(0)
        private set

    init {
        viewModelScope.launch {
            lockMethod = prefs.lockMethod
            biometricEnabled = prefs.biometricEnabled && biometric.isAvailable()
            disguiseType = prefs.disguiseType
            // Older installs may have saved Persian digits; normalise on read.
            disguiseCode = normalizeDigitsToAscii(prefs.disguiseCode)
            disguiseEnabled = prefs.disguiseEnabled && disguiseCode.length >= 4
            autoLockDelay = prefs.autoLockDelay
            shareTargetEnabled = prefs.shareTargetEnabled
            runCatching { ShareTargets.apply(application, shareTargetEnabled) }
            deleteOriginals = prefs.deleteOriginals
            deleteOriginalsHintSeen = prefs.deleteOriginalsHintSeen
            shakeToLock = prefs.shakeToLock
            failedAttempts = prefs.failedAttempts
            autoRotateDisguise = prefs.autoRotateDisguise
            tourSeen = prefs.tourSeen
            // A window that ran out while the app was closed must not reopen
            // itself; the allowance never survives longer than its window.
            prefs.expireScreenshots()
            screenshotsAllowed = prefs.screenshotsAllowed
            screenshotsRemainingMinutes = prefs.screenshotsRemainingMillis / 60_000L
            // Keep the launcher entry in sync with stored settings on every start.
            runCatching { LauncherIcons.apply(application, disguiseType, disguiseEnabled) }
            // A vault is only usable when both keys and metadata exist. An
            // earlier build could leave keys.json without meta.enc, which made
            // the app ask for a passcode forever; treat that as uninitialised
            // so setup starts cleanly instead of dead-ending.
            val initialized = withContext(Dispatchers.IO) {
                runCatching { repository.isComplete() }.getOrDefault(false)
            }
            stage = when {
                !initialized -> Stage.Onboarding
                // An invisible icon has no cover screen to show, so the tap
                // goes straight to the lock.
                disguiseEnabled && disguiseType == DisguiseType.HIDDEN -> Stage.Locked
                disguiseEnabled -> Stage.Disguise
                else -> Stage.Locked
            }
            checkIncomingPackage()
        }
    }

    // ------------------------------------------------------------ lifecycle

    /**
     * Switches the lock method.
     *
     * Never call this on its own: a method without a matching secret locks the
     * owner out. The settings screen changes it through [changePasscode], which
     * creates the new secret and the new method together.
     */
    fun chooseLockMethod(method: LockMethod) {
        lockMethod = method
        prefs.lockMethod = method
    }

    fun finishOnboarding() {
        stage = Stage.Setup
    }

    var setupError by mutableStateOf<String?>(null)
        private set

    fun clearSetupError() {
        setupError = null
    }

    fun createVault(passcode: String) {
        viewModelScope.launch {
            busy = true
            setupError = null
            try {
                val code = withContext(Dispatchers.IO) { repository.create(passcode) }
                recoveryCode = code
                stage = Stage.ShowRecovery
            } catch (_: Exception) {
                // Never surface a raw exception message to the user; the setup
                // screen shows a translated sentence instead.
                setupError = "CREATE_FAILED"
            } finally {
                busy = false
            }
        }
    }

    /** After the recovery code screen: show a plain-language summary first. */
    fun finishRecovery() {
        recoveryCode = ""
        refresh()
        stage = Stage.SetupDone
    }

    /** Straight into the vault — no restart, no second unlock. */
    fun enterVault() {
        refresh()
        stage = Stage.Vault
    }

    fun unlock(passcode: String) {
        viewModelScope.launch {
            busy = true
            unlockError = null
            try {
                withContext(Dispatchers.IO) { repository.unlock(passcode) }
                failedAttempts = emptyList()
                refresh()
                finishUnlock()
            } catch (error: Exception) {
                unlockError = error.message
                failedAttempts = prefs.recordFailedAttempt()
            } finally {
                busy = false
            }
        }
    }

    fun unlockWithRecovery(code: String) {
        viewModelScope.launch {
            busy = true
            unlockError = null
            try {
                withContext(Dispatchers.IO) { repository.unlockWithRecovery(code) }
                failedAttempts = emptyList()
                refresh()
                finishUnlock()
            } catch (error: Exception) {
                unlockError = error.message
                failedAttempts = prefs.recordFailedAttempt()
            } finally {
                busy = false
            }
        }
    }

    fun adoptBiometricKey(key: ByteArray) {
        viewModelScope.launch {
            busy = true
            unlockError = null
            try {
                withContext(Dispatchers.IO) { repository.unlockWithRawKey(key) }
                refresh()
                finishUnlock()
            } catch (_: Exception) {
                // The stored blob no longer opens the vault: the phone's
                // fingerprints changed or the keystore key was invalidated.
                // Drop it so the lock screen stops offering a broken prompt.
                disableBiometric()
                unlockError = "BIOMETRIC_INVALID"
            } finally {
                busy = false
            }
        }
    }

    /** Called after a successful biometric prompt when the user is enrolling. */
    fun storeBiometricKey(cipher: javax.crypto.Cipher, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val key = withContext(Dispatchers.IO) { repository.dataKeySnapshot() }
            val ok = key != null && runCatching { biometric.store(cipher, key) }.isSuccess
            key?.let { java.util.Arrays.fill(it, 0) }
            if (ok) {
                biometricEnabled = true
                prefs.biometricEnabled = true
            }
            onDone(ok)
        }
    }

    fun disableBiometric() {
        biometric.forget()
        biometricEnabled = false
        prefs.biometricEnabled = false
    }

    fun biometricAvailable(): Boolean = biometric.isAvailable()

    fun biometricEnrolled(): Boolean = biometric.isEnrolled()

    /**
     * Locks the vault.
     *
     * [restoreOnUnlock] is set when the lock is caused by leaving the app
     * (background, screen off): the current folder, search, filters, sort and
     * screen are remembered and put back after the next unlock. Manual locks
     * (lock button, exit) start fresh at the vault root.
     */
    fun lock(restoreOnUnlock: Boolean = false) {
        rotateDisguiseIfNeeded()
        val snapshot = if (restoreOnUnlock && (stage == Stage.Vault || stage == Stage.Settings)) {
            RestoreSnapshot(
                stage = stage,
                folderId = currentFolderId,
                search = search,
                kinds = kinds,
                scope = scope,
                sort = sort,
                favoritesOnly = favoritesOnly,
                settingsPanel = settingsPanel,
                gridMode = gridMode,
            )
        } else {
            null
        }
        if (!restoreOnUnlock) restoreSnapshot = null
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.lock() }
            files = emptyList()
            folders = emptyList()
            search = ""
            kinds = emptySet()
            scope = Scope.ACTIVE
            currentFolderId = null
            lockedFolderId = null
            restoreSnapshot = snapshot
            lockGeneration += 1
            // Coming back from the background with fingerprint enabled goes
            // straight to the lock screen so the prompt opens without a tap,
            // even when a disguise cover is active.
            val promptFingerprint = snapshot != null &&
                biometricEnabled && biometric.isEnrolled()
            stage = when {
                promptFingerprint -> Stage.Locked
                disguiseEnabled && disguiseType == DisguiseType.HIDDEN -> Stage.Locked
                disguiseEnabled -> Stage.Disguise
                else -> Stage.Locked
            }
        }
    }

    /** After a successful unlock: put back the saved position, or open root. */
    private fun finishUnlock() {
        val snapshot = restoreSnapshot
        restoreSnapshot = null
        if (snapshot == null) {
            settingsPanel = SettingsPanel.MAIN
            stage = Stage.Vault
            return
        }
        // A folder locked before the vault locked must not be re-entered
        // without the folder passcode; fall back to its nearest open parent.
        var folder: VaultFolder? = snapshot.folderId?.let { id ->
            folders.firstOrNull { it.id == id }
        }
        while (folder != null && folder.locked) {
            val parentId: String? = folder.parentId
            folder = parentId?.let { id -> folders.firstOrNull { it.id == id } }
        }
        currentFolderId = folder?.id
        search = snapshot.search
        kinds = snapshot.kinds
        scope = snapshot.scope
        if (scope == Scope.TRASH) currentFolderId = null
        sort = snapshot.sort
        favoritesOnly = snapshot.favoritesOnly
        settingsPanel = snapshot.settingsPanel
        gridMode = snapshot.gridMode
        stage = snapshot.stage
    }

    fun toggleGridMode() {
        gridMode = !gridMode
    }

    fun openSettingsPanel(panel: SettingsPanel) {
        settingsPanel = panel
    }

    /**
     * Called before starting any external activity (picker, share sheet,
     * "open with", the OS delete dialog).
     */
    fun beginExternalIntent() {
        externalIntentInProgress = true
        externalIntentAt = System.currentTimeMillis()
    }

    /** Called when the external activity result comes back, whatever it was. */
    fun endExternalIntent() {
        externalIntentInProgress = false
        // Returning from another app must not count as a background trip.
        backgroundedAt = null
    }

    fun onEnterBackground() {
        backgroundedAt = System.currentTimeMillis()
    }

    /**
     * Locks on return unless the delay has not elapsed or we left the app on
     * purpose for a picker or share sheet.
     *
     * The old version compared against a fixed 60 seconds, so reopening from
     * recents within a minute showed the vault with no passcode — which is the
     * whole problem this fixes. The default delay is now zero.
     */
    fun onReturnForeground() {
        // Close the screenshot window as soon as it runs out, even if the
        // settings screen is not open to notice it.
        if (prefs.expireScreenshots()) {
            screenshotsAllowed = false
            screenshotsRemainingMinutes = 0L
        }
        checkIncomingPackage()
        val hiddenAt = backgroundedAt ?: return
        backgroundedAt = null
        if (externalIntentInProgress) {
            // Returning from a picker, share sheet or store page must not
            // count as a background trip; clear the flag so the next real
            // background trip locks again. A flag that was never closed (a
            // share sheet the user swiped away) expires, so it can never
            // disable auto-lock for good.
            val fresh = System.currentTimeMillis() - externalIntentAt < EXTERNAL_INTENT_WINDOW_MS
            externalIntentInProgress = false
            if (fresh) return
        }
        if (stage != Stage.Vault && stage != Stage.Settings) return
        if (System.currentTimeMillis() - hiddenAt >= autoLockDelay.millis) {
            lock(restoreOnUnlock = true)
        }
    }

    /** Immediate lock, used when the screen turns off or the task is removed. */
    fun lockNow() {
        if (stage == Stage.Vault || stage == Stage.Settings) lock(restoreOnUnlock = true)
    }

    fun updateAutoLockDelay(delay: AutoLockDelay) {
        autoLockDelay = delay
        prefs.autoLockDelay = delay
    }

    /**
     * Turns the screenshot allowance on or off. The caller must verify the
     * passcode first: this is the only switch that lets other apps capture the
     * vault, so it is treated like changing the passcode, not like a setting.
     */
    fun updateShareTargetEnabled(enabled: Boolean) {
        shareTargetEnabled = enabled
        prefs.shareTargetEnabled = enabled
        runCatching { ShareTargets.apply(getApplication(), enabled) }
    }

    fun updateDeleteOriginals(enabled: Boolean) {
        deleteOriginals = enabled
        prefs.deleteOriginals = enabled
    }

    fun updateShakeToLock(enabled: Boolean) {
        shakeToLock = enabled
        prefs.shakeToLock = enabled
    }

    fun updateAutoRotateDisguise(enabled: Boolean) {
        autoRotateDisguise = enabled
        prefs.autoRotateDisguise = enabled
    }

    /** Dismisses the first-run tour; it never asks again. */
    fun finishTour() {
        tourSeen = true
        prefs.tourSeen = true
    }

    /**
     * Moves the cover screen to the next option (never the invisible icon,
     * which has no screen to rotate to) and swaps the launcher entry so the
     * icon keeps matching the cover.
     */
    private fun rotateDisguiseIfNeeded() {
        if (!disguiseEnabled || !autoRotateDisguise) return
        val order = DisguiseType.entries.filter { it != DisguiseType.HIDDEN }
        val index = order.indexOf(disguiseType)
        val next = order[(index + 1).mod(order.size)]
        disguiseType = next
        prefs.disguiseType = next
        runCatching { LauncherIcons.apply(getApplication(), next, true) }
    }

    fun clearFailedAttempts() {
        prefs.clearFailedAttempts()
        failedAttempts = emptyList()
    }

    fun markDeleteOriginalsHintSeen() {
        deleteOriginalsHintSeen = true
        prefs.deleteOriginalsHintSeen = true
    }

    fun updateScreenshotsAllowed(allow: Boolean) {
        prefs.screenshotsAllowed = allow
        screenshotsAllowed = allow
        refreshScreenshotsRemaining()
    }

    fun refreshScreenshotsRemaining() {
        if (prefs.expireScreenshots()) {
            screenshotsAllowed = false
            screenshotsRemainingMinutes = 0L
            return
        }
        screenshotsRemainingMinutes = prefs.screenshotsRemainingMillis / 60_000L
    }

    // ---------------------------------------------------------------- setup

    fun setDisguise(type: DisguiseType, enabled: Boolean, code: String) {
        // Persian and Arabic digits are accepted and stored as ASCII, so the
        // keypad comparison always matches.
        val normalized = normalizeDigitsToAscii(code)
        val valid = normalized.length >= 4 && normalized.all(Char::isDigit)
        disguiseType = type
        disguiseEnabled = enabled && valid
        disguiseCode = if (valid) normalized else ""
        prefs.disguiseType = type
        prefs.disguiseEnabled = disguiseEnabled
        prefs.disguiseCode = disguiseCode
        // Swap the home-screen icon and label to match the chosen cover.
        runCatching { LauncherIcons.apply(getApplication(), type, disguiseEnabled) }
    }

    /**
     * Copies whatever another app shared into our own cache.
     *
     * The read grant from the sending app does not survive until unlock, so
     * the bytes are taken now and imported later. A transfer package keeps its
     * own slot because it needs the transfer code; everything else is a plain
     * file import that runs as soon as the vault is open.
     */
    fun checkIncomingPackage() {
        val packageUri = IncomingPackage.takePackage()
        val payload = IncomingPackage.takePayload()
        if (packageUri == null && payload == null) return

        viewModelScope.launch {
            val application = getApplication<Application>()
            if (packageUri != null) {
                val cached = withContext(Dispatchers.IO) {
                    copyToCache(application, packageUri, "incoming.pestoo")
                }
                if (cached != null) pendingImport = Uri.fromFile(cached)
            }
            if (payload != null) {
                val cached = withContext(Dispatchers.IO) { cacheShare(application, payload) }
                if (cached.isNotEmpty()) {
                    pendingShareOriginals = payload.uris
                    pendingShare = cached
                }
            }
        }
    }

    /** Hands the waiting share to the vault screen, which imports it. */
    fun consumePendingShare(): List<Uri> {
        val waiting = pendingShare
        pendingShare = emptyList()
        return waiting
    }

    private fun cacheShare(
        application: Application,
        payload: IncomingPackage.Payload,
    ): List<Uri> {
        val out = mutableListOf<Uri>()
        payload.uris.forEachIndexed { index, uri ->
            val name = sharedName(application, uri, index)
            copyToCache(application, uri, name)?.let { out += Uri.fromFile(it) }
        }
        // Text-only shares (a link from a browser, a note from a chat) become
        // a small text file, so nothing the user sent is silently dropped.
        val text = payload.text
        if (out.isEmpty() && !text.isNullOrBlank()) {
            val dir = File(application.cacheDir, "share").apply { mkdirs() }
            val file = File(dir, "shared-${System.currentTimeMillis()}.txt")
            runCatching {
                file.writeText(text)
                out += Uri.fromFile(file)
            }
        }
        return out
    }

    /** Keeps the sender's file name so the vault listing stays readable. */
    private fun sharedName(application: Application, uri: Uri, index: Int): String {
        val display = runCatching {
            application.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
            }
        }.getOrNull()
        val safe = display
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.replace(Regex("[\\u0000-\\u001f]"), "")
            ?.take(120)
            ?.takeIf { it.isNotBlank() }
        if (safe != null) return safe
        val extension = runCatching {
            android.webkit.MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(application.contentResolver.getType(uri))
        }.getOrNull()
        return if (extension != null) "shared-${index + 1}.$extension" else "shared-${index + 1}"
    }

    private fun copyToCache(
        application: Application,
        uri: Uri,
        name: String,
    ): File? = runCatching {
        val dir = File(application.cacheDir, "share").apply { mkdirs() }
        // A batch can copy several files in the same millisecond, so the name
        // needs its own unique prefix.
        val prefix = java.util.UUID.randomUUID().toString().take(8)
        val target = File(dir, "$prefix-${name.takeLast(80)}")
        val copied = application.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        if (copied == null || target.length() == 0L) {
            target.delete()
            null
        } else {
            target
        }
    }.getOrNull()

    fun consumePendingImport() {
        pendingImport = null
    }

    fun rotateRecoveryCode(passcode: String): String? {
        val code = repository.rotateRecoveryCode(passcode)
        if (code != null) recoveryCode = code
        return code
    }

    // ----------------------------------------------------------------- data

    fun refresh() {
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) {
                runCatching { repository.purgeExpiredTrash(); repository.readMeta() }.getOrNull()
            } ?: return@launch
            files = meta.files
            folders = meta.folders
        }
    }

    fun addFiles(uris: List<Uri>, onImported: (List<Uri>) -> Unit = {}) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            busy = true
            val imported = mutableListOf<Uri>()
            try {
                val folderId = currentFolderId
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        try {
                            repository.addFile(uri, folderId, null, null)
                            imported += uri
                        } catch (_: Exception) {
                            // One unreadable file must not abort the whole batch.
                        }
                    }
                }
                // The vault screen shows a result sheet with the details, so
                // a duplicate count toast here would only get in its way.
                refresh()
            } finally {
                busy = false
                onImported(imported)
            }
        }
    }

    fun addedCountForMessage(strings: ir.pestoo.myket.i18n.Strings): String? =
        message?.toIntOrNull()?.let(strings::addedCount)

    fun clearMessage() {
        message = null
    }

    fun showMessage(text: String) {
        message = text
    }

    fun openFolder(id: String?) {
        currentFolderId = id
        search = ""
    }

    /** Moves one level up in the folder tree; returns false at the root. */
    fun goUpFolder(): Boolean {
        val current = currentFolderId ?: return false
        currentFolderId = folders.firstOrNull { it.id == current }?.parentId
        search = ""
        return true
    }

    /** Called from the back handler: lock first, then let the UI finish. */
    fun lockForExit() {
        lock()
    }

    // -------------------------------------------------- per-file editing

    fun renameFile(fileId: String, name: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { repository.renameFile(fileId, name) }.getOrDefault(false)
            }
            refresh()
            onDone(ok)
        }
    }

    fun updateColorTag(fileId: String, color: Int) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.setColorTag(fileId, color) }
            refresh()
        }
    }

    // ------------------------------------------------------- bulk editing

    /** Applies [transform] to the selected ids in one encrypted metadata write. */
    private fun updateSelected(ids: Set<String>, transform: (VaultFile) -> VaultFile) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.updateFiles(ids, transform) }
            refresh()
        }
    }

    fun trashSelected(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.trashFiles(ids) }
            refresh()
        }
    }

    fun restoreSelected(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.restoreFiles(ids) }
            refresh()
        }
    }

    fun favoriteSelected(ids: Set<String>, favorite: Boolean) =
        updateSelected(ids) { it.copy(favorite = favorite) }

    fun colorSelected(ids: Set<String>, color: Int) = updateSelected(ids) {
        it.copy(colorTag = color.coerceIn(0, ir.pestoo.myket.data.COLOR_TAG_COUNT))
    }

    fun moveSelected(ids: Set<String>, folderId: String?) =
        updateSelected(ids) { it.copy(folderId = folderId) }

    fun purgeSelected(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.purgeFiles(ids) }
            refresh()
        }
    }

    // ------------------------------------------------------ locked folders

    /**
     * Opens a folder. A locked folder is never entered from here: the UI shows
     * the passcode sheet and calls [confirmLockedFolder] after verification.
     */
    fun requestOpenFolder(id: String?, onNeedsPasscode: (VaultFolder) -> Unit) {
        val folder = folders.firstOrNull { it.id == id }
        if (folder != null && folder.locked) {
            lockedFolderId = folder.id
            onNeedsPasscode(folder)
            return
        }
        openFolder(id)
    }

    /** Called after the passcode sheet was positively verified. */
    fun confirmLockedFolder() {
        val id = lockedFolderId ?: return
        lockedFolderId = null
        openFolder(id)
    }

    fun cancelLockedFolder() {
        lockedFolderId = null
    }

    fun updateFolderLocked(folderId: String, locked: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.setFolderLocked(folderId, locked) }
            refresh()
        }
    }

    // --------------------------------------------------- backup and restore

    /**
     * Writes an encrypted backup of the whole vault into cache for sharing.
     * Returns the file, or null if anything failed.
     */
    fun exportBackupFile(passphrase: String, onReady: (File?) -> Unit) {
        viewModelScope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(getApplication<Application>().cacheDir, "transfer").apply { mkdirs() }
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                        .format(java.util.Date())
                    val target = File(dir, "pestoo-backup-$stamp.${BackupPackage.EXTENSION}")
                    FileOutputStream(target).use { out ->
                        repository.exportBackup(passphrase, out, lockMethod)
                    }
                    target
                }.getOrNull()
            }
            busy = false
            onReady(result)
        }
    }

    /**
     * Restores a picked backup over the whole vault.
     *
     * On success the vault is replaced and locked, so [onDone] reports the
     * number of restored files and the UI sends the user to the lock screen.
     * On failure the existing vault is untouched and -1 is reported, together
     * with a short failure code ("WRONG_PASS" or "FAILED").
     */
    fun importBackupFile(uri: Uri, passphrase: String, onDone: (Int, String?) -> Unit) {
        viewModelScope.launch {
            busy = true
            var failure: String? = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = getApplication<Application>().contentResolver
                        .openInputStream(uri) ?: return@runCatching null
                    stream.use { repository.restoreBackup(passphrase, it) }
                }.getOrElse { error ->
                    failure = if (error.message?.contains("DECRYPT_FAILED") == true) {
                        "WRONG_PASS"
                    } else {
                        "FAILED"
                    }
                    null
                }
            }
            busy = false
            if (result != null) {
                // The lock method is stored outside the vault, so the restored
                // method has to be written back or a pattern vault would show
                // a PIN keypad.
                lockMethod = result.method
                prefs.lockMethod = result.method
                // The vault folder was swapped; drop every in-memory copy and
                // ask for the passcode that belonged to the restored vault.
                files = emptyList()
                folders = emptyList()
                currentFolderId = null
                search = ""
                kinds = emptySet()
                scope = Scope.ACTIVE
                lockedFolderId = null
                lockGeneration += 1
                stage = when {
                    disguiseEnabled && disguiseType == DisguiseType.HIDDEN -> Stage.Locked
                    disguiseEnabled -> Stage.Disguise
                    else -> Stage.Locked
                }
            }
            onDone(result?.files ?: -1, failure)
        }
    }

    fun updateSearch(value: String) {
        search = value
    }

    fun toggleKind(kind: FileKind) {
        kinds = if (kind in kinds) kinds - kind else kinds + kind
    }

    fun clearKinds() {
        kinds = emptySet()
    }

    fun updateScope(next: Scope) {
        scope = next
        if (next == Scope.TRASH) currentFolderId = null
    }

    fun updateSort(key: SortKey) {
        sort = key
    }

    fun toggleFavorites() {
        favoritesOnly = !favoritesOnly
    }

    fun createFolder(name: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                val created = withContext(Dispatchers.IO) {
                    repository.createFolder(name, currentFolderId)
                }
                refresh()
                currentFolderId = created.id
                onDone(true)
            } catch (_: Exception) {
                onDone(false)
            }
        }
    }

    fun renameFolder(folderId: String, name: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.renameFolder(folderId, name) }
            refresh()
        }
    }

    fun deleteFolder(folderId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.deleteFolder(folderId) }
            if (currentFolderId == folderId) currentFolderId = null
            refresh()
        }
    }

    fun trashFile(fileId: String) = mutateFile(fileId) { it.copy(deletedAt = System.currentTimeMillis()) }

    fun restoreFile(fileId: String) = mutateFile(fileId) { it.copy(deletedAt = null) }

    fun toggleFavorite(fileId: String) = mutateFile(fileId) { it.copy(favorite = !it.favorite) }

    fun moveFile(fileId: String, folderId: String?) = mutateFile(fileId) { it.copy(folderId = folderId) }

    private fun mutateFile(fileId: String, transform: (VaultFile) -> VaultFile) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.updateFile(fileId, transform) }
            refresh()
        }
    }

    fun purgeFile(fileId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.purgeFile(fileId) }
            refresh()
        }
    }

    /**
     * Returns null on success, or a short reason the sheet can show:
     * WRONG_CURRENT, TOO_SHORT or STORAGE.
     */
    fun changePasscode(
        currentPasscode: String,
        newPasscode: String,
        targetMethod: LockMethod = lockMethod,
        onDone: (String?) -> Unit,
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.changePasscode(currentPasscode, newPasscode) }
                    .fold(
                        onSuccess = { ok -> if (ok) null else "WRONG_CURRENT" },
                        onFailure = { error ->
                            if (error.message == "PASSCODE_TOO_SHORT") "TOO_SHORT" else "STORAGE"
                        },
                    )
            }
            // The method is only switched once the new secret actually exists,
            // otherwise the lock screen would ask for a kind of secret the user
            // never created.
            if (result == null) {
                lockMethod = targetMethod
                prefs.lockMethod = targetMethod
            }
            onDone(result)
        }
    }

    /** Verifies the current secret before the user is asked for a new one. */
    fun verifyPasscode(candidate: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { repository.verifyPasscode(candidate) }.getOrDefault(false)
            }
            // A wrong guess in a passcode sheet is still a failed unlock attempt.
            if (!ok) failedAttempts = prefs.recordFailedAttempt()
            onResult(ok)
        }
    }

    fun deleteEverything() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.deleteEverything()
                prefs.clear()
                biometric.forget()
            }
            files = emptyList()
            folders = emptyList()
            currentFolderId = null
            biometricEnabled = false
            disguiseEnabled = false
            disguiseCode = ""
            disguiseType = DisguiseType.CALCULATOR
            runCatching { LauncherIcons.apply(getApplication(), DisguiseType.CALCULATOR, false) }
            stage = Stage.Onboarding
        }
    }

    fun updateLocale(next: AppLocale) {
        locale = next
    }

    fun openSettings() {
        settingsPanel = SettingsPanel.MAIN
        stage = Stage.Settings
    }

    fun closeSettings() {
        settingsPanel = SettingsPanel.MAIN
        stage = Stage.Vault
    }

    /** Called when the disguise code is entered on the cover screen. */
    fun openLockFromDisguise() {
        unlockError = null
        stage = Stage.Locked
    }

    fun prepareForOpen(file: VaultFile, onReady: (File?) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cache = File(getApplication<Application>().cacheDir, "preview")
                    repository.decryptToCache(file, cache)
                }.getOrNull()
            }
            onReady(result)
        }
    }

    fun loadPreviewBytes(file: VaultFile, onReady: (ByteArray?) -> Unit) {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { repository.decryptToBytes(file) }.getOrNull()
            }
            onReady(bytes)
        }
    }

    /**
     * Decoded thumbnails are cached for the session. Each one costs a full
     * decrypt, so the cache is what keeps a grid of photos scrolling smoothly.
     */
    private val thumbnails = HashMap<String, android.graphics.Bitmap?>()

    fun loadThumbnail(file: VaultFile, onReady: (android.graphics.Bitmap?) -> Unit) {
        if (thumbnails.containsKey(file.id)) {
            onReady(thumbnails[file.id])
            return
        }
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = repository.decryptToBytes(file)
                    val bounds = android.graphics.BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= THUMB_PX) sample *= 2
                    val options = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sample
                    }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                }.getOrNull()
            }
            thumbnails[file.id] = bitmap
            onReady(bitmap)
        }
    }

    /** Builds a .pestoo package in cache and hands the path back for sharing. */
    fun exportPackage(file: VaultFile, passphrase: String, onReady: (File?) -> Unit) {
        viewModelScope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cache = File(getApplication<Application>().cacheDir, "transfer")
                    repository.exportToCache(file, passphrase, cache)
                }.getOrNull()
            }
            busy = false
            onReady(result)
        }
    }

    /** Imports a picked .pestoo document into the current folder. */
    fun importPackage(uri: Uri, passphrase: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = getApplication<Application>().contentResolver
                        .openInputStream(uri) ?: return@runCatching false
                    stream.use { repository.importFrom(it, passphrase, currentFolderId) }
                    true
                }.getOrDefault(false)
            }
            busy = false
            if (ok) {
                message = null
                refresh()
            }
            onDone(ok)
        }
    }

    fun storageSummary(): Long = files.filter { it.deletedAt == null }.sumOf { it.size }

    override fun onCleared() {
        super.onCleared()
        repository.lock()
    }

    private companion object {
        const val THUMB_PX = 220

        /**
         * How long a started external activity (picker, share sheet, store
         * page) may suppress auto-lock on return. Long enough for any picker,
         * short enough that a forgotten flag can never leave the vault open.
         */
        const val EXTERNAL_INTENT_WINDOW_MS = 10 * 60 * 1000L
    }
}
