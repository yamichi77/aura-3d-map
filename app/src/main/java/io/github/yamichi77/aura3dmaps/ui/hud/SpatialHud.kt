package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.xr.compose.spatial.ExperimentalFollowingSubspaceApi
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SubspaceComposable
import androidx.xr.compose.subspace.SceneCoreEntity
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.animation.follow.FollowMode
import androidx.xr.compose.subspace.animation.follow.FollowTarget
import androidx.xr.compose.subspace.animation.follow.FollowThresholds
import androidx.xr.compose.subspace.animation.follow.TrackedDimensions
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.width
import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.placeholder
import io.github.yamichi77.aura3dmaps.ar.ui.CalibrationPanel
import io.github.yamichi77.aura3dmaps.ar.ui.CalibrationReticle
import io.github.yamichi77.aura3dmaps.ar.ui.CompassBand
import io.github.yamichi77.aura3dmaps.ar.ui.GeospatialConsentPanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanelDensity
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import io.github.yamichi77.aura3dmaps.diagnostics.FrameStats
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

// Following and scale conversion are ported from aura-walk-info/ui/hud/HudScene.kt.
@OptIn(ExperimentalFollowingSubspaceApi::class)
@Composable
internal fun SpatialHud(
    session: Session,
    state: AppState,
    showNotice: Boolean,
    banner: AppMode?,
    onDismissNotice: () -> Unit,
    onModeChange: (AppMode) -> Unit,
    ar: ArSession,
    onCycleFloor: () -> Unit,
) {
    val owner = LocalLifecycleOwner.current
    if (BuildConfig.DEBUG) {
        LaunchedEffect(owner) {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { FrameStats().observeFrames() }
        }
    }

    val follow = remember {
        FollowTarget.view(FollowMode.soft(
            TrackedDimensions.All,
            halfLifeMillis = 50L,
            startDelay = 0L,
            startThresholds = FollowThresholds.Zero,
        ))
    }
    Subspace(follow = follow) {
        var root by remember { mutableStateOf<Entity?>(null) }
        var scale by remember { mutableStateOf<Float?>(null) }
        LaunchedEffect(root) {
            val entity = root ?: return@LaunchedEffect
            while (true) {
                withFrameNanos { scale = entity.getScale(Space.ACTIVITY).takeIf { it > 0f } }
            }
        }
        SceneCoreEntity(factory = { Entity.create(session, "Mode HUD") }, update = { root = it }) {
            val subspaceScale = scale ?: return@SceneCoreEntity
            val dpPerMeter = session.scene.virtualPixelDensity.convertMetersToPixels(1f) / LocalDensity.current.density
            val dpPerScaledMeter = dpPerMeter / subspaceScale
            val dock = HudPlacement.modifier(HudPlacement.pose(-22f, -14f), dpPerMeter, subspaceScale)
            SpatialPanel(dock.width((0.44f * dpPerScaledMeter).dp).height((0.20f * dpPerScaledMeter).dp)) {
                ModeDock(state, showNotice, onDismissNotice, onModeChange, Modifier.fillMaxSize(),
                    ar::openCalibration, onCycleFloor)
            }

            ArHudPanels(session, ar, state, showNotice, dpPerMeter, subspaceScale)

            val visibleBanner = banner.takeUnless { state.hiddenForSpeed || showNotice }
            val bannerPose = HudPlacement.modifier(HudPlacement.pose(0f, -6f), dpPerMeter, subspaceScale)
            SceneCoreEntity(
                factory = { Entity.create(session, "Mode banner").apply { setEnabled(false) } },
                modifier = bannerPose,
                update = {
                    val enabled = visibleBanner != null
                    if (it.isEnabled(includeParents = false) != enabled) it.setEnabled(enabled)
                },
            ) {
                SpatialPanel(SubspaceModifier.width((0.26f * dpPerScaledMeter).dp).height((0.08f * dpPerScaledMeter).dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (visibleBanner != null) {
                            Text("${visibleBanner.name} MODE", color = HoloPalette.core, fontSize = 16.sp,
                                fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
@SubspaceComposable
private fun ArHudPanels(session: Session, ar: ArSession, state: AppState, showNotice: Boolean,
                        dpPerMeter: Float, subspaceScale: Float) {
    val hud by ar.hud.collectAsStateWithLifecycle()
    val show = state.mode == AppMode.AR && !state.hiddenForSpeed && !showNotice
    val selected = hud.selected
    val showingCard = show && (hud.consentPending || selected != null)
    val showingCalibration = show && !hud.consentPending && hud.calibration != CalibrationState.Closed
    val dp = dpPerMeter / subspaceScale
    Panel(session, "AR compass", show, HudPlacement.modifier(HudPlacement.pose(0f, 16.5f), dpPerMeter, subspaceScale),
        1.60f * dp, 0.131f * dp) {
        if (show) TablePanelDensity(540) { CompassBand(hud.compass, hud.compassColors) }
    }
    Panel(session, "AR card", showingCard, HudPlacement.modifier(HudPlacement.pose(21f, -3f), dpPerMeter, subspaceScale),
        0.45f * dp, 0.36f * dp) {
        if (showingCard) TablePanelDensity(390) {
            if (hud.consentPending) GeospatialConsentPanel(ar::answerConsent)
            else if (selected != null) {
                InfoCard(hud.details ?: placeholder(selected), hud.details == null, InfoCardActions(
                    realSpaceOn = hud.realSpaceOn,
                    showInHolo = ar::showInHolo,
                    toggleRealSpace = ar::toggleRealSpace,
                    delete = ar::deleteSelected,
                    close = ar::close,
                ), AppMode.AR, state.position, Modifier.pointerInput(ar, selected.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed || it.previousPressed }) ar.touchCard()
                        }
                    }
                })
            }
        }
    }
    Panel(session, "AR calibration", showingCalibration, HudPlacement.modifier(HudPlacement.pose(-22f, 2f), dpPerMeter, subspaceScale),
        0.43f * dp, 0.34f * dp) {
        if (showingCalibration) TablePanelDensity(328) {
            CalibrationPanel(hud.calibration, hud.candidates, hud.hasNorth,
                ar::aim, ar::startRotation, ar::confirmRotation, ar::cancelCalibration)
        }
    }
    val aiming = showingCalibration && hud.calibration is CalibrationState.Aiming
    Panel(session, "AR reticle", aiming, HudPlacement.modifier(HudPlacement.pose(0f, 0f), dpPerMeter, subspaceScale),
        0.0393f * dp, 0.0393f * dp) {
        if (aiming) CalibrationReticle(ar::confirmAim)
    }
}

@Composable
@SubspaceComposable
private fun Panel(session: Session, name: String, enabled: Boolean, placement: SubspaceModifier,
                  widthDp: Float, heightDp: Float, content: @Composable () -> Unit) {
    SceneCoreEntity(
        factory = { Entity.create(session, name).apply { setEnabled(false) } },
        modifier = placement,
        update = { if (it.isEnabled(includeParents = false) != enabled) it.setEnabled(enabled) },
    ) {
        SpatialPanel(SubspaceModifier.width(widthDp.dp).height(heightDp.dp), content = content)
    }
}
