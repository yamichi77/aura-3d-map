package io.github.yamichi77.aura3dmaps.diorama.ui

import android.view.View
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.FloatSize2d
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PanelEntity
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme

internal class TablePanel(
    session: Session,
    parent: Entity,
    name: String,
    width: Float,
    height: Float,
    pose: Pose,
    owners: View,
    pixelSize: IntSize2d? = null,
    content: @Composable () -> Unit,
) {
    private val view = ComposeView(session.context).apply {
        setViewTreeLifecycleOwner(owners.findViewTreeLifecycleOwner())
        setViewTreeSavedStateRegistryOwner(owners.findViewTreeSavedStateRegistryOwner())
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent { AdditiveDisplayTheme { content() } }
    }
    val entity = (if (pixelSize == null) PanelEntity.create(session, view, FloatSize2d(width, height), name, pose, parent)
        else PanelEntity.create(session, view, pixelSize, name, pose, parent)).apply {
        cornerRadius = 0f
        setEnabled(false)
    }

    fun dispose() {
        view.disposeComposition()
        entity.dispose()
    }
}


@Composable
internal fun TablePanelDensity(designWidthDp: Int, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val system = LocalDensity.current
        val widthPx = with(system) { maxWidth.toPx() }
        CompositionLocalProvider(LocalDensity provides Density((widthPx / designWidthDp).takeIf { it > 0f } ?: system.density, system.fontScale)) {
            content()
        }
    }
}
