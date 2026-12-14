package com.lonerxone.siphon.ui.home.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.engine.MediaDetector
import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaKind
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import com.lonerxone.siphon.ui.components.AnimatedGifPreview
import com.lonerxone.siphon.ui.components.SiphonPrimaryButton
import com.lonerxone.siphon.ui.components.SiphonSecondaryButton
import com.lonerxone.siphon.ui.components.formatFileSize
import com.lonerxone.siphon.ui.home.AddSheetUiState
import com.lonerxone.siphon.ui.theme.AccentWarning
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkElevated
import com.lonerxone.siphon.ui.theme.DarkSurface
import com.lonerxone.siphon.ui.theme.OnAccent
import com.lonerxone.siphon.ui.theme.PrimaryGradientStart
import com.lonerxone.siphon.ui.theme.SiphonMediaScrim
import com.lonerxone.siphon.ui.theme.TextMuted
import com.lonerxone.siphon.ui.theme.TextPrimary
import com.lonerxone.siphon.ui.theme.TextSecondary
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddLinkBottomSheet(
    uiState: AddSheetUiState,
    waitlistRules: List<WaitlistRule> = emptyList(),
    defaultRuleId: String? = null,
    onDismiss: () -> Unit,
    onDownloadNow: (MediaMetadata, String?, String?) -> Unit,
    onDownloadLater: (MediaMetadata, String?, String?, String?) -> Unit,
    onConfirmMobileData: (MediaMetadata, String?) -> Unit,
    onDownloadSelected: (MediaMetadata, List<String>, Boolean, String?) -> Unit
) {
    if (uiState is AddSheetUiState.Idle) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = DarkSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .animateContentSize(animationSpec = tween(260))
        ) {
            AnimatedContent(
                targetState = uiState,
                contentKey = { it::class },
                transitionSpec = { fadeIn(tween(280)) togetherWith fadeOut(tween(140)) },
                label = "sheetContent"
            ) { state ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (state) {
                        is AddSheetUiState.Loading -> FetchingContent()

                        is AddSheetUiState.Error -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Couldn't read this link",
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    fontSize = 17.sp
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = state.message,
                                    color = TextSecondary,
                                    fontSize = 13.sp
                                )
                                Spacer(modifier = Modifier.height(20.dp))
                                SiphonSecondaryButton(
                                    text = "Close",
                                    onClick = onDismiss,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        is AddSheetUiState.MetadataLoaded -> {
                            val metadata = state.metadata
                            val duplicate = state.duplicateItem
                            if (duplicate != null) {
                                val dupLabel = if (duplicate.status == com.lonerxone.siphon.data.db.entity.DownloadStatus.COMPLETED) {
                                    "Already downloaded earlier: ${duplicate.title}"
                                } else {
                                    "Already in your downloads: ${duplicate.title}"
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(AccentWarning.copy(alpha = 0.14f))
                                        .border(1.dp, AccentWarning.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 9.dp)
                                ) {
                                    Text(
                                        text = dupLabel,
                                        fontSize = 12.sp,
                                        color = AccentWarning,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                            val isSelectionMode = metadata.formats.isNotEmpty() && metadata.formats.all {
                                it.formatId.startsWith("img:") ||
                                    it.formatId.startsWith("vid:") ||
                                    it.formatId.startsWith("aud:") ||
                                    it.formatId.startsWith("gif:") ||
                                    it.formatId.startsWith("gifmp4:")
                            }
                            if (isSelectionMode) {
                                SelectionContent(
                                    metadata = metadata,
                                    waitlistRules = waitlistRules,
                                    defaultRuleId = defaultRuleId,
                                    onDownloadSelected = onDownloadSelected
                                )
                            } else {
                                MetadataContent(
                                    metadata = metadata,
                                    waitlistRules = waitlistRules,
                                    defaultRuleId = defaultRuleId,
                                    onDownloadNow = onDownloadNow,
                                    onDownloadLater = onDownloadLater
                                )
                            }
                        }

                        is AddSheetUiState.MobileDataWarning -> {
                            Spacer(modifier = Modifier.height(120.dp))
                            AlertDialog(
                                onDismissRequest = onDismiss,
                                title = {
                                    Text(text = "You're on mobile data", fontWeight = FontWeight.Bold, color = TextPrimary)
                                },
                                text = {
                                    Text(
                                        text = "This download will use about ${state.sizeFormatted} of mobile data. Download anyway?",
                                        color = TextSecondary,
                                        fontSize = 14.sp
                                    )
                                },
                                confirmButton = {
                                    SiphonPrimaryButton(
                                        text = "Download anyway",
                                        onClick = { onConfirmMobileData(state.metadata, state.formatId) }
                                    )
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = { onDownloadLater(state.metadata, state.formatId, null, defaultRuleId) }
                                    ) {
                                        Text(text = "Wait for WiFi", color = AccentWarning)
                                    }
                                },
                                containerColor = DarkElevated
                            )
                        }

                        else -> {}
                    }
                }
            }
        }
    }
}

/** The download arrow turns into a pulsing magnifier while the link is being read. */
@Composable
private fun FetchingContent() {
    var showSearch by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(550)
        showSearch = true
    }

    val transition = rememberInfiniteTransition(label = "fetching")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val ring by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(100.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp + 34.dp * ring)
                    .clip(CircleShape)
                    .border(1.dp, TextPrimary.copy(alpha = (1f - ring) * 0.35f), CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .scale(if (showSearch) pulse else 1f)
                    .clip(CircleShape)
                    .background(DarkElevated)
                    .border(1.dp, DarkBorder, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Crossfade(
                    targetState = showSearch,
                    animationSpec = tween(450),
                    label = "fetchIcon"
                ) { search ->
                    Icon(
                        imageVector = if (search) Icons.Default.Search else Icons.Default.Download,
                        contentDescription = null,
                        tint = TextPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Inspecting link...",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "Looking for video, audio and images",
            fontSize = 12.sp,
            color = TextSecondary
        )

        Spacer(modifier = Modifier.height(22.dp))

        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(18.dp))
        )
        Spacer(modifier = Modifier.height(14.dp))
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.85f).height(16.dp))
        Spacer(modifier = Modifier.height(8.dp))
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.45f).height(12.dp))
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun SkeletonBlock(modifier: Modifier) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = alpha * 0.09f))
    )
}

/** Images and videos found on a page: tick the ones you want. */
@Composable
private fun SelectionContent(
    metadata: MediaMetadata,
    waitlistRules: List<WaitlistRule>,
    defaultRuleId: String?,
    onDownloadSelected: (MediaMetadata, List<String>, Boolean, String?) -> Unit
) {
    val allIds = metadata.formats.map { it.formatId }
    val selected = remember(metadata.url) {
        mutableStateListOf<String>().apply { allIds.firstOrNull()?.let { add(it) } }
    }
    var chosenRuleId by remember(metadata.url, defaultRuleId) { mutableStateOf(defaultRuleId) }
    var saveMp4GifsAsRealGif by remember(metadata.url) { mutableStateOf(false) }

    val selectedFormats = metadata.formats.filter { selected.contains(it.formatId) }
    val selectedMp4Gifs = selectedFormats.filter { it.isMp4Gif }
    val estimatedGifTotal = selectedMp4Gifs.sumOf { it.estimatedGifBytes }
    val hasLargeGif = saveMp4GifsAsRealGif && estimatedGifTotal >= MediaDetector.GIF_WARN_BYTES

    fun resolvedSelectionIds(): List<String> = selected.map { id ->
        if (saveMp4GifsAsRealGif && id.startsWith("gifmp4:")) {
            "gifmp4_convert:" + id.removePrefix("gifmp4:")
        } else {
            id
        }
    }

    Text(
        text = metadata.title,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        color = TextPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "${allIds.size} found on ${metadata.site}",
        fontSize = 12.sp,
        color = TextSecondary
    )

    Spacer(modifier = Modifier.height(10.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${selected.size} selected",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary
        )
        Row {
            TextButton(onClick = {
                selected.clear()
                selected.addAll(allIds)
            }) {
                Text("Select all", color = TextPrimary, fontSize = 12.sp)
            }
            TextButton(onClick = { selected.clear() }) {
                Text("Clear", color = TextSecondary, fontSize = 12.sp)
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.heightIn(max = 340.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(metadata.formats, key = { it.formatId }) { format ->
            val isSelected = selected.contains(format.formatId)
            val isGif = format.kind == MediaKind.GIF || format.formatId.startsWith("gif:") || format.formatId.startsWith("gifmp4:")
            val isVideo = !isGif && (format.kind == MediaKind.VIDEO || format.formatId.startsWith("vid:"))
            val isAudio = format.kind == MediaKind.AUDIO || format.formatId.startsWith("aud:")
            val rawUrl = format.sourceUrl ?: format.formatId.substringAfter(":")
            val previewUrl = when {
                isGif -> format.previewUrl ?: rawUrl
                isVideo -> format.previewUrl ?: metadata.thumbnailUrl
                else -> rawUrl
            }
            val typeBadge = when {
                isGif -> "GIF"
                isVideo -> "Video"
                isAudio -> "Audio"
                else -> "Image"
            }

            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DarkElevated)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) TextPrimary else DarkBorder,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable {
                        if (isSelected) selected.remove(format.formatId) else selected.add(format.formatId)
                    }
            ) {
                if (isGif && !previewUrl.isNullOrBlank()) {
                    AnimatedGifPreview(
                        url = previewUrl,
                        posterUrl = metadata.thumbnailUrl,
                        isVideoBacked = format.isMp4Gif,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (!previewUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = previewUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (isVideo) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = typeBadge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(PrimaryGradientStart),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = OnAccent,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }

    if (selectedMp4Gifs.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Save GIF as",
                fontSize = 12.sp,
                color = TextSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GifModeChip(
                    label = "MP4 (Original)",
                    selected = !saveMp4GifsAsRealGif,
                    onClick = { saveMp4GifsAsRealGif = false }
                )
                GifModeChip(
                    label = "GIF (.gif)",
                    selected = saveMp4GifsAsRealGif,
                    onClick = { saveMp4GifsAsRealGif = true }
                )
            }
        }
        if (hasLargeGif) {
            Spacer(modifier = Modifier.height(8.dp))
            LargeGifWarningBanner(estimatedBytes = estimatedGifTotal)
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    if (waitlistRules.isNotEmpty()) {
        RuleSelectorChip(
            rules = waitlistRules,
            selectedRuleId = chosenRuleId,
            onSelect = { chosenRuleId = it }
        )
        Spacer(modifier = Modifier.height(10.dp))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SiphonSecondaryButton(
            text = "Download later",
            onClick = { onDownloadSelected(metadata, resolvedSelectionIds(), true, chosenRuleId) },
            enabled = selected.isNotEmpty(),
            modifier = Modifier.weight(1f)
        )
        SiphonPrimaryButton(
            text = if (selected.isEmpty()) "Download" else "Download ${selected.size}",
            onClick = { onDownloadSelected(metadata, resolvedSelectionIds(), false, chosenRuleId) },
            enabled = selected.isNotEmpty(),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MetadataContent(
    metadata: MediaMetadata,
    waitlistRules: List<WaitlistRule>,
    defaultRuleId: String?,
    onDownloadNow: (MediaMetadata, String?, String?) -> Unit,
    onDownloadLater: (MediaMetadata, String?, String?, String?) -> Unit
) {
    val context = LocalContext.current
    var selectedId by remember(metadata.url) {
        mutableStateOf(metadata.formats.firstOrNull()?.formatId)
    }
    var chosenRuleId by remember(metadata.url, defaultRuleId) { mutableStateOf(defaultRuleId) }
    val selected = metadata.formats.firstOrNull { it.formatId == selectedId }

    val firstFormat = metadata.formats.firstOrNull()
    val primaryKind = firstFormat?.kind ?: MediaKind.VIDEO
    val isGifMedia = primaryKind == MediaKind.GIF
    val gifPreviewUrl = firstFormat?.previewUrl ?: firstFormat?.sourceUrl ?: metadata.thumbnailUrl
    val mediaTypeBadge = when (primaryKind) {
        MediaKind.GIF -> "GIF"
        MediaKind.IMAGE -> "Image"
        MediaKind.AUDIO -> "Audio"
        MediaKind.VIDEO -> "Video"
        MediaKind.FILE -> "File"
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(18.dp))
            .background(DarkElevated)
    ) {
        if (isGifMedia && !gifPreviewUrl.isNullOrBlank()) {
            AnimatedGifPreview(
                url = gifPreviewUrl,
                posterUrl = metadata.thumbnailUrl,
                isVideoBacked = firstFormat?.isMp4Gif == true,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SiphonMediaScrim)
            )
        } else if (!metadata.thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(metadata.thumbnailUrl)
                    .crossfade(320)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SiphonMediaScrim)
            )
        } else {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier
                    .size(40.dp)
                    .align(Alignment.Center)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.78f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = mediaTypeBadge,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        if (metadata.formattedDuration.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.80f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = metadata.formattedDuration,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    Text(
        text = metadata.title,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        color = TextPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = metadata.site,
        fontSize = 12.sp,
        color = TextSecondary
    )

    Spacer(modifier = Modifier.height(16.dp))

    val videoFormats = metadata.formats.filter { !it.isAudioOnly }
    val audioFormats = if (metadata.hasAudio && !isGifMedia) {
        metadata.formats.filter { it.isAudioOnly }
    } else {
        emptyList()
    }

    Text(
        text = when {
            isGifMedia && metadata.formats.size > 1 -> "Choose GIF format"
            metadata.formats.size > 1 && audioFormats.isNotEmpty() -> "Choose quality or audio"
            metadata.formats.size > 1 -> "Choose quality"
            else -> "Ready to download"
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = TextSecondary
    )
    Spacer(modifier = Modifier.height(8.dp))

    Column(
        modifier = Modifier
            .heightIn(max = 270.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        videoFormats.forEachIndexed { index, format ->
            QualityRow(
                format = format,
                isSelected = format.formatId == selectedId,
                isBest = index == 0 && videoFormats.size > 1,
                onClick = { selectedId = format.formatId }
            )
        }
        if (audioFormats.isNotEmpty() && videoFormats.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Audio only",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondary
                )
            }
        }
        audioFormats.forEach { format ->
            QualityRow(
                format = format,
                isSelected = format.formatId == selectedId,
                isBest = false,
                onClick = { selectedId = format.formatId }
            )
        }
    }

    val isGifConvertSelected = selected != null &&
        (selected.formatId == "gif:convert" || selected.formatId.startsWith("mp4gif:gif:"))
    if (isGifConvertSelected && selected != null && selected.estimatedGifBytes >= MediaDetector.GIF_WARN_BYTES) {
        Spacer(modifier = Modifier.height(10.dp))
        LargeGifWarningBanner(estimatedBytes = selected.estimatedGifBytes)
    }

    val sizeText = if (selected != null && selected.fileSizeApprox > 0L) selected.formattedSize else null
    if (sizeText != null) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Estimated size: $sizeText",
            fontSize = 12.sp,
            color = TextSecondary
        )
    }

    if (waitlistRules.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        RuleSelectorChip(
            rules = waitlistRules,
            selectedRuleId = chosenRuleId,
            onSelect = { chosenRuleId = it }
        )
    }

    Spacer(modifier = Modifier.height(16.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SiphonSecondaryButton(
            text = "Download later",
            onClick = { onDownloadLater(metadata, selected?.formatId, selected?.label, chosenRuleId) },
            modifier = Modifier.weight(1f)
        )
        SiphonPrimaryButton(
            text = "Download now",
            onClick = { onDownloadNow(metadata, selected?.formatId, selected?.label) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun RuleSelectorChip(
    rules: List<WaitlistRule>,
    selectedRuleId: String?,
    onSelect: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val label = selectedRuleId?.let { id -> rules.firstOrNull { it.id == id }?.name } ?: "Any Wi-Fi"

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Waitlist rule",
            fontSize = 12.sp,
            color = TextSecondary
        )
        Box {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(DarkElevated)
                    .border(1.dp, DarkBorder, RoundedCornerShape(12.dp))
                    .clickable { expanded = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "$label ▾",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("Any Wi-Fi") },
                    onClick = {
                        expanded = false
                        onSelect(null)
                    }
                )
                rules.forEach { rule ->
                    DropdownMenuItem(
                        text = { Text(rule.name) },
                        onClick = {
                            expanded = false
                            onSelect(rule.id)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityRow(
    format: MediaFormat,
    isSelected: Boolean,
    isBest: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) DarkElevated else Color.Transparent)
            .border(1.dp, if (isSelected) TextPrimary else DarkBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) PrimaryGradientStart else Color.Transparent)
                    .border(1.5.dp, if (isSelected) PrimaryGradientStart else TextMuted, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = format.label,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = TextPrimary
                    )
                    if (isBest) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(PrimaryGradientStart.copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "BEST",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryGradientStart
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (format.isAudioOnly || format.hasAudio) {
                        Icon(
                            imageVector = if (format.isAudioOnly) Icons.Default.MusicNote else Icons.Default.VolumeUp,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = when {
                            format.formatId == "gif:convert" || format.formatId.startsWith("mp4gif:gif:") ->
                                "Real .gif (converted from MP4)"
                            format.isMp4Gif && format.ext.equals("mp4", ignoreCase = true) ->
                                "Silent looping MP4 (smaller, sharper)"
                            format.kind == MediaKind.GIF || format.ext.equals("gif", ignoreCase = true) ->
                                "Animated GIF"
                            format.kind == MediaKind.IMAGE ->
                                "${format.ext.uppercase()} image"
                            format.isAudioOnly ->
                                "${format.ext.uppercase()} audio"
                            !format.hasAudio ->
                                "${format.ext.uppercase()} (no audio)"
                            else ->
                                "${format.ext.uppercase()} with audio"
                        },
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                }
            }
        }

        Text(
            text = format.formattedSize,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = TextSecondary
        )
    }
}

@Composable
private fun GifModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) PrimaryGradientStart.copy(alpha = 0.2f) else DarkElevated)
            .border(
                width = 1.dp,
                color = if (selected) PrimaryGradientStart else DarkBorder,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) TextPrimary else TextSecondary
        )
    }
}

@Composable
private fun LargeGifWarningBanner(estimatedBytes: Long) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AccentWarning.copy(alpha = 0.14f))
            .border(1.dp, AccentWarning.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = "Large GIF (~${formatFileSize(estimatedBytes)}). Save as MP4 is smaller and sharper.",
            fontSize = 12.sp,
            color = AccentWarning
        )
    }
}
