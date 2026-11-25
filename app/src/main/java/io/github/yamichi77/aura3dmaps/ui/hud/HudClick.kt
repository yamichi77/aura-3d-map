package io.github.yamichi77.aura3dmaps.ui.hud

import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import io.github.yamichi77.aura3dmaps.BuildConfig

// Ported from aura-walk-info/ui/hud/HudClick.kt and MainActivity.kt (click log).
internal fun Modifier.hudClick(target: String, onTap: () -> Unit): Modifier =
    testTag(target).clickable(interactionSource = null, indication = null, role = Role.Button) {
        if (BuildConfig.DEBUG) Log.i("AuraInput", "CLICK target=$target source=compose")
        onTap()
    }
