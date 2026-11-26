package io.github.yamichi77.aura3dmaps.ui.hud

import android.os.SystemClock
import android.util.Log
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.xr.compose.subspace.SceneCoreEntity
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.SubspaceComposable
import androidx.xr.compose.subspace.animation.follow.FollowMode
import androidx.xr.compose.subspace.animation.follow.FollowTarget
import androidx.xr.compose.subspace.animation.follow.FollowThresholds
import androidx.xr.compose.subspace.animation.follow.TrackedDimensions
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.onGloballyPositioned
import androidx.xr.compose.subspace.layout.width
import androidx.xr.compose.subspace.semantics.contentDescription
import androidx.xr.compose.subspace.semantics.semantics
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.CalibrationCandidate
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.placeholder
import io.github.yamichi77.aura3dmaps.ar.ui.CalibrationPanel
import io.github.yamichi77.aura3dmaps.ar.ui.CalibrationReticle
import io.github.yamichi77.aura3dmaps.ar.ui.CompassBand
import io.github.yamichi77.aura3dmaps.ar.ui.GeospatialConsentPanel
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diagnostics.FrameStats
import io.github.yamichi77.aura3dmaps.diagnostics.HUD_PROBE_TAG
import io.github.yamichi77.aura3dmaps.diagnostics.logHudPanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanelDensity
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlinx.coroutines.delay

private val probePoi = Poi("hud-probe", "東京スカイツリー", LatLng(35.7101, 139.8107),
    PoiCategory.TOWER, 634.0, HeightSource.OSM_TAG, null, 1.0, source = PoiSource.DEMO)
private val probeCalibration = CalibrationState.Aiming(CalibrationCandidate(probePoi, 0.0, 5_400.0))

private enum class HudPanel(
    val id: String,
    val yaw: Float,
    val pitch: Float,
    val widthMeters: Float,
    val heightMeters: Float,
) {
    DOCK("dock", -22f, -14f, 0.44f, 0.20f),
    COMPASS("compass", 0f, 16.5f, 1.60f, 0.131f),
    CARD("card", 21f, -3f, 0.45f, 0.36f),
    CALIBRATION("calibration", -22f, 2f, 0.43f, 0.34f),
    RETICLE("reticle", 0f, 0f, 0.0393f, 0.0393f),
    BANNER("banner", 0f, -6f, 0.26f, 0.08f),
}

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
            PlacedHudPanel(session, ar, HudPanel.DOCK, dpPerMeter, subspaceScale) {
                ModeDock(state, showNotice, onDismissNotice, onModeChange, Modifier.fillMaxSize(),
                    ar::openCalibration, onCycleFloor)
            }

            ArHudPanels(session, ar, state, showNotice, dpPerMeter, subspaceScale)

            val visibleBanner = banner.takeUnless { state.hiddenForSpeed || showNotice }
            if (visibleBanner != null) {
                PlacedHudPanel(session, ar, HudPanel.BANNER, dpPerMeter, subspaceScale) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("${visibleBanner.name} MODE", color = HoloPalette.core, fontSize = 16.sp,
                            fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
@SubspaceComposable
private fun ArHudPanels(
    session: Session, ar: ArSession, state: AppState, showNotice: Boolean, dpPerMeter: Float, subspaceScale: Float,
) {
    val hud by ar.hud.collectAsStateWithLifecycle()
    val show = state.mode == AppMode.AR && !state.hiddenForSpeed && !showNotice
    var probePending by remember { mutableStateOf(ar.debug.hudPanelProbe) }
    val probe = show && probePending
    LaunchedEffect(probe) {
        if (probe) {
            withFrameNanos { }
            Log.i(HUD_PROBE_TAG, "probe BEGIN durationMillis=10000")
            delay(10_000)
            probePending = false
            Log.i(HUD_PROBE_TAG, "probe END")
        }
    }
    if (!show) return

    val selected = hud.selected
    PlacedHudPanel(session, ar, HudPanel.COMPASS, dpPerMeter, subspaceScale) {
        TablePanelDensity(540) { CompassBand(hud.compass, hud.compassColors) }
    }
    if (probe || hud.consentPending || selected != null) {
        PlacedHudPanel(session, ar, HudPanel.CARD, dpPerMeter, subspaceScale) {
            TablePanelDensity(390) {
                when {
                    probe -> InfoCard(placeholder(probePoi), false, InfoCardActions(canToggleRealSpace = false),
                        AppMode.AR, state.position)
                    hud.consentPending -> GeospatialConsentPanel(ar::answerConsent)
                    selected != null -> InfoCard(hud.details ?: placeholder(selected), hud.details == null, InfoCardActions(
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
    }

    val calibration = if (probe) probeCalibration else hud.calibration
    if (probe || (!hud.consentPending && calibration != CalibrationState.Closed)) {
        PlacedHudPanel(session, ar, HudPanel.CALIBRATION, dpPerMeter, subspaceScale) {
            TablePanelDensity(328) {
                if (probe) CalibrationPanel(probeCalibration, emptyList(), true, {}, {}, {}, {})
                else CalibrationPanel(calibration, hud.candidates, hud.hasNorth,
                    ar::aim, ar::startRotation, ar::confirmRotation, ar::cancelCalibration)
            }
        }
        if (calibration is CalibrationState.Aiming) {
            PlacedHudPanel(session, ar, HudPanel.RETICLE, dpPerMeter, subspaceScale) {
                CalibrationReticle(if (probe) ({}) else ar::confirmAim)
            }
        }
    }
}

@Composable
private fun MeasurePanel(session: Session, ar: ArSession, spec: HudPanel) {
    LaunchedEffect(session, spec) {
        var measured = false
        repeat(5) {
            delay(500)
            val head = ar.latestTrackedHead() ?: return@repeat
            val pose = Pose(head.perceptionPosition ?: return@repeat, head.perceptionRotation ?: return@repeat)
            val panel = session.scene.getEntitiesOfType(PanelEntity::class.java)
                .firstOrNull { !it.isDisposed && it.contentDescription == spec.id } ?: return@repeat
            logHudPanel(session, pose, panel, spec.id, spec.yaw, spec.pitch)
            measured = true
            if (!ar.debug.hudPanelProbe) return@LaunchedEffect
        }
        if (!measured) Log.w(HUD_PROBE_TAG, "panel=${spec.id} FAIL measurement unavailable")
    }
}

@Composable
@SubspaceComposable
private fun PlacedHudPanel(
    session: Session,
    ar: ArSession,
    spec: HudPanel,
    dpPerMeter: Float,
    subspaceScale: Float,
    content: @Composable () -> Unit,
) {
    val dpPerScaledMeter = dpPerMeter / subspaceScale
    val placement = HudPlacement.modifier(HudPlacement.pose(spec.yaw, spec.pitch), dpPerMeter, subspaceScale)
        .width((spec.widthMeters * dpPerScaledMeter).dp)
        .height((spec.heightMeters * dpPerScaledMeter).dp)
    val modifier = if (BuildConfig.DEBUG) {
        val started = remember { SystemClock.elapsedRealtime() }
        var logged by remember { mutableStateOf(false) }
        placement.semantics { contentDescription = spec.id }.onGloballyPositioned {
            if (!logged) {
                logged = true
                Log.i(HUD_PROBE_TAG, "panel=${spec.id} mountMillis=${SystemClock.elapsedRealtime() - started}")
            }
        }
    } else placement
    // The panel exists only while visible, so SceneCore removes its hit target when it closes.
    SpatialPanel(modifier) {
        if (BuildConfig.DEBUG) MeasurePanel(session, ar, spec)
        content()
    }
}
