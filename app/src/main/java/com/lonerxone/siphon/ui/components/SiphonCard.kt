package com.lonerxone.siphon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkSurface
import com.lonerxone.siphon.ui.theme.SiphonCardBorderGradient
import com.lonerxone.siphon.ui.theme.SiphonCardGradient

@Composable
fun SiphonCard(
    modifier: Modifier = Modifier,
    backgroundColor: Color = DarkSurface,
    borderColor: Color = DarkBorder,
    borderWidth: Dp = 1.dp,
    cornerRadius: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val bgModifier = if (backgroundColor == DarkSurface) {
        Modifier.background(SiphonCardGradient)
    } else {
        Modifier.background(backgroundColor)
    }
    val borderModifier = if (borderColor == DarkBorder) {
        Modifier.border(borderWidth, SiphonCardBorderGradient, shape)
    } else {
        Modifier.border(borderWidth, borderColor, shape)
    }

    Column(
        modifier = modifier
            .clip(shape)
            .then(bgModifier)
            .then(borderModifier)
            .padding(16.dp),
        content = content
    )
}
