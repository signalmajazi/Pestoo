package ir.pestoo.myket.ui.screens

import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import ir.pestoo.myket.BuildConfig
import ir.pestoo.myket.R
import ir.pestoo.myket.crypto.BiometricGate
import ir.pestoo.myket.data.AutoLockDelay
import ir.pestoo.myket.data.DisguiseType
import ir.pestoo.myket.data.LockMethod
import ir.pestoo.myket.data.formatBytes
import ir.pestoo.myket.i18n.AppLocale
import ir.pestoo.myket.ui.FilterChip
import ir.pestoo.myket.ui.InfoRow
import ir.pestoo.myket.ui.LocalStrings
import ir.pestoo.myket.ui.MenuGrid
import ir.pestoo.myket.ui.MenuGridRow
import ir.pestoo.myket.ui.MenuTile
import ir.pestoo.myket.ui.ModalSheet
import ir.pestoo.myket.ui.NoticeBox
import ir.pestoo.myket.ui.PrimaryButton
import ir.pestoo.myket.ui.SecondaryButton
import ir.pestoo.myket.ui.SectionCard
import ir.pestoo.myket.ui.SheetHandle
import ir.pestoo.myket.ui.TextButtonRow
import ir.pestoo.myket.ui.TopBar
import ir.pestoo.myket.ui.VaultViewModel
import androidx.compose.material3.Surface
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import ir.pestoo.myket.data.CustomShortcut
import ir.pestoo.myket.data.FileKind
import ir.pestoo.myket.data.storageByKind
import ir.pestoo.myket.data.BackupPackage
import ir.pestoo.myket.data.Jalali
import ir.pestoo.myket.data.normalizeDigitsToAscii
import ir.pestoo.myket.ui.SettingsPanel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Jalali month names for the security log timestamps. */
private val LOG_MONTHS = listOf(
    "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
    "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
)

private fun logDigits(text: String): String = buildString(text.length) {
    for (character in text) {
        if (character in '0'..'9') append('۰' + (character - '0')) else append(character)
    }
}

/** Date and time of a failed attempt; Jalali for Persian, Gregorian otherwise. */
internal fun formatTimestamp(millis: Long, persian: Boolean): String {
    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val time = String.format(java.util.Locale.US, "%02d:%02d", calendar.get(java.util.Calendar.HOUR_OF_DAY), calendar.get(java.util.Calendar.MINUTE))
    if (!persian) {
        return java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.US).format(java.util.Date(millis))
    }
    val jalali = Jalali.fromGregorian(
        calendar.get(java.util.Calendar.YEAR),
        calendar.get(java.util.Calendar.MONTH) + 1,
        calendar.get(java.util.Calendar.DAY_OF_MONTH),
    )
    return "${logDigits(jalali.day.toString())} ${LOG_MONTHS[jalali.month - 1]} ${logDigits(jalali.year.toString())} · ${logDigits(time)}"
}

/** Sends a plain text message through the system share sheet. */
private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
}

/** Copies text; returns false if the clipboard is unavailable. */
private fun copyText(context: Context, text: String): Boolean = runCatching {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("pestoo", text))
    clipboard != null
}.getOrDefault(false)

/** Opens Pestoo's page in Cafe Bazaar, falling back to the Bazaar website. */
private fun openStorePage(context: Context) {
    val id = context.packageName
    val inStore = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id")).apply {
        setPackage("com.farsitel.bazaar")
    }
    val anyStore = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id"))
    val web = Intent(Intent.ACTION_VIEW, Uri.parse("http://cafebazaar.ir/app/?id=$id&ref=share"))
    runCatching { context.startActivity(inStore) }
        .recoverCatching { context.startActivity(anyStore) }
        .recoverCatching { context.startActivity(web) }
}

@Composable
fun SettingsScreen(vm: VaultViewModel, onBack: () -> Unit) {
    val strings = LocalStrings.current
    val context = LocalContext.current
    val gate = remember { BiometricGate(context) }
    val panel = vm.settingsPanel
    var confirmDelete by remember { mutableStateOf(false) }
    var passcodeSheet by remember { mutableStateOf(false) }
    var recoverySheet by remember { mutableStateOf(false) }
    var disguiseSheet by remember { mutableStateOf(false) }
    var biometricError by remember { mutableStateOf<String?>(null) }
    var guidanceFor by remember { mutableStateOf<DisguiseType?>(null) }
    var passcodeError by remember { mutableStateOf<String?>(null) }
    var customIconOpen by remember { mutableStateOf(false) }
    var screenshotSheet by remember { mutableStateOf(false) }
    var backupSheet by remember { mutableStateOf(false) }
    /** Non-null while the passcode sheet is open in "switch method" mode. */
    var targetMethod by remember { mutableStateOf<LockMethod?>(null) }

    // The window is capped, so the remaining time must tick down while the
    // settings screen stays open.
    LaunchedEffect(vm.screenshotsAllowed) {
        while (vm.screenshotsAllowed) {
            vm.refreshScreenshotsRemaining()
            kotlinx.coroutines.delay(30_000)
        }
    }

    if (panel == SettingsPanel.PRIVACY) {
        PrivacyScreen(onBack = { vm.openSettingsPanel(SettingsPanel.MAIN) })
        return
    }

    if (panel == SettingsPanel.ABOUT) {
        AboutScreen(onBack = { vm.openSettingsPanel(SettingsPanel.MAIN) })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
    ) {
        TopBar(title = strings.settings, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            SectionCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsIcon(R.drawable.ic_settings_storage)
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = strings.storageUsed,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${strings.fileCount(vm.files.count { it.deletedAt == null })} · ${
                                formatBytes(vm.storageSummary(), vm.locale == AppLocale.FA)
                            }",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsIcon(R.drawable.ic_settings_language)
                    Text(
                        text = strings.language,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            text = strings.languageFa,
                            selected = vm.locale == AppLocale.FA,
                            onClick = { vm.updateLocale(AppLocale.FA) },
                        )
                        FilterChip(
                            text = strings.languageEn,
                            selected = vm.locale == AppLocale.EN,
                            onClick = { vm.updateLocale(AppLocale.EN) },
                        )
                    }
                }
            }

            // Disk use per kind: helps the owner see what fills the vault
            // without having to open every folder.
            val breakdown = storageByKind(vm.files)
            if (breakdown.isNotEmpty()) {
                SectionCard {
                    Text(
                        text = strings.storageBreakdown,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    listOf(
                        FileKind.IMAGE to strings.storageImages,
                        FileKind.VIDEO to strings.storageVideos,
                        FileKind.AUDIO to strings.storageAudio,
                        FileKind.DOCUMENT to strings.storageDocuments,
                        FileKind.ARCHIVE to strings.storageArchives,
                        FileKind.OTHER to strings.storageOther,
                    ).forEach { (kind, label) ->
                        val bytes = breakdown[kind] ?: 0L
                        if (bytes > 0L) {
                            InfoRow(
                                label = label,
                                value = formatBytes(bytes, vm.locale == AppLocale.FA),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            // --- Security ---
            SettingsSectionTitle(strings.security)
            SectionCard {
                SettingsSwitchRow(
                    iconRes = R.drawable.ic_settings_fingerprint,
                    label = strings.methodFingerprint,
                    hint = if (vm.biometricEnabled) strings.disableBiometric else strings.enableBiometric,
                    checked = vm.biometricEnabled,
                    onCheckedChange = { enable ->
                        biometricError = null
                        if (!enable) {
                            vm.disableBiometric()
                        } else {
                            val activity = context as? FragmentActivity
                            when {
                                !vm.biometricAvailable() -> biometricError = strings.biometricUnavailable
                                activity == null -> biometricError = strings.biometricUnavailable
                                else -> BiometricGate.enroll(
                                    activity = activity,
                                    gate = gate,
                                    title = strings.biometricPrompt,
                                    negative = strings.cancel,
                                    onCipher = { cipher ->
                                        vm.storeBiometricKey(cipher) { ok ->
                                            if (!ok) biometricError = strings.biometricFailed
                                        }
                                    },
                                    onFailure = { reason ->
                                        if (reason != "CANCEL") biometricError = strings.biometricFailed
                                    },
                                )
                            }
                        }
                    },
                )
                biometricError?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 50.dp, bottom = 8.dp),
                    )
                }

                SettingsDivider()

                // Auto-lock delay. Immediate is the default and the safe choice.
                SettingsChoiceRow(
                    iconRes = R.drawable.ic_settings_time,
                    label = strings.autoLockDelay,
                    hint = strings.autoLockHint,
                ) {
                    FilterChip(
                        text = strings.autoLockImmediate,
                        selected = vm.autoLockDelay == AutoLockDelay.IMMEDIATE,
                        onClick = { vm.updateAutoLockDelay(AutoLockDelay.IMMEDIATE) },
                    )
                    FilterChip(
                        text = strings.autoLock30,
                        selected = vm.autoLockDelay == AutoLockDelay.THIRTY_SECONDS,
                        onClick = { vm.updateAutoLockDelay(AutoLockDelay.THIRTY_SECONDS) },
                    )
                    FilterChip(
                        text = strings.autoLock60,
                        selected = vm.autoLockDelay == AutoLockDelay.ONE_MINUTE,
                        onClick = { vm.updateAutoLockDelay(AutoLockDelay.ONE_MINUTE) },
                    )
                }

                SettingsDivider()

                // Lock method lives here so a PIN user can switch to a pattern
                // (or back) without resetting the vault. The new secret is set
                // in the same flow, because the old one is tied to its method.
                SettingsChoiceRow(
                    iconRes = R.drawable.ic_settings_lock,
                    label = strings.lockMethod,
                ) {
                    FilterChip(
                        text = strings.methodPin,
                        selected = vm.lockMethod == LockMethod.PIN,
                        onClick = {
                            // Switching method needs a secret of the new
                            // kind; flipping the setting alone would lock
                            // the owner out, so it goes through the sheet.
                            if (vm.lockMethod != LockMethod.PIN) {
                                targetMethod = LockMethod.PIN
                                passcodeSheet = true
                            }
                        },
                    )
                    FilterChip(
                        text = strings.methodPattern,
                        selected = vm.lockMethod == LockMethod.PATTERN,
                        onClick = {
                            if (vm.lockMethod != LockMethod.PATTERN) {
                                targetMethod = LockMethod.PATTERN
                                passcodeSheet = true
                            }
                        },
                    )
                }

                SettingsDivider()
                SettingsLinkRow(R.drawable.ic_key, strings.changePasscode) {
                    targetMethod = null
                    passcodeSheet = true
                }
                SettingsDivider()
                SettingsLinkRow(R.drawable.ic_settings_recovery, strings.recoveryTitle) {
                    recoverySheet = true
                }
                SettingsDivider()

                // Shake-to-lock uses the accelerometer, which needs no permission.
                SettingsSwitchRow(
                    iconRes = R.drawable.ic_settings_shake,
                    label = strings.shakeToLock,
                    hint = strings.shakeToLockHint,
                    checked = vm.shakeToLock,
                    onCheckedChange = { vm.updateShakeToLock(it) },
                )
            }

            // --- Disguise and appearance ---
            SettingsSectionTitle(strings.settingsSectionDisguise)
            SectionCard {
                SettingsLinkRow(R.drawable.ic_settings_disguise, strings.disguise) {
                    disguiseSheet = true
                }
                SettingsDivider()
                SettingsLinkRow(R.drawable.ic_palette, strings.customIcon) {
                    customIconOpen = true
                }
                SettingsDivider()

                // Rotates the cover screen between the available disguises
                // each time the vault locks, and swaps the launcher icon.
                SettingsSwitchRow(
                    iconRes = R.drawable.ic_settings_rotate,
                    label = strings.rotationDisguise,
                    hint = strings.rotationDisguiseHint,
                    checked = vm.autoRotateDisguise,
                    onCheckedChange = { vm.updateAutoRotateDisguise(it) },
                )
            }

            // --- Privacy and files ---
            SettingsSectionTitle(strings.settingsSectionPrivacy)
            SectionCard {
                SettingsSwitchRow(
                    iconRes = R.drawable.ic_download,
                    label = strings.shareTargetTitle,
                    hint = strings.shareTargetHint,
                    checked = vm.shareTargetEnabled,
                    onCheckedChange = { vm.updateShareTargetEnabled(it) },
                )
                SettingsDivider()

                // The same switch as in the vault, repeated here because a
                // privacy setting nobody can find is a privacy setting nobody
                // uses.
                SettingsSwitchRow(
                    iconRes = R.drawable.ic_archive,
                    label = strings.moveMode,
                    hint = strings.moveModeHint,
                    checked = vm.deleteOriginals,
                    onCheckedChange = { vm.updateDeleteOriginals(it) },
                )
                SettingsDivider()

                SettingsLinkRow(
                    iconRes = R.drawable.ic_settings_screenshot,
                    label = strings.screenshotAccess,
                    subtitle = if (vm.screenshotsAllowed) strings.screenshotActive else null,
                ) { screenshotSheet = true }

                if (vm.screenshotsAllowed) {
                    NoticeBox(
                        strings.screenshotActiveBody(
                            vm.screenshotsRemainingMinutes.coerceAtLeast(1).toInt(),
                        ),
                        warning = true,
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }

            // --- Data and backup ---
            SettingsSectionTitle(strings.settingsSectionData)
            SectionCard {
                SettingsLinkRow(R.drawable.ic_settings_backup, strings.backupRestore) {
                    backupSheet = true
                }
            }

            // Security log: timestamps of failed unlock attempts, never the
            // secrets themselves.
            SectionCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsIcon(R.drawable.ic_checklist)
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = strings.failedAttemptsTitle,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = strings.failedAttemptsHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (vm.failedAttempts.isEmpty()) {
                    Text(
                        text = strings.failedAttemptsEmpty,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                } else {
                    vm.failedAttempts.take(8).forEach { at ->
                        InfoRow(
                            label = strings.failedAttemptsSince,
                            value = formatTimestamp(at, vm.locale == AppLocale.FA),
                        )
                    }
                    TextButtonRow(text = strings.failedAttemptsClear, onClick = { vm.clearFailedAttempts() })
                }
            }

            // --- Rating and invites ---
            SettingsSectionTitle(strings.settingsSectionShare)
            SectionCard {
                SettingsLinkRow(
                    iconRes = R.drawable.ic_settings_star,
                    label = strings.rateApp,
                    subtitle = strings.rateAppHint,
                ) {
                    vm.beginExternalIntent()
                    openStorePage(context)
                }
                SettingsDivider()
                SettingsLinkRow(
                    iconRes = R.drawable.ic_settings_invite,
                    label = strings.inviteFriend,
                    subtitle = strings.inviteFriendHint,
                ) {
                    vm.beginExternalIntent()
                    shareText(context, strings.inviteMessage)
                }
                SettingsDivider()
                SettingsLinkRow(
                    iconRes = R.drawable.ic_settings_message,
                    label = strings.shareMessage,
                ) {
                    val copied = copyText(context, strings.sharePackageNote)
                    vm.showMessage(if (copied) strings.copiedShareMessage else strings.sharePackageNote)
                }
            }

            // --- App ---
            SettingsSectionTitle(strings.settingsSectionApp)
            SectionCard {
                SettingsLinkRow(R.drawable.ic_shield, strings.privacy) {
                    vm.openSettingsPanel(SettingsPanel.PRIVACY)
                }
                SettingsDivider()
                SettingsLinkRow(R.drawable.ic_settings_about, strings.about) {
                    vm.openSettingsPanel(SettingsPanel.ABOUT)
                }
            }

            PrimaryButton(text = strings.deleteAll, danger = true, onClick = { confirmDelete = true })
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        ModalSheet(onDismiss = { confirmDelete = false }) {
            SheetHandle()
            Text(strings.deleteAll, style = MaterialTheme.typography.headlineSmall)
            NoticeBox(strings.deleteAllConfirm, warning = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(
                    text = strings.cancel,
                    onClick = { confirmDelete = false },
                    modifier = Modifier.weight(1f),
                )
                PrimaryButton(
                    text = strings.yesDelete,
                    danger = true,
                    onClick = {
                        confirmDelete = false
                        vm.deleteEverything()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (passcodeSheet) {
        val target = targetMethod ?: vm.lockMethod
        ChangePasscodeSheet(
            method = vm.lockMethod,
            targetMethod = target,
            errorText = passcodeError,
            onDismiss = {
                passcodeSheet = false
                targetMethod = null
                passcodeError = null
            },
            onVerifyCurrent = { candidate, result ->
                vm.verifyPasscode(candidate, result)
            },
            onSubmit = { current, next ->
                passcodeError = null
                // Captured before the change: the view model updates the
                // method on success, so comparing afterwards would always
                // report "unchanged".
                val previous = vm.lockMethod
                vm.changePasscode(current, next, target) { failure ->
                    if (failure == null) {
                        passcodeSheet = false
                        targetMethod = null
                        vm.showMessage(
                            if (target != previous) strings.methodChanged else strings.passcodeChanged,
                        )
                    } else {
                        passcodeError = when (failure) {
                            "WRONG_CURRENT" -> strings.passcodeWrongCurrent
                            "TOO_SHORT" -> strings.passcodeTooShort
                            else -> strings.passcodeChangeFailed
                        }
                    }
                }
            },
        )
    }

    if (recoverySheet) {
        RecoveryCodeSheet(
            method = vm.lockMethod,
            current = vm.recoveryCode.ifEmpty { null },
            onDismiss = { recoverySheet = false },
            onRotate = { passcode -> vm.rotateRecoveryCode(passcode) },
        )
    }

    if (screenshotSheet) {
        ConfirmPasscodeSheet(
            method = vm.lockMethod,
            title = strings.screenshotAccess,
            message = if (vm.screenshotsAllowed) {
                strings.screenshotTurnOffBody
            } else {
                strings.screenshotTurnOnBody
            },
            onDismiss = { screenshotSheet = false },
            onVerify = { candidate, result -> vm.verifyPasscode(candidate, result) },
            onConfirmed = {
                screenshotSheet = false
                val allow = !vm.screenshotsAllowed
                vm.updateScreenshotsAllowed(allow)
                vm.showMessage(
                    if (allow) strings.screenshotOn else strings.screenshotOff,
                )
            },
        )
    }

    if (customIconOpen) {
        CustomIconSheet(
            onDismiss = { customIconOpen = false },
            onExternal = { vm.beginExternalIntent() },
            onExternalEnd = { vm.endExternalIntent() },
            onResult = { result ->
                customIconOpen = false
                vm.showMessage(
                    when (result) {
                        CustomShortcut.PinResult.REQUESTED -> strings.customIconCreated
                        CustomShortcut.PinResult.UNSUPPORTED -> strings.customIconUnsupported
                        CustomShortcut.PinResult.FAILED -> strings.customIconFailed
                    },
                )
            },
        )
    }

    if (backupSheet) {
        BackupSheet(vm = vm, onDismiss = { backupSheet = false })
    }

    guidanceFor?.let { type ->
        DisguiseGuidanceDialog(
            type = type,
            onDismiss = { guidanceFor = null },
        )
    }

    if (disguiseSheet) {
        DisguiseSheet(
            currentType = vm.disguiseType,
            enabled = vm.disguiseEnabled,
            code = vm.disguiseCode,
            persian = vm.locale == AppLocale.FA,
            onDismiss = { disguiseSheet = false },
            onSave = { type, on, value ->
                vm.setDisguise(type, on, value)
                disguiseSheet = false
                if (on) guidanceFor = type else vm.showMessage(strings.disguiseDisabled)
            },
        )
    }
}

@Composable
private fun SettingsSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
    )
}

@Composable
private fun SettingsIcon(iconRes: Int) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                RoundedCornerShape(11.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(
            painter = androidx.compose.ui.res.painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun SettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 50.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    )
}

@Composable
private fun SettingsLinkRow(
    iconRes: Int,
    label: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsIcon(iconRes)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            "›",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    iconRes: Int,
    label: String,
    hint: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsIcon(iconRes)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SettingsChoiceRow(
    iconRes: Int,
    label: String,
    hint: String? = null,
    chips: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsIcon(iconRes)
            Column(Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (hint != null) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.padding(start = 50.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            chips()
        }
    }
}

@Composable
private fun DisguiseSheet(
    currentType: DisguiseType,
    enabled: Boolean,
    code: String,
    persian: Boolean,
    onDismiss: () -> Unit,
    onSave: (DisguiseType, Boolean, String) -> Unit,
) {
    val strings = LocalStrings.current
    var type by remember { mutableStateOf(currentType) }
    var on by remember { mutableStateOf(enabled) }
    var value by remember { mutableStateOf(code) }

    ModalSheet(onDismiss = onDismiss) {
        SheetHandle()
        Text(strings.disguise, style = MaterialTheme.typography.headlineSmall)
        NoticeBox(strings.disguiseBody)

        Text(strings.disguiseTypeLabel, style = MaterialTheme.typography.titleMedium)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DisguiseType.entries.chunked(3).forEach { rowItems ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { item ->
                        FilterChip(
                            text = if (persian) item.labelFa else item.labelEn,
                            selected = type == item,
                            onClick = {
                                type = item
                                on = true
                            },
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(strings.disguise, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = { on = it })
        }

        // Live instructions for whichever cover is selected, so the owner
        // always knows the exact gesture before saving.
        if (on) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        strings.guideTitle,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    GuideStepsText(type)
                }
            }
        }

        OutlinedTextField(
            value = value,
            onValueChange = { input ->
                val ascii = normalizeDigitsToAscii(input)
                if (ascii.length <= 8 && ascii.all(Char::isDigit)) value = ascii
            },
            singleLine = true,
            label = { Text(strings.disguiseCodeLabel) },
            placeholder = { Text(strings.disguiseCodeHint) },
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(text = strings.cancel, onClick = onDismiss, modifier = Modifier.weight(1f))
            PrimaryButton(
                text = strings.disguiseSave,
                enabled = !on || value.length >= 4,
                onClick = { onSave(type, on, value) },
                modifier = Modifier.weight(1f),
            )
        }
        TextButtonRow(text = strings.back, onClick = onDismiss)
    }
}

@Composable
private fun DisguiseGuidanceDialog(type: DisguiseType, onDismiss: () -> Unit) {
    val strings = LocalStrings.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.disguiseActivatedTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(strings.guideTitle, style = MaterialTheme.typography.titleMedium)
                GuideStepsText(type)
                Text(
                    strings.iconChangedNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (type == DisguiseType.HIDDEN) {
                    Text(
                        strings.hiddenIconBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(strings.gotIt) }
        },
    )
}

/**
 * Picks a photo and a label, then asks the launcher to pin a shortcut with
 * them. This is the only supported way for an app to show a user-chosen image
 * as its icon; the bitmap never leaves app-private storage.
 */
@Composable
private fun CustomIconSheet(
    onDismiss: () -> Unit,
    onExternal: () -> Unit,
    onExternalEnd: () -> Unit,
    onResult: (CustomShortcut.PinResult) -> Unit,
) {
    val strings = LocalStrings.current
    val context = LocalContext.current
    var pickedUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var name by remember { mutableStateOf(CustomShortcut.savedName(context).orEmpty()) }
    var preview by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        onExternalEnd()
        if (uri != null) {
            pickedUri = uri
            preview = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it)
                }
            }.getOrNull()
        }
    }

    ModalSheet(onDismiss = onDismiss) {
        SheetHandle()
        Text(strings.customIcon, style = MaterialTheme.typography.headlineSmall)
        NoticeBox(strings.customIconBody)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(72.dp),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val image = preview
                    if (image != null) {
                        androidx.compose.foundation.Image(
                            bitmap = image.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp)),
                        )
                    } else {
                        Text("+", style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
            SecondaryButton(
                text = strings.customIconPick,
                onClick = {
                    onExternal()
                    picker.launch("image/*")
                },
                modifier = Modifier.weight(1f),
            )
        }

        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 40) name = it },
            singleLine = true,
            label = { Text(strings.customIconName) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = strings.customIconNameOnly,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(text = strings.cancel, onClick = onDismiss, modifier = Modifier.weight(1f))
            PrimaryButton(
                text = strings.customIconCreate,
                enabled = pickedUri != null || name.isNotBlank(),
                onClick = {
                    val uri = pickedUri
                    val saved = uri == null || CustomShortcut.saveIcon(context, uri)
                    if (!saved) {
                        onResult(CustomShortcut.PinResult.FAILED)
                        return@PrimaryButton
                    }
                    onResult(CustomShortcut.pin(context, name))
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Backup and restore.
 *
 * Export writes an encrypted archive of the whole vault to the cache folder
 * and opens the system share sheet, so it can be saved to a drive or sent to
 * another phone. Restore picks a backup file, asks for its passphrase, and
 * replaces the vault; the vault is then locked and the app asks for the
 * passcode of the restored vault.
 */
@Composable
private fun BackupSheet(vm: VaultViewModel, onDismiss: () -> Unit) {
    val strings = LocalStrings.current
    val context = LocalContext.current
    var mode by remember { mutableStateOf("menu") } // menu | export | restore
    var passphrase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }

    val backupPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        vm.endExternalIntent()
        if (uri != null) {
            pickedUri = uri
            error = null
        }
    }

    ModalSheet(onDismiss = onDismiss) {
        SheetHandle()
        when (mode) {
            "menu" -> {
                Text(strings.backupRestore, style = MaterialTheme.typography.headlineSmall)
                MenuGrid {
                    MenuGridRow {
                        MenuTile(
                            text = strings.backupExportTitle,
                            icon = androidx.compose.material.icons.Icons.Filled.Share,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                passphrase = ""
                                error = null
                                mode = "export"
                            },
                        )
                        MenuTile(
                            text = strings.backupRestoreTitle,
                            icon = androidx.compose.material.icons.Icons.Filled.Refresh,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                passphrase = ""
                                error = null
                                pickedUri = null
                                mode = "restore"
                            },
                        )
                    }
                }
                TextButtonRow(text = strings.cancel, onClick = onDismiss)
            }

            "export" -> {
                Text(strings.backupExportTitle, style = MaterialTheme.typography.headlineSmall)
                NoticeBox(strings.backupExportBody)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    singleLine = true,
                    label = { Text(strings.backupPassphrase) },
                    placeholder = { Text(strings.backupPassphraseHint) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = strings.backupWarning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(
                        text = strings.cancel,
                        onClick = { mode = "menu" },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton(
                        text = if (working) strings.encrypting else strings.backupExport,
                        enabled = !working && passphrase.length >= 6,
                        onClick = {
                            working = true
                            error = null
                            vm.exportBackupFile(passphrase) { file ->
                                working = false
                                if (file == null) {
                                    error = strings.backupExportFailed
                                    return@exportBackupFile
                                }
                                runCatching {
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file,
                                    )
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = BackupPackage.MIME
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, strings.backupShareNote)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    vm.beginExternalIntent()
                                    context.startActivity(
                                        Intent.createChooser(intent, strings.backupShareNote),
                                    )
                                    onDismiss()
                                }.onFailure { error = strings.backupExportFailed }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            else -> {
                Text(strings.backupRestoreTitle, style = MaterialTheme.typography.headlineSmall)
                NoticeBox(strings.backupRestoreBody, warning = true)
                SecondaryButton(
                    text = pickedUri?.let { uri ->
                        uri.lastPathSegment?.substringAfterLast('/') ?: strings.backupPick
                    } ?: strings.backupPick,
                    onClick = {
                        vm.beginExternalIntent()
                        backupPicker.launch(arrayOf("*/*"))
                    },
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    singleLine = true,
                    label = { Text(strings.backupPassphrase) },
                    placeholder = { Text(strings.backupPassphraseHint) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(
                        text = strings.cancel,
                        onClick = { mode = "menu" },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton(
                        text = if (working) strings.checking else strings.backupRestoreAction,
                        enabled = !working && passphrase.length >= 6 && pickedUri != null,
                        onClick = {
                            val uri = pickedUri ?: return@PrimaryButton
                            working = true
                            error = null
                            vm.importBackupFile(uri, passphrase) { count, failure ->
                                working = false
                                if (count >= 0) {
                                    onDismiss()
                                    vm.showMessage(strings.backupRestored(count))
                                } else {
                                    error = if (failure == "WRONG_PASS") {
                                        strings.backupWrongPass
                                    } else {
                                        strings.backupFailed
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
