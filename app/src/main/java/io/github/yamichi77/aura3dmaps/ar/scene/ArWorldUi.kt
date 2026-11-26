package io.github.yamichi77.aura3dmaps.ar.scene

import android.view.View
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.ar.ArCardPlacement
import io.github.yamichi77.aura3dmaps.ar.ArConsoleRelocation
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.ArUiPlacement
import io.github.yamichi77.aura3dmaps.ar.ArUiState
import io.github.yamichi77.aura3dmaps.ar.WorldUiPose
import io.github.yamichi77.aura3dmaps.ar.placeholder
import io.github.yamichi77.aura3dmaps.ar.ui.ArConsolePanel
import io.github.yamichi77.aura3dmaps.ar.ui.ArConsoleTransition
import io.github.yamichi77.aura3dmaps.ar.ui.GeospatialConsentPanel
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshPalette
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import io.github.yamichi77.aura3dmaps.diorama.scene.MeshLayerEntity
import io.github.yamichi77.aura3dmaps.diorama.scene.pack
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import io.github.yamichi77.aura3dmaps.diorama.scene.toVector3
import io.github.yamichi77.aura3dmaps.diorama.scene.yawPose
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanelDensity
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCard
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCardActions
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumTransitionMillis
import kotlin.math.atan2
import kotlin.math.hypot

internal fun Session.toActivityPose(placement: WorldUiPose): Pose =
    scene.perceptionSpace.transformPoseTo(yawPose(placement.yawDegrees, placement.position), scene.activitySpace)

internal class ArWorldUi(
    private val session: Session,
    private val owners: View,
    private val app: ModeController,
    private val ar: ArSession,
) {
    private val root = session.scene.activitySpace
    private val relocation = ArConsoleRelocation()
    private val displayedApp = mutableStateOf(AppState())
    private val displayedUi = mutableStateOf(ArUiState())
    private val transitionFraction = mutableFloatStateOf(1f)
    private val outgoing = mutableStateOf(false)
    private var console: TablePanel? = null
    private var card: TablePanel? = null
    private var consent: TablePanel? = null
    private val leader = MeshLayerEntity(session, root)
    private var consolePose: WorldUiPose? = null
    private var lastCardPlacement: ArCardPlacement? = null
    private var cardCenter = Vector3.Zero
    private var leaderPlacement: ArCardPlacement? = null
    private var move: ConsoleMove? = null

    suspend fun initialize() {
        console = TablePanel(session, root, "AR console", 0.44f, 0.16f, Pose.Identity, owners) {
            TablePanelDensity(390) {
                ArConsoleTransition({ transitionFraction.floatValue }, { outgoing.value }) {
                    ArConsolePanel(displayedApp.value,
                        onHolo = { if (acceptsConsoleInput()) app.setMode(AppMode.HOLO) },
                        onCycleFloor = { if (acceptsConsoleInput()) app.cycleFloorOffset() })
                }
            }
        }
        withFrameNanos { }
        card = TablePanel(session, root, "AR info card", 0.45f, ArUiPlacement.CARD_HEIGHT_METERS.toFloat(), Pose.Identity, owners) {
            val ui = displayedUi.value
            val selected = ui.selected
            if (selected != null) TablePanelDensity(390) {
                InfoCard(ui.details ?: placeholder(selected), ui.details == null, InfoCardActions(
                    realSpaceOn = ui.realSpaceOn,
                    showInHolo = ar::showInHolo,
                    toggleRealSpace = ar::toggleRealSpace,
                    delete = ar::deleteSelected,
                    close = ar::close,
                ), AppMode.AR, displayedApp.value.position, Modifier.pointerInput(ar, selected.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed || it.previousPressed }) ar.touchCard()
                        }
                    }
                })
            }
        }
        withFrameNanos { }
        val consentPose = consolePose?.above(0.25)?.let(::tilted) ?: Pose.Identity
        consent = TablePanel(session, root, "VPS consent", 0.43f, 0.34f, consentPose, owners) {
            if (displayedUi.value.consentPending) TablePanelDensity(328) { GeospatialConsentPanel(ar::answerConsent) }
        }
        withFrameNanos { }
        leader.replace(mesh {
            val color = MeshPalette.magenta.withAlpha(0.60)
            crossStrip(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), 0.008, color, color)
        }.pack(false))
        leader.entity.setShown(false)
    }

    fun update(state: AppState, ui: ArUiState, head: Pose?, headTime: Long?, now: Long, notice: Boolean) {
        val arMode = state.mode == AppMode.AR
        val visible = arMode && !state.hiddenForSpeed && !notice
        displayedApp.value = state
        displayedUi.value = ui
        if (!arMode) consolePose = null
        val consoleEntity = console?.entity
        if (arMode && !state.hiddenForSpeed && consolePose == null && consoleEntity != null) {
            initialConsolePose(head)?.let(::placeConsole)
        }
        val currentConsole = consolePose
        if (visible && currentConsole != null) {
            updateConsole(currentConsole, head, headTime, now)
        } else cancelMove()

        consoleEntity.setShown(visible && consolePose != null)
        consent?.entity.setShown(visible && consolePose != null && move == null && ui.consentPending)

        val cardEntity = card?.entity
        val placement = ui.card
        if (visible && !ui.consentPending && ui.selected != null && placement != null && cardEntity != null) {
            if (placement !== lastCardPlacement) {
                val pose = session.toActivityPose(placement.pose)
                cardEntity.setPose(pose)
                cardCenter = pose.translation
                lastCardPlacement = placement
            }
            if (leaderPlacement !== placement) placeLeader(placement)
            val tooFar = head != null && ArUiPlacement.cardOutOfReach(head.translation.toVec3(), cardCenter.toVec3())
            if (tooFar) ar.close()
            cardEntity.setShown(!tooFar)
            leader.entity.setShown(!tooFar && leaderPlacement === placement)
        } else {
            cardEntity.setShown(false)
            leader.entity.setShown(false)
            lastCardPlacement = null
        }
    }

    private fun placeLeader(placement: ArCardPlacement) {
        val entity = leader.entity ?: return
        val direction = placement.leaderEnd - placement.leaderStart
        val yaw = Math.toDegrees(atan2(-direction.z, direction.x))
        val rise = Math.toDegrees(atan2(direction.y, hypot(direction.x, direction.z)))
        val rotation = Quaternion.fromAxisAngle(Vector3.Up, yaw.toFloat()) *
            Quaternion.fromAxisAngle(Vector3(0f, 0f, 1f), rise.toFloat())
        val pose = Pose(placement.leaderStart.toVector3(), rotation)
        entity.setPose(session.scene.perceptionSpace.transformPoseTo(pose, root))
        entity.setScale(Vector3(direction.length().toFloat(), 1f, 1f))
        leaderPlacement = placement
    }

    private fun updateConsole(center: WorldUiPose, head: Pose?, headTime: Long?, now: Long) {
        if (head == null || headTime == null) {
            cancelMove()
            return
        }
        val active = move
        if (active == null) {
            if (relocation.shouldRelocate(center.position, head.translation.toVec3(), headTime)) {
                val destination = initialConsolePose(head) ?: return
                move = ConsoleMove(now, destination)
                outgoing.value = true
                transitionFraction.floatValue = 0f
            }
            return
        }

        val elapsed = now - active.started
        if (elapsed < QuantumTransitionMillis) {
            transitionFraction.floatValue = elapsed.toFloat() / QuantumTransitionMillis
        } else if (elapsed < 2 * QuantumTransitionMillis) {
            if (outgoing.value) placeConsole(active.destination)
            outgoing.value = false
            transitionFraction.floatValue = (elapsed - QuantumTransitionMillis).toFloat() / QuantumTransitionMillis
        } else {
            if (outgoing.value) placeConsole(active.destination)
            cancelMove()
        }
    }

    private fun initialConsolePose(head: Pose?): WorldUiPose? {
        val forward = head?.transformVector(Vector3(0f, 0f, -1f)) ?: return null
        if (hypot(forward.x, forward.z) < 1e-6) return null
        val yaw = Math.toDegrees(atan2(-forward.x, -forward.z).toDouble())
        return ArUiPlacement.console(head.translation.toVec3(), yaw)
    }

    private fun placeConsole(placement: WorldUiPose) {
        consolePose = placement
        console?.entity?.setPose(tilted(placement))
        consent?.entity?.setPose(tilted(placement.above(0.25)))
    }

    private fun tilted(placement: WorldUiPose): Pose {
        val rotation = yawPose(placement.yawDegrees).rotation * Quaternion.fromAxisAngle(Vector3.Right, -45f)
        return Pose(placement.position.toVector3(), rotation)
    }

    private fun cancelMove() {
        move = null
        relocation.reset()
        outgoing.value = false
        transitionFraction.floatValue = 1f
    }

    private fun acceptsConsoleInput() = move == null && ar.currentMode == AppMode.AR && !ar.fast

    val consoleEntity: Entity? get() = console?.entity

    val visibleEntities: Map<String, Entity>
        get() = listOf("console" to consoleEntity, "card" to card?.entity, "leader" to leader.entity)
            .mapNotNull { (name, entity) -> entity?.takeIf { it.isEnabled() }?.let { name to it } }.toMap()

    fun dispose() {
        console?.dispose()
        card?.dispose()
        consent?.dispose()
        leader.dispose()
    }

    private data class ConsoleMove(val started: Long, val destination: WorldUiPose)
}

private fun Entity?.setShown(shown: Boolean) {
    if (this != null && isEnabled(includeParents = false) != shown) setEnabled(shown)
}
