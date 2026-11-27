package io.github.yamichi77.aura3dmaps.diorama.scene

import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.viewModelScope
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.data.PinDetailsRepository
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.UserPin
import io.github.yamichi77.aura3dmaps.data.pins.UserPinRepository
import io.github.yamichi77.aura3dmaps.data.pins.isShownIn
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.input.PinPicker
import io.github.yamichi77.aura3dmaps.diorama.input.PlatePitch
import io.github.yamichi77.aura3dmaps.diorama.input.TableGestures
import io.github.yamichi77.aura3dmaps.diorama.input.TablePlate
import io.github.yamichi77.aura3dmaps.diorama.ui.ConsoleAction
import io.github.yamichi77.aura3dmaps.diorama.ui.ConsolePanel
import io.github.yamichi77.aura3dmaps.diorama.ui.HoloCardContent
import io.github.yamichi77.aura3dmaps.diorama.ui.HoloCardPanel
import io.github.yamichi77.aura3dmaps.diorama.ui.PinLabelPanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanelDensity
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCardActions
import io.github.yamichi77.aura3dmaps.ui.hud.ClusterPinRow
import io.github.yamichi77.aura3dmaps.ui.hud.PinClusterPanel
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class HoloInteraction(
    private val scope: CoroutineScope,
    private val session: Session,
    private val owners: View,
    private val pitch: PlatePitch,
    private val scene: HoloTableScene,
    private val app: ModeController,
    private val holo: HoloController,
    private val userPins: UserPinRepository,
    private val detailsRepository: PinDetailsRepository,
    private val demo: () -> Boolean,
    private val diagnostic: Boolean,
) : TableGestures {
    private val consoleView = mutableStateOf(holo.view.value)
    private val appState = mutableStateOf(app.state.value)
    private var plate: TablePlate? = null
    private var console: TablePanel? = null
    private var card: HoloCardPanel? = null
    private var clusterPanel: TablePanel? = null
    private val clusterRows = mutableStateOf<List<ClusterPinRow>>(emptyList())
    private val labels = mutableListOf<PinLabelPanel>()
    private val placementDetails = mutableMapOf<String, Deferred<PinDetails>>()
    private val resolvedDetails = MutableStateFlow<PinDetails?>(null)
    private var recall: Job? = null
    private var pinEdit: Job? = null
    private var gestureActive = false
    private var available = false
    val drawnPinId get() = card?.drawnPinId

    suspend fun initialize() {
        val root = scene.tableRoot
        plate = TablePlate(session, root, owners, pitch, scene::eyeInTable, this)
        withFrameNanos { }
        console = TablePanel(session, root, "Holo console", 0.56f, 0.115f,
            Pose(Vector3(0f, 0.02f, 0.47f), Quaternion.fromAxisAngle(Vector3.Right, -40f)), owners) {
            TablePanelDensity(620) {
                ConsolePanel(consoleView.value, appState.value,
                    ::applyConsoleAction, holo.realSpaceNorthMissing.collectAsState().value,
                    onToggleGroup = { if (acceptsInput()) app.togglePinGroup(it) })
            }
        }
        withFrameNanos { }
        card = HoloCardPanel(session, root, owners)
        withFrameNanos { }
        clusterPanel = TablePanel(session, root, "Holo pin cluster", 0.34f, 0.28f,
            yawPose(-25.0, Vec3(0.58, 0.24, -0.05)), owners) {
            val rows = clusterRows.value
            if (rows.isNotEmpty()) TablePanelDensity(340) {
                PinClusterPanel(rows, { poi ->
                    if (acceptsInput() && poi.isShownIn(app.state.value.visiblePinGroups)) holo.select(poi)
                }, { if (acceptsInput()) holo.select(null) })
            }
        }
        repeat(12) {
            withFrameNanos { }
            labels += PinLabelPanel(session, root, owners, it) { pin -> pickPin(pin.poi, pin.clusterMembers) }
        }
        refreshAvailability()

        scope.launch {
            holo.view.collect { view ->
                consoleView.value = view
                scene.setView(view)
                updateCluster(view)
                if (app.state.value.mode == AppMode.HOLO) app.selectPin(view.selectedPin?.id)
            }
        }
        scope.launch {
            app.state.collect { state ->
                if (state.visiblePinGroups != appState.value.visiblePinGroups) scene.applyPinGroups(state.visiblePinGroups)
                appState.value = state
                val view = holo.view.value
                if (view.selectedPin?.isShownIn(state.visiblePinGroups) == false ||
                    view.cluster.any { !it.isShownIn(state.visiblePinGroups) }) holo.select(null)
            }
        }
        scope.launch {
            holo.view.map { it.selectedPin }.distinctUntilChanged().collectLatest { poi ->
                resolvedDetails.value = null
                if (poi != null) {
                    val details = if (diagnostic) placeholder(poi)
                        else placementDetails[poi.id]?.await()?.copy(poi = poi) ?: loadDetails(poi, demo())
                    resolvedDetails.value = details
                }
            }
        }
        scope.launch {
            // Keep an open card current when the saved pin is renamed.
            userPins.pins.collect { saved ->
                val selected = holo.view.value.selectedPin?.takeIf { it.source == PoiSource.USER }
                val pin = saved.firstOrNull { "user:${it.id}" == selected?.id }
                if (pin != null && pin.name != selected?.name) holo.select(pin.toPoi())
            }
        }
        scope.launch {
            combine(holo.view.map { it.selectedPin }.distinctUntilChanged(), holo.realSpace, userPins.pins,
                app.state, resolvedDetails) { selected, enabled, saved, state, details ->
                val pin = selected ?: return@combine null
                val ready = details?.takeIf { it.poi == pin }
                val on = if (pin.source == PoiSource.USER) {
                    saved.firstOrNull { "user:${it.id}" == pin.id }?.showInRealSpace == true
                } else pin.id in enabled
                HoloCardContent(ready ?: placeholder(pin), loading = ready == null,
                    actions = InfoCardActions(on, holo.canToggle(pin),
                        center = { if (acceptsInput()) holo.centerOnSelection() },
                        toggleRealSpace = { toggle(pin) }, delete = { requestDelete(pin) },
                        close = { if (acceptsInput()) holo.select(null) }),
                    position = state.position)
            }.collect { card?.update(it.takeIf { available }) }
        }
    }

    fun refreshAvailability() {
        val enabled = scene.interactive
        plate?.show(enabled)
        console?.entity?.let {
            if (it.isEnabled(includeParents = false) != enabled) it.setEnabled(enabled)
        }
        if (enabled != available) {
            available = enabled
            if (!enabled) {
                end(commitDrag = false)
                holo.select(null)
                card?.update(null)
                labels.forEach(PinLabelPanel::hide)
            }
            updateCluster(holo.view.value)
        }
    }

    private fun updateCluster(view: HoloViewState) {
        val rows = if (available) view.cluster.map { ClusterPinRow(it, GeoMath.distanceMeters(view.center, it.position)) }
            else emptyList()
        clusterRows.value = rows
        clusterPanel?.entity?.let { entity ->
            val show = rows.isNotEmpty()
            if (entity.isEnabled(includeParents = false) != show) entity.setEnabled(show)
        }
    }

    private fun acceptsInput() = available && !app.state.value.hiddenForSpeed &&
        (diagnostic || app.state.value.mode == AppMode.HOLO)

    fun pickPin(poi: Poi, members: List<Poi>) {
        if (!acceptsInput()) return
        val groups = app.state.value.visiblePinGroups
        if (!poi.isShownIn(groups) || members.any { !it.isShownIn(groups) }) return
        if (members.isEmpty()) holo.pick(poi) else holo.openCluster(members)
    }

    override fun begin(surface: Vec3, ground: Vec2?): Boolean {
        gestureActive = acceptsInput() && ground != null && ground.length() <= 0.40 && pickAt(surface) == null
        if (gestureActive) scene.aimAt(ground)
        return gestureActive
    }

    override fun tap(surface: Vec3) {
        if (acceptsInput()) pickAt(surface)?.let { pickPin(it.poi, it.clusterMembers) }
    }

    private fun pickAt(surface: Vec3): RenderedPin? {
        val eye = scene.eyeInTable() ?: return null
        val rendered = scene.renderedPins()
        val hit = PinPicker.pickThrough(eye, surface, rendered.map(RenderedPin::pickable)) ?: return null
        return rendered.firstOrNull { it.poi.id == hit.id }
    }

    override fun drag(displacement: Vec2) {
        if (!gestureActive || !acceptsInput()) return
        scene.aimAt(null)
        holo.drag(displacement, scene.displayedRotation)
    }

    override fun hold(ground: Vec2) {
        scene.aimAt(null)
        if (gestureActive && acceptsInput()) placePin(ground)
    }

    override fun end(commitDrag: Boolean) {
        gestureActive = false
        scene.aimAt(null)
        if (holo.view.value.drag != null) {
            holo.endDrag(commitDrag && acceptsInput())
            holo.view.value.pan?.logRelease()
        }
    }

    fun placePin(ground: Vec2) {
        val position = scene.positionAt(ground) ?: return
        editPin {
            val saved = userPins.add(position)
            val poi = saved.toPoi()
            if (!diagnostic) resolvePlacementName(saved, poi)
            if (acceptsInput()) {
                scene.queueDrop(poi.id)
                if (!diagnostic) holo.pendingRealSpacePins[poi.id] = SystemClock.elapsedRealtime()
                holo.select(null)
            }
        }
    }

    private fun resolvePlacementName(saved: UserPin, poi: Poi) {
        val useDemo = demo()
        val pending = app.viewModelScope.async { loadDetails(poi, useDemo) }
        placementDetails[poi.id] = pending
        app.viewModelScope.launch {
            try {
                val name = pending.await().address
                if (!name.isNullOrBlank()) userPins.rename(saved.id, name)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("Aura3dPins", "holo pin name FAIL error=${error.javaClass.simpleName}")
            } finally {
                placementDetails.remove(poi.id)
            }
        }
    }

    fun pinLanded(event: PinPlaced) {
        if (acceptsInput()) {
            userPins.pins.value.firstOrNull { "user:${it.id}" == event.pinId }?.let { holo.select(it.toPoi()) }
            holo.placed(event)
        }
    }

    fun requestDelete(poi: Poi) {
        if (acceptsInput()) editPin { holo.deletePin(poi, userPins::delete) }
    }

    private fun toggle(poi: Poi) {
        if (!acceptsInput()) return
        if (poi.source == PoiSource.USER) {
            editPin {
                val id = poi.id.removePrefix("user:")
                val pin = userPins.pins.value.firstOrNull { it.id == id } ?: return@editPin
                userPins.setShowInRealSpace(id, !pin.showInRealSpace)
            }
        } else holo.toggleExtraPin(poi)
    }

    private fun editPin(action: suspend () -> Unit) {
        if (pinEdit?.isActive == true) return
        pinEdit = scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("Aura3dPins", "holo pin write FAIL error=${error.javaClass.simpleName}")
            }
        }
    }

    private fun applyConsoleAction(action: ConsoleAction) {
        if (!acceptsInput()) return
        end(commitDrag = true)
        when (action) {
            ConsoleAction.ZOOM_OUT -> holo.changeRadius(zoomIn = false)
            ConsoleAction.ZOOM_IN -> holo.changeRadius(zoomIn = true)
            ConsoleAction.COUNTERCLOCKWISE -> holo.rotate(clockwise = false)
            ConsoleAction.CLOCKWISE -> holo.rotate(clockwise = true)
            ConsoleAction.NORTH -> holo.north()
            ConsoleAction.CURRENT_LOCATION -> holo.currentLocation(app.state.value.position)
            ConsoleAction.OPEN_AR -> app.setMode(AppMode.AR)
            ConsoleAction.RECALL -> {
                if (recall?.isActive != true) recall = scope.launch { scene.recenter() }
            }
        }
    }

    fun updateLabels(pins: List<RenderedPin>, eye: Vec3?) {
        if (!available) return
        val selected = holo.view.value.selectedPin
        val selectedPin = pins.firstOrNull { it.poi.id == selected?.id }
        val updated = selectedPin?.poi
        if (selected != null && updated != null && (updated.heightSource == HeightSource.WIKIDATA ||
                (updated.heightSource == HeightSource.VECTOR_TILE && selected.heightSource != HeightSource.WIKIDATA))
        ) {
            val refreshed = selected.copy(heightMeters = updated.heightMeters, heightSource = updated.heightSource)
            if (refreshed != selected) holo.select(refreshed)
        }
        val groups = app.state.value.visiblePinGroups
        val ranked = pins.filter { it.poi.isShownIn(groups) && it.clusterMembers.all { poi -> poi.isShownIn(groups) } }
            .sortedWith(compareByDescending<RenderedPin> { it.clusterMembers.isNotEmpty() }.thenByDescending { it.poi.importance })
        val shown = (listOfNotNull(selectedPin) + ranked).distinctBy { it.poi.id }.take(labels.size)
        for ((index, label) in labels.withIndex()) {
            val pin = shown.getOrNull(index)
            if (pin == null) label.hide() else label.update(pin, eye)
        }
    }

    fun dispose() {
        available = false
        end(commitDrag = false)
        holo.select(null)
        app.selectPin(null)
        plate?.dispose()
        console?.dispose()
        card?.dispose()
        clusterPanel?.dispose()
        labels.forEach(PinLabelPanel::dispose)
    }

    private suspend fun loadDetails(poi: Poi, useDemo: Boolean): PinDetails = try {
        detailsRepository.details(poi, useDemo)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w("Aura3dPins", "holo details FAIL error=${error.javaClass.simpleName}")
        placeholder(poi)
    }

    private fun placeholder(poi: Poi) = PinDetails(poi, null, null, null, poi.groundElevationMeters,
        poi.tags["opening_hours"], poi.tags["website"])
}

private fun UserPin.toPoi() = Poi("user:$id", name, position, PoiCategory.USER, null, null, null, 1.0,
    if (note.isBlank()) emptyMap() else mapOf("description" to note), PoiSource.USER)
