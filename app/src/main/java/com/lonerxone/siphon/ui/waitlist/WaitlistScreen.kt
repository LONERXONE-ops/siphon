package com.lonerxone.siphon.ui.waitlist

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.data.db.entity.DownloadStatus
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkState
import com.lonerxone.siphon.ui.components.CircleActionButton
import com.lonerxone.siphon.ui.components.MediaThumbnail
import com.lonerxone.siphon.ui.components.NetworkIndicator
import com.lonerxone.siphon.ui.components.SiphonCard
import com.lonerxone.siphon.ui.components.SiphonPrimaryButton
import com.lonerxone.siphon.ui.components.SiphonSecondaryButton
import com.lonerxone.siphon.ui.components.SiphonStatusChip
import com.lonerxone.siphon.ui.components.formatFileSize
import com.lonerxone.siphon.ui.components.pressable
import com.lonerxone.siphon.ui.theme.AccentWarning
import com.lonerxone.siphon.ui.theme.DarkBackground
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkElevated
import com.lonerxone.siphon.ui.theme.DarkSurface
import com.lonerxone.siphon.ui.theme.OnAccent
import com.lonerxone.siphon.ui.theme.PrimaryGradientStart
import com.lonerxone.siphon.ui.theme.SiphonCardBorderGradient
import com.lonerxone.siphon.ui.theme.SiphonCardGradient
import com.lonerxone.siphon.ui.theme.TextMuted
import com.lonerxone.siphon.ui.theme.TextPrimary
import com.lonerxone.siphon.ui.theme.TextSecondary

@Composable
fun WaitlistScreen(
    viewModel: WaitlistViewModel = hiltViewModel()
) {
    val waitlistItems by viewModel.waitlistItems.collectAsState()
    val activeDownloads by viewModel.activeDownloads.collectAsState()
    val networkState by viewModel.networkState.collectAsState()
    val rules by viewModel.rules.collectAsState()
    val savedNetworks by viewModel.savedNetworks.collectAsState()
    val defaultRuleId by viewModel.defaultRuleId.collectAsState()

    var showBatchDialog by remember { mutableStateOf(false) }
    var showRulesSheet by remember { mutableStateOf(false) }

    val rulesById = remember(rules) { rules.associateBy { it.id } }
    val defaultRuleName = remember(rulesById, defaultRuleId) {
        defaultRuleId?.let { rulesById[it]?.name } ?: "Any WiFi"
    }

    // Started downloads that were paused live on the Home screen, not here
    val shown = waitlistItems.filter { !(it.progress > 0f && it.status != DownloadStatus.WAITING) }
    val totalBytes = shown.sumOf { it.totalBytes }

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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Waitlist",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimary
                        )
                        val summary = if (shown.isEmpty()) {
                            "Nothing waiting"
                        } else if (totalBytes > 0L) {
                            "${shown.size} waiting  •  about ${formatFileSize(totalBytes)}"
                        } else {
                            "${shown.size} waiting"
                        }
                        Text(text = summary, fontSize = 12.sp, color = TextSecondary)
                    }

                    SiphonSecondaryButton(
                        text = "Add links",
                        onClick = { showBatchDialog = true },
                        icon = {
                            Icon(
                                Icons.Default.AddLink,
                                contentDescription = null,
                                tint = TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                StatusBanner(
                    networkState = networkState,
                    activeCount = activeDownloads.size,
                    waitlistCount = shown.size,
                    defaultRuleName = defaultRuleName,
                    onClickRules = { showRulesSheet = true }
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PillAction(label = "Rules: $defaultRuleName", onClick = { showRulesSheet = true }, highlight = true)
                    PillAction(label = "Hold all", onClick = { viewModel.pauseAll() })
                    PillAction(label = "Start all", onClick = { viewModel.resumeAll() })
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

            if (shown.isEmpty()) {
                item {
                    SiphonCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 30.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(DarkElevated),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text("Your waitlist is empty", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Choose Download later on any link or paste links here. They start automatically when your WiFi rule matches.",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(shown, key = { _, it -> it.id }) { index, item ->
                    val effectiveRuleId = item.ruleId ?: defaultRuleId
                    val ruleLabel = effectiveRuleId?.let { rulesById[it]?.name } ?: "Any WiFi"
                    Column(modifier = Modifier.animateItem()) {
                        WaitlistCard(
                            item = item,
                            position = index + 1,
                            canMoveUp = index > 0,
                            canMoveDown = index < shown.lastIndex,
                            ruleLabel = ruleLabel,
                            availableRules = rules,
                            onSelectRule = { newRuleId -> viewModel.setItemRule(item.id, newRuleId) },
                            onMoveUp = { viewModel.moveItem(shown, index, -1) },
                            onMoveDown = { viewModel.moveItem(shown, index, 1) },
                            onStartNow = { viewModel.startNow(item) },
                            onPauseToggle = {
                                if (item.status == DownloadStatus.PAUSED_BY_USER) {
                                    viewModel.resumeItem(item.id)
                                } else {
                                    viewModel.pauseItem(item.id)
                                }
                            },
                            onRemove = { viewModel.removeItem(item.id) }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(80.dp))
            }
        }

        if (showBatchDialog) {
            BatchPasteDialog(
                rules = rules,
                defaultRuleId = defaultRuleId,
                onDismiss = { showBatchDialog = false },
                onAddLinks = { text, ruleId ->
                    viewModel.addBatchLinks(text, ruleId)
                    showBatchDialog = false
                }
            )
        }

        if (showRulesSheet) {
            WaitlistRulesSheet(
                rules = rules,
                savedNetworks = savedNetworks,
                defaultRuleId = defaultRuleId,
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
private fun PillAction(label: String, onClick: () -> Unit, highlight: Boolean = false) {
    Row(
        modifier = Modifier
            .pressable(onClick = onClick)
            .clip(RoundedCornerShape(20.dp))
            .background(if (highlight) DarkSurface else DarkElevated)
            .border(1.dp, if (highlight) TextSecondary else DarkBorder, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (highlight) {
            Icon(
                Icons.Default.Tune,
                contentDescription = null,
                tint = TextPrimary,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary
        )
    }
}

@Composable
fun StatusBanner(
    networkState: NetworkState,
    activeCount: Int,
    waitlistCount: Int,
    defaultRuleName: String = "Any WiFi",
    onClickRules: () -> Unit = {}
) {
    val ssidSuffix = networkState.ssid?.let { " • $it" } ?: ""
    val title: String
    val subtitle: String
    when {
        activeCount > 0 -> {
            title = "Downloading $activeCount$ssidSuffix"
            subtitle = "Working through your list."
        }
        networkState.isUsableForDownload -> {
            title = "WiFi connected$ssidSuffix"
            subtitle = if (waitlistCount > 0) "Active rule: $defaultRuleName" else "New waitlist items start on $defaultRuleName."
        }
        networkState.isMetered && !networkState.isWifi -> {
            title = "On mobile data"
            subtitle = "Waitlist items wait for $defaultRuleName."
        }
        else -> {
            title = "Waiting for WiFi"
            subtitle = "Downloads start automatically on $defaultRuleName."
        }
    }

    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressable(onClick = onClickRules)
            .clip(shape)
            .background(SiphonCardGradient)
            .border(1.dp, SiphonCardBorderGradient, shape)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(DarkElevated)
                .border(1.dp, DarkBorder, RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            NetworkIndicator(isWifi = networkState.isWifi, iconSize = 22.dp)
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun WaitlistCard(
    item: DownloadItem,
    position: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    ruleLabel: String,
    availableRules: List<WaitlistRule>,
    onSelectRule: (String?) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onStartNow: () -> Unit,
    onPauseToggle: () -> Unit,
    onRemove: () -> Unit
) {
    val isHeld = item.status == DownloadStatus.PAUSED_BY_USER
    var ruleMenuOpen by remember { mutableStateOf(false) }

    SiphonCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 96.dp, height = 60.dp)
                    .clip(RoundedCornerShape(12.dp))
            ) {
                MediaThumbnail(item = item, modifier = Modifier.fillMaxSize())
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "#$position",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    SiphonStatusChip(status = item.status)
                    Spacer(modifier = Modifier.width(6.dp))
                    Box {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(DarkElevated)
                                .border(1.dp, DarkBorder, RoundedCornerShape(10.dp))
                                .clickable { ruleMenuOpen = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(text = "$ruleLabel ▾", fontSize = 11.sp, color = TextPrimary)
                        }
                        DropdownMenu(
                            expanded = ruleMenuOpen,
                            onDismissRequest = { ruleMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Any Wi-Fi") },
                                onClick = {
                                    ruleMenuOpen = false
                                    onSelectRule(null)
                                }
                            )
                            availableRules.forEach { rule ->
                                DropdownMenuItem(
                                    text = { Text(rule.name) },
                                    onClick = {
                                        ruleMenuOpen = false
                                        onSelectRule(rule.id)
                                    }
                                )
                            }
                        }
                    }
                    if (item.totalBytes > 0L) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = formatFileSize(item.totalBytes),
                            fontSize = 11.sp,
                            color = TextMuted
                        )
                    }
                }
            }
        }

        if (!item.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.errorMessage,
                fontSize = 11.sp,
                color = AccentWarning
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canMoveUp) {
                    CircleActionButton(
                        icon = Icons.Default.KeyboardArrowUp,
                        description = "Move up",
                        size = 32.dp,
                        onClick = onMoveUp
                    )
                }
                if (canMoveDown) {
                    CircleActionButton(
                        icon = Icons.Default.KeyboardArrowDown,
                        description = "Move down",
                        size = 32.dp,
                        onClick = onMoveDown
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleActionButton(
                    icon = Icons.Default.PlayArrow,
                    description = "Start now",
                    filled = true,
                    onClick = onStartNow
                )
                Spacer(modifier = Modifier.width(8.dp))
                CircleActionButton(
                    icon = if (isHeld) Icons.Default.PlayArrow else Icons.Default.Pause,
                    description = if (isHeld) "Release hold" else "Hold",
                    onClick = onPauseToggle
                )
                Spacer(modifier = Modifier.width(8.dp))
                CircleActionButton(
                    icon = Icons.Default.Delete,
                    description = "Remove",
                    onClick = onRemove
                )
            }
        }
    }
}

@Composable
fun BatchPasteDialog(
    rules: List<WaitlistRule>,
    defaultRuleId: String?,
    onDismiss: () -> Unit,
    onAddLinks: (String, String?) -> Unit
) {
    val context = LocalContext.current
    var rawText by remember { mutableStateOf("") }
    var selectedRuleId by remember { mutableStateOf(defaultRuleId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Park links", fontWeight = FontWeight.Bold, color = TextPrimary)
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                        if (!clip.isNullOrBlank()) {
                            rawText = if (rawText.isBlank()) clip else "$rawText\n$clip"
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.ContentPaste,
                        contentDescription = null,
                        tint = TextPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Paste", color = TextPrimary, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column {
                Text(
                    "Paste one or more links below (one per line). They park on the waitlist until your Wi-Fi rule matches.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    placeholder = { Text("https://...\nhttps://...", color = TextMuted) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(145.dp),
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

                if (rules.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Auto-start rule", fontSize = 11.sp, color = TextSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val anySelected = selectedRuleId == null
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (anySelected) PrimaryGradientStart else DarkSurface)
                                .border(1.dp, if (anySelected) PrimaryGradientStart else DarkBorder, RoundedCornerShape(14.dp))
                                .clickable { selectedRuleId = null }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                "Any Wi-Fi",
                                fontSize = 11.sp,
                                fontWeight = if (anySelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (anySelected) OnAccent else TextSecondary
                            )
                        }
                        rules.forEach { rule ->
                            val isSel = selectedRuleId == rule.id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isSel) PrimaryGradientStart else DarkSurface)
                                    .border(1.dp, if (isSel) PrimaryGradientStart else DarkBorder, RoundedCornerShape(14.dp))
                                    .clickable { selectedRuleId = rule.id }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    rule.name,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSel) OnAccent else TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            SiphonPrimaryButton(
                text = "Add to waitlist",
                onClick = { onAddLinks(rawText, selectedRuleId) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        },
        containerColor = DarkElevated
    )
}
