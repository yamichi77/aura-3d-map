package io.github.yamichi77.aura3dmaps.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Ported from aura-walk-info/ui/theme/AdditiveDisplayTheme.kt.
@Composable
internal fun AdditiveDisplayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color.Transparent,
            surface = Color.Transparent,
            onBackground = HoloPalette.core,
            onSurface = HoloPalette.core,
        ),
        content = content,
    )
}
