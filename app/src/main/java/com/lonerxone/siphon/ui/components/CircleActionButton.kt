package com.lonerxone.siphon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkElevated
import com.lonerxone.siphon.ui.theme.OnAccent
import com.lonerxone.siphon.ui.theme.SiphonPrimaryGradient
import com.lonerxone.siphon.ui.theme.TextPrimary

@Composable
fun CircleActionButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    size: Dp = 38.dp
) {
    Box(
        modifier = modifier
            .pressable(onClick = onClick)
            .size(size)
            .clip(CircleShape)
            .then(
                if (filled) {
                    Modifier
                        .background(SiphonPrimaryGradient)
                        .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                } else {
                    Modifier
                        .background(DarkElevated)
                        .border(1.dp, DarkBorder, CircleShape)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (filled) OnAccent else TextPrimary,
            modifier = Modifier.size(size / 2 + 2.dp)
        )
    }
}
