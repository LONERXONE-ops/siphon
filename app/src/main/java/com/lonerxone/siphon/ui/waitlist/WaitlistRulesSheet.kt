package com.lonerxone.siphon.ui.waitlist

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.lonerxone.siphon.data.db.entity.RuleType
import com.lonerxone.siphon.data.db.entity.SavedNetwork
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkState
import com.lonerxone.siphon.data.repository.RuleEvaluator
import com.lonerxone.siphon.ui.components.SiphonCard
import com.lonerxone.siphon.ui.components.SiphonPrimaryButton
import com.lonerxone.siphon.ui.components.SiphonSecondaryButton
import com.lonerxone.siphon.ui.theme.AccentError
import com.lonerxone.siphon.ui.theme.AccentSuccess
import com.lonerxone.siphon.ui.theme.AccentWarning
import com.lonerxone.siphon.ui.theme.DarkBackground
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkElevated
import com.lonerxone.siphon.ui.theme.DarkSurface
import com.lonerxone.siphon.ui.theme.OnAccent
import com.lonerxone.siphon.ui.theme.PrimaryGradientStart
import com.lonerxone.siphon.ui.theme.TextMuted
import com.lonerxone.siphon.ui.theme.TextPrimary
import com.lonerxone.siphon.ui.theme.TextSecondary
import java.util.UUID

fun summarizeRule(rule: WaitlistRule): String {
    val parts = mutableListOf<String>()
    if (rule.ruleType == RuleType.SPECIFIC_WIFI) {
        val ssids = rule.parsedSsids()
        parts.add(if (ssids.isEmpty()) "Saved Wi-Fi" else ssids.joinToString(", "))
    } else {
        parts.add("Any Wi-Fi")
    }
    if (rule.allowMetered) parts.add("Hotspots OK")
    if (rule.requireCharging) parts.add("Charging")
    val start = rule.windowStartMinutes
    val end = rule.windowEndMinutes
    if (start != null && end != null && start != end) {
        parts.add("${RuleEvaluator.formatMinutes(start)} to ${RuleEvaluator.formatMinutes(end)}")
    }
    return parts.joinToString(" • ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WaitlistRulesSheet(
    rules: List<WaitlistRule>,
    savedNetworks: List<SavedNetwork>,
    defaultRuleId: String?,
    networkState: NetworkState,
    onDismiss: () -> Unit,
    onSetDefaultRule: (String?) -> Unit,
    onSaveRule: (WaitlistRule) -> Unit,
    onDeleteRule: (String) -> Unit,
    onAddNetwork: (ssid: String, label: String) -> Unit,
    onDeleteNetwork: (String) -> Unit,
    onRefreshNetwork: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var editingRule by remember { mutableStateOf<WaitlistRule?>(null) }
    var showNewRuleDialog by remember { mutableStateOf(false) }
    var manualSsid by remember { mutableStateOf("") }

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasLocationPermission = granted
        if (granted) onRefreshNetwork()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DarkSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp)
        ) {
            Text(
                text = "Waitlist Rules & Wi-Fi",
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Choose when parked links start automatically. Everything stays flexible, and you can switch rules per link anytime.",
                fontSize = 12.sp,
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(20.dp))

            // ---- Section 1: Default auto-start rule
            Text(
                text = "Default rule for new links",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(10.dp))

            RuleOptionRow(
                title = "Any Wi-Fi",
                subtitle = "Auto-starts whenever connected to any usable Wi-Fi",
                selected = defaultRuleId == null,
                onClick = { onSetDefaultRule(null) }
            )

            rules.forEach { rule ->
                Spacer(modifier = Modifier.height(8.dp))
                RuleOptionRow(
                    title = rule.name,
                    subtitle = summarizeRule(rule),
                    selected = defaultRuleId == rule.id,
                    onClick = { onSetDefaultRule(rule.id) },
                    onEdit = { editingRule = rule },
                    onDelete = { onDeleteRule(rule.id) }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            SiphonSecondaryButton(
                text = "Create custom rule",
                onClick = { showNewRuleDialog = true },
                modifier = Modifier.fillMaxWidth(),
                icon = {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        tint = TextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )

            Spacer(modifier = Modifier.height(24.dp))

            // ---- Section 2: Saved Wi-Fi networks
            Text(
                text = "Saved Wi-Fi networks",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Save specific Wi-Fi names (like Home or Office) to use in Specific Wi-Fi rules.",
                fontSize = 12.sp,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (networkState.isWifi && networkState.ssid.isNullOrBlank() && !hasLocationPermission) {
                SiphonCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = AccentWarning,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Location needed for Wi-Fi name",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                            Text(
                                text = "Android requires Location permission to read your connected Wi-Fi SSID.",
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SiphonPrimaryButton(
                        text = "Allow Wi-Fi name detection",
                        onClick = { locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            val currentSsid = networkState.ssid
            val alreadySaved = !currentSsid.isNullOrBlank() &&
                savedNetworks.any { it.ssid.equals(currentSsid, ignoreCase = true) }

            if (!currentSsid.isNullOrBlank() && !alreadySaved) {
                SiphonPrimaryButton(
                    text = "Add current Wi-Fi ($currentSsid)",
                    onClick = { onAddNetwork(currentSsid, currentSsid) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (savedNetworks.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    savedNetworks.forEach { net ->
                        val isCurrent = !currentSsid.isNullOrBlank() &&
                            net.ssid.equals(currentSsid, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(DarkElevated)
                                .border(
                                    1.dp,
                                    if (isCurrent) AccentSuccess else DarkBorder,
                                    RoundedCornerShape(18.dp)
                                )
                                .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Wifi,
                                contentDescription = null,
                                tint = if (isCurrent) AccentSuccess else TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = net.ssid,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove",
                                tint = TextMuted,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { onDeleteNetwork(net.id) }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = manualSsid,
                    onValueChange = { manualSsid = it },
                    placeholder = { Text("Enter Wi-Fi name (SSID)", color = TextMuted, fontSize = 13.sp) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = TextSecondary,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = TextPrimary
                    )
                )
                SiphonSecondaryButton(
                    text = "Add",
                    enabled = manualSsid.isNotBlank(),
                    onClick = {
                        val trimmed = manualSsid.trim()
                        if (trimmed.isNotBlank()) {
                            onAddNetwork(trimmed, trimmed)
                            manualSsid = ""
                        }
                    }
                )
            }
        }
    }

    if (showNewRuleDialog || editingRule != null) {
        RuleEditorDialog(
            initial = editingRule,
            savedNetworks = savedNetworks,
            currentSsid = networkState.ssid,
            onDismiss = {
                showNewRuleDialog = false
                editingRule = null
            },
            onSave = { rule ->
                onSaveRule(rule)
                showNewRuleDialog = false
                editingRule = null
            }
        )
    }
}

@Composable
private fun RuleOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) DarkElevated else DarkBackground)
            .border(1.dp, if (selected) TextPrimary else DarkBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (selected) PrimaryGradientStart else Color.Transparent)
                .border(1.5.dp, if (selected) PrimaryGradientStart else TextMuted, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = OnAccent,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (onEdit != null) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                Icons.Default.Edit,
                contentDescription = "Edit rule",
                tint = TextSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(onClick = onEdit)
            )
        }
        if (onDelete != null) {
            Spacer(modifier = Modifier.width(10.dp))
            Icon(
                Icons.Default.Delete,
                contentDescription = "Delete rule",
                tint = AccentError,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(onClick = onDelete)
            )
        }
    }
}

@Composable
private fun RuleEditorDialog(
    initial: WaitlistRule?,
    savedNetworks: List<SavedNetwork>,
    currentSsid: String?,
    onDismiss: () -> Unit,
    onSave: (WaitlistRule) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var ruleType by remember { mutableStateOf(initial?.ruleType ?: RuleType.SPECIFIC_WIFI) }
    var allowMetered by remember { mutableStateOf(initial?.allowMetered ?: false) }
    var requireCharging by remember { mutableStateOf(initial?.requireCharging ?: false) }
    var useWindow by remember { mutableStateOf(initial?.windowStartMinutes != null && initial.windowEndMinutes != null) }
    var startHour by remember { mutableStateOf((initial?.windowStartMinutes ?: (23 * 60)) / 60) }
    var endHour by remember { mutableStateOf((initial?.windowEndMinutes ?: (6 * 60)) / 60) }

    val selectedSsids = remember {
        mutableStateListOf<String>().apply {
            initial?.parsedSsids()?.let { addAll(it) }
            if (isEmpty() && !currentSsid.isNullOrBlank()) add(currentSsid)
        }
    }
    var extraSsid by remember { mutableStateOf("") }

    val allCandidateSsids = remember(savedNetworks, currentSsid, selectedSsids.size) {
        (savedNetworks.map { it.ssid } + listOfNotNull(currentSsid) + selectedSsids)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkElevated,
        title = {
            Text(
                text = if (initial == null) "New waitlist rule" else "Edit rule",
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Rule name", color = TextSecondary) },
                    placeholder = { Text("e.g. Home Wi-Fi, Overnight", color = TextMuted) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkSurface,
                        unfocusedContainerColor = DarkSurface,
                        focusedBorderColor = TextSecondary,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = TextPrimary
                    )
                )

                // Network mode pills
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeChip(
                        label = "Any Wi-Fi",
                        selected = ruleType == RuleType.ANY_WIFI,
                        onClick = { ruleType = RuleType.ANY_WIFI },
                        modifier = Modifier.weight(1f)
                    )
                    ModeChip(
                        label = "Specific Wi-Fi",
                        selected = ruleType == RuleType.SPECIFIC_WIFI,
                        onClick = { ruleType = RuleType.SPECIFIC_WIFI },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (ruleType == RuleType.SPECIFIC_WIFI) {
                    Text(
                        text = "Allowed Wi-Fi networks",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary
                    )
                    if (allCandidateSsids.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            allCandidateSsids.forEach { ssid ->
                                val picked = selectedSsids.any { it.equals(ssid, ignoreCase = true) }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (picked) PrimaryGradientStart else DarkSurface)
                                        .border(1.dp, if (picked) PrimaryGradientStart else DarkBorder, RoundedCornerShape(16.dp))
                                        .clickable {
                                            if (picked) {
                                                selectedSsids.removeAll { it.equals(ssid, ignoreCase = true) }
                                            } else {
                                                selectedSsids.add(ssid)
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = ssid,
                                        fontSize = 12.sp,
                                        fontWeight = if (picked) FontWeight.Bold else FontWeight.Normal,
                                        color = if (picked) OnAccent else TextPrimary
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = extraSsid,
                            onValueChange = { extraSsid = it },
                            placeholder = { Text("Type Wi-Fi name", color = TextMuted, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = DarkSurface,
                                unfocusedContainerColor = DarkSurface,
                                focusedBorderColor = TextSecondary,
                                unfocusedBorderColor = DarkBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                cursorColor = TextPrimary
                            )
                        )
                        TextButton(
                            onClick = {
                                val t = extraSsid.trim()
                                if (t.isNotBlank() && selectedSsids.none { it.equals(t, ignoreCase = true) }) {
                                    selectedSsids.add(t)
                                }
                                extraSsid = ""
                            }
                        ) {
                            Text("Add", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                ToggleLine(
                    title = "Allow metered Wi-Fi",
                    subtitle = "Also start on phone hotspots",
                    checked = allowMetered,
                    onCheckedChange = { allowMetered = it }
                )

                ToggleLine(
                    title = "Only while charging",
                    subtitle = "Wait until phone is plugged in",
                    checked = requireCharging,
                    onCheckedChange = { requireCharging = it }
                )

                ToggleLine(
                    title = "Schedule time window",
                    subtitle = if (useWindow) {
                        "${RuleEvaluator.formatMinutes(startHour * 60)} – ${RuleEvaluator.formatMinutes(endHour * 60)}"
                    } else {
                        "Run at any hour"
                    },
                    checked = useWindow,
                    onCheckedChange = { useWindow = it }
                )

                if (useWindow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HourStepper(
                            label = "From",
                            hour = startHour,
                            onChange = { startHour = (it + 24) % 24 },
                            modifier = Modifier.weight(1f)
                        )
                        HourStepper(
                            label = "To",
                            hour = endHour,
                            onChange = { endHour = (it + 24) % 24 },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            SiphonPrimaryButton(
                text = "Save rule",
                onClick = {
                    val trimmedExtra = extraSsid.trim()
                    if (trimmedExtra.isNotBlank() && selectedSsids.none { it.equals(trimmedExtra, ignoreCase = true) }) {
                        selectedSsids.add(trimmedExtra)
                    }
                    val finalName = name.trim().ifBlank {
                        if (ruleType == RuleType.SPECIFIC_WIFI && selectedSsids.isNotEmpty()) {
                            selectedSsids.first()
                        } else if (useWindow) {
                            "Scheduled Wi-Fi"
                        } else {
                            "Custom rule"
                        }
                    }
                    onSave(
                        WaitlistRule(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            name = finalName,
                            ruleType = ruleType,
                            allowMetered = allowMetered,
                            requireCharging = requireCharging,
                            windowStartMinutes = if (useWindow) startHour * 60 else null,
                            windowEndMinutes = if (useWindow) endHour * 60 else null,
                            allowedSsids = if (ruleType == RuleType.SPECIFIC_WIFI) {
                                selectedSsids.joinToString("\n")
                            } else {
                                ""
                            }
                        )
                    )
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) PrimaryGradientStart else DarkSurface)
            .border(1.dp, if (selected) PrimaryGradientStart else DarkBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) OnAccent else TextSecondary
        )
    }
}

@Composable
private fun ToggleLine(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
            Text(text = subtitle, fontSize = 11.sp, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = DarkBackground,
                checkedTrackColor = PrimaryGradientStart,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = DarkSurface
            )
        )
    }
}

@Composable
private fun HourStepper(
    label: String,
    hour: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DarkSurface)
            .border(1.dp, DarkBorder, RoundedCornerShape(12.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = label, fontSize = 10.sp, color = TextMuted)
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "−",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier
                    .clickable { onChange(hour - 1) }
                    .padding(horizontal = 4.dp)
            )
            Text(
                text = RuleEvaluator.formatMinutes(hour * 60),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Text(
                text = "+",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier
                    .clickable { onChange(hour + 1) }
                    .padding(horizontal = 4.dp)
            )
        }
    }
}
