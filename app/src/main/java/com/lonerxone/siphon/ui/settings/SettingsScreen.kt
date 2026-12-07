package com.lonerxone.siphon.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.lonerxone.siphon.ui.components.BrandMark
import com.lonerxone.siphon.ui.components.ExpandableCard
import com.lonerxone.siphon.ui.components.SiphonSecondaryButton
import com.lonerxone.siphon.ui.components.formatFileSize
import com.lonerxone.siphon.ui.components.pressable
import com.lonerxone.siphon.ui.theme.AccentError
import com.lonerxone.siphon.ui.theme.AccentSuccess
import com.lonerxone.siphon.ui.theme.AccentWarning
import com.lonerxone.siphon.ui.theme.DarkBackground
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkElevated
import com.lonerxone.siphon.ui.theme.OnAccent
import com.lonerxone.siphon.ui.theme.PrimaryGradientEnd
import com.lonerxone.siphon.ui.theme.PrimaryGradientStart
import com.lonerxone.siphon.ui.theme.SiphonMotion
import com.lonerxone.siphon.ui.theme.TextMuted
import com.lonerxone.siphon.ui.theme.TextPrimary
import com.lonerxone.siphon.ui.theme.TextSecondary
import com.lonerxone.siphon.ui.waitlist.WaitlistRulesSheet
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun folderNameFromUri(uriString: String?): String? {
    if (uriString == null) return null
    return try {
        val id = DocumentsContract.getTreeDocumentId(Uri.parse(uriString))
        val path = id.substringAfter(':', id)
        val name = path.substringAfterLast('/')
        if (name.isBlank()) "Storage root" else name
    } catch (e: Exception) {
        null
    }
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val prefs by viewModel.userPreferences.collectAsState()
    val prefsLoaded by viewModel.preferencesLoaded.collectAsState()
    val engineState by viewModel.engineUpdateState.collectAsState()
    val rules by viewModel.rules.collectAsState()
    val savedNetworks by viewModel.savedNetworks.collectAsState()
    val networkState by viewModel.networkState.collectAsState()
    val context = LocalContext.current

    var showRulesSheet by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var logsContent by remember { mutableStateOf("") }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            viewModel.setSdFolderUri(uri)
        }
    }

    // Battery optimisation status, refreshed every time the user comes back to the app
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var batteryUnrestricted by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    LifecycleResumeEffect(Unit) {
        batteryUnrestricted = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }

    val savedUri = prefs.sdFolderUri
    val usingPhoneStorage = savedUri == null || Uri.parse(savedUri).scheme == "siphon"
    val sdMounted = remember(savedUri) { viewModel.isSdCardMounted }
    val sdFree = remember(savedUri) { viewModel.sdCardFreeBytes }
    val phoneFree = remember(savedUri) { viewModel.phoneFreeBytes }

    // A quick check with no file access, so the answer never flips back and forth
    val folderReady = remember(savedUri) {
        savedUri != null && !usingPhoneStorage &&
            context.contentResolver.persistedUriPermissions.any {
                it.uri.toString() == savedUri && it.isWritePermission
            }
    }
    val folderName = remember(savedUri) { folderNameFromUri(savedUri) }

    var engineVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(engineState) {
        engineVersion = withContext(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().versionName(context)
            } catch (e: Exception) {
                null
            }
        }
    }

    val locationStatus = when {
        !prefsLoaded -> "Checking..."
        usingPhoneStorage -> "Phone storage (default)"
        folderReady -> "Folder selected: " + (folderName ?: "custom folder")
        else -> "Folder unavailable, using phone storage"
    }
    val locationStatusColor = when {
        !prefsLoaded -> TextMuted
        folderReady -> AccentSuccess
        usingPhoneStorage -> TextSecondary
        else -> AccentWarning
    }
    val locationDetail = when {
        !prefsLoaded -> "Reading your saved settings..."
        usingPhoneStorage && sdMounted -> "Files are saved to Download/SIPHON. An SD card is available if you want to use it."
        usingPhoneStorage -> "Files are saved to Download/SIPHON. No SD card detected."
        folderReady -> "New downloads are saved to this folder."
        else -> "The chosen folder can't be written to right now, so files go to Download/SIPHON. Choose the folder again if you want to use it."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF101016), DarkBackground, DarkBackground)
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "Settings",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimary
                )
                Text(
                    text = "Storage, network speed, engine and app updates",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(20.dp))

                SettingsGroupLabel("STORAGE AND BACKGROUND")
                Spacer(modifier = Modifier.height(8.dp))

                // ---------------- Save location
                ExpandableCard(
                    title = "Save location",
                    icon = when {
                        prefsLoaded && folderReady -> Icons.Default.CheckCircle
                        prefsLoaded && !usingPhoneStorage -> Icons.Default.SdCard
                        else -> Icons.Default.Folder
                    },
                    iconTint = when {
                        !prefsLoaded -> TextMuted
                        folderReady -> AccentSuccess
                        usingPhoneStorage -> TextPrimary
                        else -> AccentWarning
                    },
                    initiallyExpanded = true,
                    status = locationStatus,
                    statusColor = locationStatusColor
                ) {
                    Text(text = locationDetail, fontSize = 12.sp, color = TextSecondary)
                    Spacer(modifier = Modifier.height(10.dp))

                    val spaceSummary = buildString {
                        if (sdMounted && sdFree != null) {
                            append("microSD free: ${formatFileSize(sdFree)}")
                            append("  •  ")
                        }
                        append("Phone free: ${formatFileSize(phoneFree)}")
                    }
                    Text(text = spaceSummary, fontSize = 11.sp, color = TextMuted)

                    Spacer(modifier = Modifier.height(14.dp))

                    SiphonSecondaryButton(
                        text = if (sdMounted) "Choose microSD card folder" else "Choose a folder",
                        onClick = { folderPickerLauncher.launch(null) },
                        modifier = Modifier.fillMaxWidth(),
                        icon = { Icon(if (sdMounted) Icons.Default.SdCard else Icons.Default.Folder, contentDescription = null, tint = TextPrimary) }
                    )

                    if (prefsLoaded && !usingPhoneStorage) {
                        Spacer(modifier = Modifier.height(8.dp))
                        SiphonSecondaryButton(
                            text = "Use phone storage",
                            onClick = { viewModel.setSdFolderUri(Uri.parse("siphon://phone")) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Folder organization", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SettingChip("By site", prefs.subfolderOrganizeMode == "BY_SITE") { viewModel.setOrganizeMode("BY_SITE") }
                        SettingChip("By type", prefs.subfolderOrganizeMode == "BY_TYPE") { viewModel.setOrganizeMode("BY_TYPE") }
                        SettingChip("Flat folder", prefs.subfolderOrganizeMode == "FLAT") { viewModel.setOrganizeMode("FLAT") }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // ---------------- Background downloads
                ExpandableCard(
                    title = "Background downloads",
                    icon = if (batteryUnrestricted) Icons.Default.CheckCircle else Icons.Default.BatteryAlert,
                    iconTint = if (batteryUnrestricted) AccentSuccess else AccentWarning,
                    initiallyExpanded = false,
                    status = if (batteryUnrestricted) "On: SIPHON can run in the background" else "Off: downloads may stop when the screen is off",
                    statusColor = if (batteryUnrestricted) AccentSuccess else AccentWarning
                ) {
                    Text(
                        text = if (batteryUnrestricted) {
                            "Battery optimisation is off for SIPHON, so long and overnight downloads can finish and the waitlist can start by itself."
                        } else {
                            "Many phones stop background apps to save battery. Allow SIPHON to run in the background so long and overnight downloads can finish."
                        },
                        fontSize = 12.sp,
                        color = TextSecondary
                    )

                    if (!batteryUnrestricted) {
                        Spacer(modifier = Modifier.height(12.dp))
                        SiphonSecondaryButton(
                            text = "Allow background activity",
                            onClick = {
                                try {
                                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                SettingsGroupLabel("NETWORK AND SPEED")
                Spacer(modifier = Modifier.height(8.dp))

                // ---------------- Network and waitlist
                val defaultRuleName = prefs.defaultWaitlistRuleId?.let { id -> rules.firstOrNull { it.id == id }?.name } ?: "Any WiFi"
                ExpandableCard(
                    title = "Network and waitlist",
                    icon = Icons.Default.Wifi,
                    iconTint = TextPrimary,
                    initiallyExpanded = false,
                    status = "$defaultRuleName • ${prefs.concurrencyLimit} at a time",
                    statusColor = TextSecondary
                ) {
                    SiphonSecondaryButton(
                        text = "Manage waitlist rules & Wi-Fi networks",
                        onClick = { showRulesSheet = true },
                        modifier = Modifier.fillMaxWidth(),
                        icon = { Icon(Icons.Default.Tune, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp)) }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Allow metered Wi-Fi", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = TextPrimary)
                            Text("Lets the waitlist start on phone hotspots", fontSize = 12.sp, color = TextSecondary)
                        }
                        Switch(
                            checked = prefs.allowMeteredWifi,
                            onCheckedChange = { viewModel.setAllowMeteredWifi(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = DarkBackground,
                                checkedTrackColor = PrimaryGradientStart,
                                uncheckedThumbColor = TextMuted,
                                uncheckedTrackColor = DarkElevated
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Downloads at the same time: ${prefs.concurrencyLimit}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Slider(
                        value = prefs.concurrencyLimit.toFloat(),
                        onValueChange = { viewModel.setConcurrency(it.toInt()) },
                        valueRange = 1f..3f,
                        steps = 1,
                        colors = SliderDefaults.colors(
                            thumbColor = PrimaryGradientStart,
                            activeTrackColor = PrimaryGradientEnd,
                            inactiveTrackColor = DarkElevated
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text("Download segments per file", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(1, 2, 4, 6, 8).forEach { seg ->
                            SettingChip(
                                label = if (seg == 1) "1 (Single)" else "$seg segments",
                                selected = prefs.segmentCount == seg
                            ) { viewModel.setSegmentCount(seg) }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text("Speed limit", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SettingChip("Unlimited", prefs.speedLimitKbps == 0L) { viewModel.setSpeedLimit(0L) }
                        SettingChip("1 MB/s", prefs.speedLimitKbps == 1024L) { viewModel.setSpeedLimit(1024L) }
                        SettingChip("2 MB/s", prefs.speedLimitKbps == 2048L) { viewModel.setSpeedLimit(2048L) }
                        SettingChip("5 MB/s", prefs.speedLimitKbps == 5120L) { viewModel.setSpeedLimit(5120L) }
                        SettingChip("10 MB/s", prefs.speedLimitKbps == 10240L) { viewModel.setSpeedLimit(10240L) }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text("Auto-allow small files on mobile data", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SettingChip("Always ask", prefs.autoAllowMobileDataMb == null) { viewModel.setAutoAllowMobileMb(null) }
                        SettingChip("≤ 10 MB", prefs.autoAllowMobileDataMb == 10L) { viewModel.setAutoAllowMobileMb(10L) }
                        SettingChip("≤ 25 MB", prefs.autoAllowMobileDataMb == 25L) { viewModel.setAutoAllowMobileMb(25L) }
                        SettingChip("≤ 50 MB", prefs.autoAllowMobileDataMb == 50L) { viewModel.setAutoAllowMobileMb(50L) }
                        SettingChip("≤ 100 MB", prefs.autoAllowMobileDataMb == 100L) { viewModel.setAutoAllowMobileMb(100L) }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                SettingsGroupLabel("ENGINE AND UPDATES")
                Spacer(modifier = Modifier.height(8.dp))

                // ---------------- Download engine
                ExpandableCard(
                    title = "Download engine",
                    icon = Icons.Default.Refresh,
                    iconTint = TextPrimary,
                    initiallyExpanded = false,
                    status = if (engineVersion != null) "yt-dlp $engineVersion" else "yt-dlp",
                    statusColor = TextSecondary
                ) {
                    Text(
                        text = "SIPHON updates the engine by itself. If a site stops working, you can also update it manually.",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    when (val state = engineState) {
                        is EngineUpdateState.Checking -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = PrimaryGradientStart
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Updating engine...", fontSize = 13.sp, color = TextSecondary)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        is EngineUpdateState.Success -> {
                            Text(text = state.message, fontSize = 12.sp, color = AccentSuccess)
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        is EngineUpdateState.Error -> {
                            Text(text = state.error, fontSize = 12.sp, color = AccentError)
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        is EngineUpdateState.Idle -> {}
                    }

                    SiphonSecondaryButton(
                        text = "Update engine",
                        onClick = { viewModel.updateEngine() },
                        modifier = Modifier.fillMaxWidth(),
                        icon = { Icon(Icons.Default.Refresh, contentDescription = null, tint = TextPrimary) }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // ---------------- App updates
                UpdateSection()

                Spacer(modifier = Modifier.height(20.dp))
                SettingsGroupLabel("SYSTEM")
                Spacer(modifier = Modifier.height(8.dp))

                // ---------------- Diagnostics & crash logs
                ExpandableCard(
                    title = "Diagnostics and crash logs",
                    icon = Icons.Default.BugReport,
                    iconTint = TextPrimary,
                    initiallyExpanded = false,
                    status = "View, copy or share logs",
                    statusColor = TextSecondary
                ) {
                    Text(
                        text = "View recorded app events and crash reports to troubleshoot issues.",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SiphonSecondaryButton(
                        text = "Open log viewer",
                        onClick = {
                            logsContent = com.lonerxone.siphon.data.logging.AppLogger.readLogs(context)
                            showLogsDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // ---------------- About
                ExpandableCard(
                    title = "About",
                    icon = Icons.Default.Info,
                    iconTint = TextPrimary,
                    initiallyExpanded = false,
                    status = "SIPHON v${com.lonerxone.siphon.BuildConfig.VERSION_NAME}",
                    statusColor = TextSecondary
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BrandMark(boxSize = 52.dp)
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = "SIPHON",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 3.sp,
                                color = TextPrimary
                            )
                            Text(
                                text = "Download anything. Keep it private.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Version", fontSize = 11.sp, color = TextMuted)
                            Text(
                                text = com.lonerxone.siphon.BuildConfig.VERSION_NAME,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                        Column {
                            Text("Build", fontSize = 11.sp, color = TextMuted)
                            Text(
                                text = "${com.lonerxone.siphon.BuildConfig.VERSION_CODE}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                        Column {
                            Text("Made by", fontSize = 11.sp, color = TextMuted)
                            Text(
                                text = "LONERXONE",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(DarkBorder)
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "What it does",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    AboutPoint("Video, music, images and files from almost any site")
                    AboutPoint("A browser that finds media hidden inside pages")
                    AboutPoint("A waitlist that downloads by itself when you are on Wi-Fi")
                    AboutPoint("Saves to your phone or your SD card")
                    AboutPoint("No accounts, no ads, no tracking")

                    Spacer(modifier = Modifier.height(10.dp))
                    SiphonSecondaryButton(
                        text = "GitHub repository (LONERXONE)",
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/LONERXONE-ops/siphon"))
                                )
                            } catch (_: Exception) {
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        icon = { Icon(Icons.Default.OpenInNew, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp)) }
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        if (showLogsDialog) {
            AlertDialog(
                onDismissRequest = { showLogsDialog = false },
                containerColor = DarkElevated,
                title = {
                    Text("Diagnostics and crash logs", fontWeight = FontWeight.Bold, color = TextPrimary)
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .verticalScroll(rememberScrollState())
                            .clip(RoundedCornerShape(10.dp))
                            .background(DarkBackground)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = logsContent,
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("SIPHON Logs", logsContent))
                            Toast.makeText(context, "Logs copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Text("Copy", color = TextPrimary, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "SIPHON Diagnostics Log")
                                putExtra(Intent.EXTRA_TEXT, logsContent)
                            }
                            try {
                                context.startActivity(Intent.createChooser(shareIntent, "Share logs"))
                            } catch (_: Exception) {
                            }
                        }) {
                            Text("Share", color = TextPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            com.lonerxone.siphon.data.logging.AppLogger.clearLogs(context)
                            logsContent = "No log entries recorded yet."
                        }) {
                            Text("Clear", color = AccentError)
                        }
                        TextButton(onClick = { showLogsDialog = false }) {
                            Text("Close", color = TextSecondary)
                        }
                    }
                }
            )
        }

        if (showRulesSheet) {
            WaitlistRulesSheet(
                rules = rules,
                savedNetworks = savedNetworks,
                defaultRuleId = prefs.defaultWaitlistRuleId,
                networkState = networkState,
                onDismiss = { showRulesSheet = false },
                onSetDefaultRule = { viewModel.setDefaultRule(it) },
                onSaveRule = { viewModel.saveRule(it) },
                onDeleteRule = { viewModel.deleteRule(it) },
                onAddNetwork = { ssid, label -> viewModel.addSavedNetwork(ssid, label) },
                onDeleteNetwork = { viewModel.deleteSavedNetwork(it) },
                onRefreshNetwork = { viewModel.refreshNetwork() }
            )
        }
    }
}

@Composable
private fun SettingsGroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.4.sp,
        color = TextMuted,
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun SettingChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) PrimaryGradientStart else DarkElevated,
        animationSpec = SiphonMotion.fastTween(180),
        label = "chipBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) PrimaryGradientStart else DarkBorder,
        animationSpec = SiphonMotion.fastTween(180),
        label = "chipBorder"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) OnAccent else TextSecondary,
        animationSpec = SiphonMotion.fastTween(180),
        label = "chipText"
    )

    Box(
        modifier = Modifier
            .pressable(onClick = onClick)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor
        )
    }
}

@Composable
private fun AboutPoint(text: String) {
    Row(
        modifier = Modifier.padding(bottom = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = AccentSuccess,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(14.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = text, fontSize = 12.sp, color = TextSecondary)
    }
}