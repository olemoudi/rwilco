package dev.rwilco.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import dev.rwilco.R
import dev.rwilco.model.ActivityKind
import dev.rwilco.model.Evidence
import dev.rwilco.model.TrustAdvice
import dev.rwilco.model.Voucher
import dev.rwilco.model.VoucherRecord
import dev.rwilco.model.trustAdvice
import dev.rwilco.model.TriggerRule
import dev.rwilco.model.resetsRoutine
import dev.rwilco.ui.components.NoBounce
import dev.rwilco.ui.components.PresetChip
import dev.rwilco.ui.components.SheetBounds
import dev.rwilco.ui.theme.Tokens
import dev.rwilco.ui.theme.routineColor
import dev.rwilco.notify.hasUsageAccess
import java.time.LocalDate
import java.time.LocalTime

/**
 * «Se marca sola cuando…» (0.217.0, `Evidence.kt`): everything that can count a routine as done
 * without a tap — its places marked «cuenta como hecho», which are rules and keep their indices
 * in [rules], and its other evidence. The «cualquiera / todas en X» choice sits over the list
 * once there are two things to combine, because it changes what the list means.
 *
 * Each row says how far it is trusted. A place says it in its own row and changes it in its own
 * sheet (`TrustChoice`); a piece of evidence with no sheet of its own changes it with the chip.
 */
@Composable
internal fun EvidenceSection(
    rules: List<TriggerRule>,
    evidence: List<Evidence>,
    allWithin: Int?,
    onAllWithin: (Int?) -> Unit,
    today: LocalDate,
    defaultTime: LocalTime,
    onAdd: () -> Unit,
    onEditRule: (Int) -> Unit,
    onRemoveRule: (Int) -> Unit,
    onAddCondition: (Int) -> Unit,
    onEditCondition: (Int, Int) -> Unit,
    onRemoveCondition: (Int, Int) -> Unit,
    onEvidenceConfirm: (String, Boolean) -> Unit,
    onRemoveEvidence: (String) -> Unit,
    /** A contact's card: a call is all it is offered, and the empty line says so. */
    contact: Boolean = false,
    /** What each voucher has done so far, by `voucherKey` (E3): said under its row, with advice. */
    records: Map<String, VoucherRecord> = emptyMap(),
    /** The key a row is filed under, asked of the routine as saved: null for one not saved yet. */
    keyOf: (Voucher) -> String? = { null },
    onRuleConfirm: (Int, Boolean) -> Unit = { _, _ -> },
) {
    val spacing = Tokens.spacing
    val places = rules.indices.filter { rules[it].resetsRoutine }
    Column {
        if (places.size + evidence.size > 1) AllPlacesChoice(allWithin, onAllWithin)
        if (places.isEmpty() && evidence.isEmpty()) {
            Text(
                text = stringResource(if (contact) R.string.editor_evidence_empty_contact else R.string.editor_evidence_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = spacing.sm),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            for (index in places) {
                Column {
                TriggerEditRow(
                    rule = rules[index],
                    today = today,
                    defaultTime = defaultTime,
                    warning = null,
                    onEdit = { onEditRule(index) },
                    onRemove = { onRemoveRule(index) },
                    onAddCondition = { onAddCondition(index) },
                    onEditCondition = { conditionIndex -> onEditCondition(index, conditionIndex) },
                    onRemoveCondition = { conditionIndex -> onRemoveCondition(index, conditionIndex) },
                )
                keyOf(Voucher.Place(index))?.let { records[it] }?.let { record ->
                    RecordLine(record, confirm = rules[index].confirm, onConfirm = { onRuleConfirm(index, it) })
                }
                }
            }
            for (piece in evidence) {
                Column {
                    EvidenceRow(piece, onConfirm = { onEvidenceConfirm(piece.id, it) }, onRemove = { onRemoveEvidence(piece.id) })
                    keyOf(Voucher.Source(piece.id))?.let { records[it] }?.let { record ->
                        RecordLine(record, confirm = piece.confirm, onConfirm = { onEvidenceConfirm(piece.id, it) })
                    }
                }
            }
        }
        // A device is only heard with the permission; taken away in system settings, the row
        // would go on saying something nothing listens for. Said here, where it is written.
        if (evidence.any { it is Evidence.Bluetooth }) BluetoothPermissionRow()
        if (places.isNotEmpty() || evidence.isNotEmpty()) Spacer(Modifier.height(spacing.sm))
        OutlinedButton(
            onClick = onAdd,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(Tokens.strokes.control, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.sizes.control),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Spacer(Modifier.width(spacing.sm))
            Text(text = stringResource(R.string.editor_evidence_add), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * What a voucher has done (E3, 0.223.0): "la marcó 5 veces · 2 deshechas · dijiste que no 1", and
 * under it, when the numbers say it plainly, the change of trust they suggest with the button
 * that makes it.
 */
@Composable
private fun RecordLine(record: VoucherRecord, confirm: Boolean, onConfirm: (Boolean) -> Unit) {
    val spacing = Tokens.spacing
    val parts = buildList {
        if (record.counted > 0) add(androidx.compose.ui.res.pluralStringResource(R.plurals.evidence_record_counted, record.counted, record.counted))
        if (record.undone > 0) add(androidx.compose.ui.res.pluralStringResource(R.plurals.evidence_record_undone, record.undone, record.undone))
        if (record.declined > 0) add(androidx.compose.ui.res.pluralStringResource(R.plurals.evidence_record_declined, record.declined, record.declined))
    }
    if (parts.isEmpty()) return
    Column(Modifier.padding(start = spacing.md, top = spacing.xs)) {
        Text(
            text = parts.joinToString(stringResource(R.string.common_separator)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (trustAdvice(record, confirm)) {
            TrustAdvice.ASK_FIRST -> AdviceRow(stringResource(R.string.evidence_advice_ask), stringResource(R.string.evidence_trust_ask)) { onConfirm(true) }
            TrustAdvice.COUNT_ALONE -> AdviceRow(stringResource(R.string.evidence_advice_alone), stringResource(R.string.evidence_trust_alone)) { onConfirm(false) }
            null -> Unit
        }
    }
}

@Composable
private fun AdviceRow(said: String, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(said, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = onClick, modifier = Modifier.heightIn(min = Tokens.sizes.touch)) { Text(action) }
    }
}

/** One piece of evidence that is not a place: what it watches, and the chip that says how far it is trusted. */
@Composable
private fun EvidenceRow(evidence: Evidence, onConfirm: (Boolean) -> Unit, onRemove: () -> Unit) {
    val spacing = Tokens.spacing
    val title = evidenceTitle(evidence)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(Tokens.strokes.control, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = spacing.md, top = spacing.sm, bottom = spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EvidenceKeycap(evidenceIcon(evidence), tint = evidenceTint(evidence))
                Spacer(Modifier.width(spacing.md))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.evidence_remove_named, title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.padding(top = spacing.xs, end = spacing.md),
            ) {
                PresetChip(label = stringResource(R.string.evidence_trust_alone), selected = !evidence.confirm, onClick = { onConfirm(false) })
                PresetChip(label = stringResource(R.string.evidence_trust_ask), selected = evidence.confirm, onClick = { onConfirm(true) })
            }
        }
    }
}

@Composable
private fun EvidenceKeycap(icon: ImageVector, tint: androidx.compose.ui.graphics.Color) {
    val size = Tokens.sizes.keycap
    Box(
        modifier = Modifier
            .size(size)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(Tokens.sizes.glyph))
    }
}

/** What a piece of evidence watches, in a row's words. */
@Composable
internal fun evidenceTitle(evidence: Evidence): String = when (evidence) {
    is Evidence.OtherRoutine -> stringResource(R.string.evidence_routine_row, evidence.text)
    is Evidence.Bluetooth ->
        if (evidence.minMinutes <= 0) stringResource(R.string.evidence_bt_row_connect, evidence.name)
        else stringResource(R.string.evidence_bt_row_for, evidence.name, minutesWords(evidence.minMinutes))
    is Evidence.AppUse ->
        if (evidence.minMinutes <= 0) stringResource(R.string.evidence_app_row_open, evidence.appName)
        else stringResource(R.string.evidence_app_row_for, evidence.appName, minutesWords(evidence.minMinutes))
    is Evidence.Call -> stringResource(R.string.evidence_call_row, evidence.name, minutesWords((evidence.minSeconds / 60).coerceAtLeast(1)))
    is Evidence.Activity -> stringResource(R.string.evidence_activity_row, stringResource(activityWord(evidence.movement)), minutesWords(evidence.minMinutes))
}

/** A kind of movement, in a row's words. */
internal fun activityWord(kind: ActivityKind): Int = when (kind) {
    ActivityKind.WALKING -> R.string.activity_walking
    ActivityKind.RUNNING -> R.string.activity_running
    ActivityKind.CYCLING -> R.string.activity_cycling
}

private fun activityIcon(kind: ActivityKind): ImageVector = when (kind) {
    ActivityKind.WALKING -> Icons.AutoMirrored.Outlined.DirectionsWalk
    ActivityKind.RUNNING -> Icons.AutoMirrored.Outlined.DirectionsRun
    ActivityKind.CYCLING -> Icons.AutoMirrored.Outlined.DirectionsBike
}

/** A length in minutes, in the words the app's chips use: "45 min", "2 h". */
@Composable
internal fun minutesWords(minutes: Int): String =
    if (minutes % 60 == 0) stringResource(R.string.countdown_hours, minutes / 60) else stringResource(R.string.countdown_minutes, minutes)

private fun evidenceIcon(evidence: Evidence): ImageVector = when (evidence) {
    is Evidence.OtherRoutine -> Icons.Outlined.Repeat
    is Evidence.Bluetooth -> Icons.Outlined.Bluetooth
    is Evidence.AppUse -> Icons.Outlined.Apps
    is Evidence.Call -> Icons.Outlined.Call
    is Evidence.Activity -> activityIcon(evidence.movement)
}

/** Another routine wears the routines' own colour; the rest stay neutral, as the app's own things do. */
@Composable
private fun evidenceTint(evidence: Evidence): androidx.compose.ui.graphics.Color = when (evidence) {
    is Evidence.OtherRoutine -> routineColor()
    is Evidence.Bluetooth, is Evidence.AppUse, is Evidence.Call, is Evidence.Activity -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** «¿Qué la marca hecha?»: the kinds of evidence a routine can be given. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EvidenceKindSheet(
    onPlace: () -> Unit,
    onRoutine: () -> Unit,
    onBluetooth: () -> Unit,
    onApp: () -> Unit,
    onCall: () -> Unit,
    onActivity: () -> Unit,
    onDismiss: () -> Unit,
    /** A contact: a call is the one thing that says it was done ("hablado"). */
    contact: Boolean = false,
) {
    PickerSheet(title = stringResource(R.string.evidence_sheet_title), onDismiss = onDismiss) {
        if (!contact) {
            PickerRow(Icons.Outlined.Place, stringResource(R.string.evidence_kind_place), stringResource(R.string.evidence_kind_place_hint), onClick = onPlace)
            PickerRow(Icons.Outlined.Repeat, stringResource(R.string.evidence_kind_routine), stringResource(R.string.evidence_kind_routine_hint), onClick = onRoutine)
            PickerRow(Icons.Outlined.Bluetooth, stringResource(R.string.evidence_kind_bluetooth), stringResource(R.string.evidence_kind_bluetooth_hint), onClick = onBluetooth)
            PickerRow(Icons.Outlined.Apps, stringResource(R.string.evidence_kind_app), stringResource(R.string.evidence_kind_app_hint), onClick = onApp)
            PickerRow(Icons.AutoMirrored.Outlined.DirectionsWalk, stringResource(R.string.evidence_kind_activity), stringResource(R.string.evidence_kind_activity_hint), onClick = onActivity)
        }
        PickerRow(Icons.Outlined.Call, stringResource(R.string.evidence_kind_call), stringResource(R.string.evidence_kind_call_hint), onClick = onCall)
    }
}

/** An app with a launcher icon: its package and its name. */
data class LaunchableApp(val packageName: String, val name: String)

/** What an app can be asked to reach: opening it, or so many minutes on screen. */
private val APP_MINUTES = listOf(0, 5, 10, 20, 30, 60)

private const val DEFAULT_APP_MINUTES = 10

/**
 * «¿Qué app?»: usage access first when it is missing (it is granted in system settings, so the
 * button opens them and the sheet looks again on the way back), then the apps by name with a
 * search over them, then how long.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AppPickerSheet(onPick: (LaunchableApp, Int) -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val spacing = Tokens.spacing
    var granted by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(context.canReadUsage()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        granted = context.canReadUsage()
        onPauseOrDispose {}
    }
    var apps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<LaunchableApp>?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        apps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { context.launchableApps() }
    }
    var query by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var minutes by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(DEFAULT_APP_MINUTES) }
    PickerSheet(title = stringResource(R.string.evidence_app_sheet_title), onDismiss = onDismiss) {
        if (!granted) {
            Text(stringResource(R.string.evidence_app_permission), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Button(
                onClick = { runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } },
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.evidence_app_open_settings)) }
            return@PickerSheet
        }
        val all = apps ?: return@PickerSheet
        val picked = all.firstOrNull { it.packageName == chosen }
        if (picked == null) {
            androidx.compose.material3.OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.evidence_app_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val shown = androidx.compose.runtime.remember(all, query) { all.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) } }
            for (app in shown) PickerRow(Icons.Outlined.Apps, app.name, null) { chosen = app.packageName }
            return@PickerSheet
        }
        PickerRow(Icons.Outlined.Apps, picked.name, null, selected = true) { chosen = null }
        Spacer(Modifier.height(spacing.sm))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            for (length in APP_MINUTES) {
                PresetChip(
                    label = if (length == 0) stringResource(R.string.evidence_app_on_open) else stringResource(R.string.evidence_app_at_least, minutesWords(length)),
                    selected = length == minutes,
                    onClick = { minutes = length },
                )
            }
        }
        Text(stringResource(R.string.evidence_app_length_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.Button(
            onClick = { onPick(picked, minutes) },
            modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.primary),
        ) { Text(stringResource(R.string.evidence_bt_add), style = MaterialTheme.typography.titleMedium) }
    }
}

private fun android.content.Context.canReadUsage(): Boolean = runCatching { hasUsageAccess() }.getOrDefault(false)

/** The apps with a launcher icon, by name, this one left out. Off the main thread: it asks the package manager. */
private fun android.content.Context.launchableApps(): List<LaunchableApp> = runCatching {
    val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    packageManager.queryIntentActivities(launcher, 0)
        .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
        .filter { it.packageName != packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.name.lowercase() }
}.getOrDefault(emptyList())

/** A person picked from the contacts: their name and the number chosen. */
data class PickedNumber(val name: String, val number: String)

private val CALL_MINUTES = listOf(1, 3, 5, 10)

/**
 * «¿Con quién?»: a number from the contacts (picked through the system's own picker, so the app
 * never reads the address book), the call log's permission, and how long a call has to last.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CallPickerSheet(onPick: (PickedNumber, Int) -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val spacing = Tokens.spacing
    var granted by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALL_LOG) == android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted = it }
    var name by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var number by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var minutes by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(1) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(PickPhone()) { uri ->
        val read = uri?.let { context.numberAt(it) } ?: return@rememberLauncherForActivityResult
        name = read.name
        number = read.number
    }
    PickerSheet(title = stringResource(R.string.evidence_call_sheet_title), onDismiss = onDismiss) {
        if (!granted) {
            Text(stringResource(R.string.evidence_call_permission), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Button(
                onClick = { ask.launch(android.Manifest.permission.READ_CALL_LOG) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.evidence_bt_allow)) }
            return@PickerSheet
        }
        val who = name
        val line = number
        if (who == null || line == null) {
            androidx.compose.material3.Button(
                onClick = { pick.launch(Unit) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.evidence_call_pick)) }
            return@PickerSheet
        }
        PickerRow(Icons.Outlined.Call, who, line, selected = true) { pick.launch(Unit) }
        Spacer(Modifier.height(spacing.sm))
        Text(stringResource(R.string.evidence_call_length), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            for (length in CALL_MINUTES) PresetChip(label = minutesWords(length), selected = length == minutes, onClick = { minutes = length })
        }
        Text(stringResource(R.string.evidence_call_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.Button(
            onClick = { onPick(PickedNumber(who, line), minutes) },
            modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.primary),
        ) { Text(stringResource(R.string.evidence_bt_add), style = MaterialTheme.typography.titleMedium) }
    }
}

/** The system's own picker, narrowed to phone numbers: its answer is readable without the contacts permission. */
private class PickPhone : androidx.activity.result.contract.ActivityResultContract<Unit, android.net.Uri?>() {
    override fun createIntent(context: android.content.Context, input: Unit): android.content.Intent =
        android.content.Intent(android.content.Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI)

    override fun parseResult(resultCode: Int, intent: android.content.Intent?): android.net.Uri? =
        intent?.data?.takeIf { resultCode == android.app.Activity.RESULT_OK }
}

private fun android.content.Context.numberAt(uri: android.net.Uri): PickedNumber? = runCatching {
    val phone = android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
    val display = android.provider.ContactsContract.Contacts.DISPLAY_NAME
    contentResolver.query(uri, arrayOf(phone, display), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val number = cursor.getString(0) ?: return@use null
        PickedNumber(cursor.getString(1) ?: number, number)
    }
}.getOrNull()

/** A paired device, by its name and address: what the sheet offers. */
data class PairedDevice(val address: String, val name: String)

/** The lengths a Bluetooth session can be asked to reach; 0 is "al conectar". */
private val LINK_MINUTES = listOf(0, 5, 10, 20, 30, 60)

/** What a new device counts after: a few minutes, which is what a car needs. */
private const val DEFAULT_LINK_MINUTES = 5

/**
 * «¿Qué dispositivo?»: the permission first when it is missing, then the paired devices, then how
 * long the link has to last. Asked here and nowhere else, because this is the only thing that
 * needs it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BluetoothPickerSheet(onPick: (PairedDevice, Int) -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val spacing = Tokens.spacing
    var granted by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(context.hasBluetoothConnect()) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted = it }
    var devices by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<PairedDevice>?>(null) }
    androidx.compose.runtime.LaunchedEffect(granted) {
        if (granted) devices = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { context.pairedDevices() }
    }
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var minutes by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(DEFAULT_LINK_MINUTES) }
    PickerSheet(title = stringResource(R.string.evidence_bt_sheet_title), onDismiss = onDismiss) {
        if (!granted) {
            Text(stringResource(R.string.evidence_bt_permission), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Button(
                onClick = { ask.launch(android.Manifest.permission.BLUETOOTH_CONNECT) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.evidence_bt_allow)) }
            return@PickerSheet
        }
        val list = devices ?: return@PickerSheet
        if (list.isEmpty()) {
            Text(stringResource(R.string.evidence_bt_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@PickerSheet
        }
        for (device in list) {
            PickerRow(Icons.Outlined.Bluetooth, device.name, device.address.takeIf { device.address == chosen }, selected = device.address == chosen) { chosen = device.address }
        }
        val picked = list.firstOrNull { it.address == chosen } ?: return@PickerSheet
        Spacer(Modifier.height(spacing.sm))
        Text(stringResource(R.string.evidence_bt_length), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            for (length in LINK_MINUTES) {
                PresetChip(
                    label = if (length == 0) stringResource(R.string.evidence_bt_on_connect) else stringResource(R.string.evidence_bt_at_least, minutesWords(length)),
                    selected = length == minutes,
                    onClick = { minutes = length },
                )
            }
        }
        Text(stringResource(R.string.evidence_bt_length_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.Button(
            onClick = { onPick(picked, minutes) },
            modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.primary),
        ) { Text(stringResource(R.string.evidence_bt_add), style = MaterialTheme.typography.titleMedium) }
    }
}

/** The permission's sentence and its button, while it is missing; nothing once it is granted. */
@Composable
private fun BluetoothPermissionRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var granted by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(context.hasBluetoothConnect()) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted = it }
    if (granted) return
    Column(Modifier.padding(top = Tokens.spacing.sm), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
        Text(stringResource(R.string.evidence_bt_permission), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        androidx.compose.material3.TextButton(
            onClick = { ask.launch(android.Manifest.permission.BLUETOOTH_CONNECT) },
            modifier = Modifier.heightIn(min = Tokens.sizes.touch),
        ) { Text(stringResource(R.string.evidence_bt_allow)) }
    }
}

private fun android.content.Context.hasBluetoothConnect(): Boolean =
    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
        androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

/** The phone's paired devices, by name; empty with no adapter or no permission. Off the main thread: it is a binder call. */
@android.annotation.SuppressLint("MissingPermission")
private fun android.content.Context.pairedDevices(): List<PairedDevice> = runCatching {
    val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return emptyList()
    adapter.bondedDevices.orEmpty().map { PairedDevice(it.address, it.name ?: it.address) }.sortedBy { it.name.lowercase() }
}.getOrDefault(emptyList())

/** «¿Qué rutina cuenta también?»: the other routines, by their words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoutinePickerSheet(routines: List<RoutineChoice>, onPick: (RoutineChoice) -> Unit, onDismiss: () -> Unit) {
    PickerSheet(title = stringResource(R.string.evidence_routine_sheet_title), onDismiss = onDismiss) {
        if (routines.isEmpty()) {
            Text(
                text = stringResource(R.string.evidence_routine_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (routine in routines) PickerRow(Icons.Outlined.Repeat, routine.text, null) { onPick(routine) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val spacing = Tokens.spacing
    NoBounce {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            SheetBounds(
                modifier = Modifier
                    .padding(horizontal = spacing.screen)
                    .navigationBarsPadding()
                    .padding(bottom = spacing.xl),
            ) {
                Text(text = title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(spacing.lg))
                Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) { content() }
            }
        }
    }
}

@Composable
private fun PickerRow(icon: ImageVector, title: String, hint: String?, selected: Boolean = false, onClick: () -> Unit) {
    val haptics = Tokens.haptics
    val spacing = Tokens.spacing
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = {
            haptics.perform(HapticFeedbackType.Confirm)
            onClick()
        },
        shape = MaterialTheme.shapes.medium,
        color = if (selected) scheme.surfaceContainerHighest else scheme.surfaceContainerHigh,
        border = BorderStroke(Tokens.strokes.edge, if (selected) scheme.outline else scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = Tokens.sizes.primary)
                .padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EvidenceKeycap(icon, tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(spacing.md))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

private val ACTIVITY_MINUTES = listOf(10, 20, 30, 45, 60)

/** «¿Qué actividad?»: the permission first, then walking, running or cycling, then how long. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ActivityPickerSheet(onPick: (ActivityKind, Int) -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val spacing = Tokens.spacing
    var granted by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACTIVITY_RECOGNITION) == android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted = it }
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<ActivityKind?>(null) }
    var minutes by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(Evidence.DEFAULT_ACTIVITY_MINUTES) }
    PickerSheet(title = stringResource(R.string.evidence_activity_sheet_title), onDismiss = onDismiss) {
        if (!granted) {
            Text(stringResource(R.string.evidence_activity_permission), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Button(
                onClick = { ask.launch(android.Manifest.permission.ACTIVITY_RECOGNITION) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.evidence_bt_allow)) }
            return@PickerSheet
        }
        for (kind in ActivityKind.entries) {
            PickerRow(activityIcon(kind), stringResource(activityWord(kind)), null, selected = kind == chosen) { chosen = kind }
        }
        val picked = chosen ?: return@PickerSheet
        Spacer(Modifier.height(spacing.sm))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            for (length in ACTIVITY_MINUTES) PresetChip(label = minutesWords(length), selected = length == minutes, onClick = { minutes = length })
        }
        Text(stringResource(R.string.evidence_activity_length_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.Button(
            onClick = { onPick(picked, minutes) },
            modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.sizes.primary),
        ) { Text(stringResource(R.string.evidence_bt_add), style = MaterialTheme.typography.titleMedium) }
    }
}

/**
 * "Con margen" under a routine's span (D4, 0.221.0): a switch, and once on, the ideal below the
 * limit — "cada 2–3 semanas". The line under it says what the two numbers do, because the
 * difference between them is the whole of the feature.
 */
@Composable
internal fun FlexibleSpanRow(since: dev.rwilco.model.Recurrence.Since, onIdeal: (Int?) -> Unit) {
    val spacing = Tokens.spacing
    val ideal = since.ideal
    Column(Modifier.padding(top = spacing.md), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = Tokens.sizes.touch)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.flexible_span_label), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(if (ideal == null) R.string.flexible_span_off_hint else R.string.flexible_span_on_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = ideal != null,
                onCheckedChange = { on -> onIdeal(if (on) (since.amount * 2 / 3).coerceIn(1, since.amount - 1) else null) },
            )
        }
        if (ideal != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.flexible_span_ideal),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                dev.rwilco.ui.components.Stepper(
                    valueLabel = "$ideal",
                    onDecrement = { onIdeal(ideal - 1) },
                    onIncrement = { onIdeal(ideal + 1) },
                    decrementEnabled = ideal > 1,
                    incrementEnabled = ideal < since.amount - 1,
                )
            }
            Text(
                text = stringResource(dev.rwilco.ui.format.rangeRes(since.unit), ideal, since.amount),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
