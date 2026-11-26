package io.github.yamichi77.aura3dmaps.diorama.scene

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.diorama.geometry.BaseMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaGeometryBuilder
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.geometry.GeometryStats
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshPalette
import io.github.yamichi77.aura3dmaps.diorama.geometry.PinMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.annulus
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import io.github.yamichi77.aura3dmaps.diorama.input.PickablePin
import io.github.yamichi77.aura3dmaps.diorama.input.INPUT_TAG
import io.github.yamichi77.aura3dmaps.diorama.input.PinGesture
import io.github.yamichi77.aura3dmaps.diorama.input.PinHitBox
import io.github.yamichi77.aura3dmaps.diorama.input.PlateGestureState
import io.github.yamichi77.aura3dmaps.diorama.ui.HoloCardPanel
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class HoloBuildStats(
    val buildMillis: Double,
    val uploadMillis: Double,
    val maxLayerMillis: Double,
    val geometry: GeometryStats,
    val baseTriangles: Int,
) {
    val triangles get() = geometry.triangleCount + baseTriangles
}

internal data class RenderedPin(val poi: Poi, val base: Vec3, val head: Vec3) {
    fun pickable() = PickablePin(poi.id, base, head)
}

internal class HoloTableScene(
    private val session: Session,
    private val headPoses: StateFlow<HeadPose?>,
    private val useVertexColors: Boolean,
) {
    val tableRoot = group("tableRoot", session.scene.activitySpace).apply { setEnabled(false) }
    private val recentering = Mutex()
    private val placement = TablePlacement(session, tableRoot, headPoses)
    private val materials = MeshLayerEntity.Materials(session)
    private val base = group("base", tableRoot)
    private val northGroup = group("northGroup", tableRoot)
    private val details = group("ticks and projection", base)
    private val currentLocation = group("currentLocation", tableRoot).apply { setEnabled(false) }
    private val ripples = group("ripples", tableRoot)
    private val selection = group("Selected pin", tableRoot).apply { setEnabled(false) }
    private lateinit var selectionHead: Entity
    private lateinit var hitBoxTemplate: MeshEntity
    private lateinit var hoverTemplate: MeshEntity
    private val retired = ArrayDeque<Entity>()
    private lateinit var aimRing: Entity
    private lateinit var leader: List<Entity>
    private var aim: Pair<Vec2, Long>? = null
    private val pendingDrops = mutableMapOf<String, Double?>()
    var interaction: HoloInteraction? = null
    val interactive get() = baseReady && readyToPlace && wantsHolo && visibility.enabled
    var displayedRotation = 0.0
        private set
    private var desiredView: HoloViewState? = null
    private var rotationFrom = 0.0
    private var rotationTo = 0.0
    private var rotationStart = 0L
    private var contentOffset = Vec3.ZERO
    private var contentYaw = 0.0
    private var edgeRevealStart = 0L
    private val rim = mutableListOf<Entity>()
    private lateinit var outerDash: Entity
    private lateinit var sweep: Entity
    private lateinit var loadingArc: Entity
    private lateinit var headingArrow: Entity
    private lateinit var locationRipple: Entity
    private val pinRipples = mutableListOf<LandingRipple>()
    private var nextRipple = 0
    private var baseTriangles = 0
    private var baseMaxLayerMillis = 0.0

    private var content: Content? = null
    private var location: LocationSample? = null
    private var wantsHolo = false
    private var readyToPlace = false
    private var baseReady = false
    private var visibility = holoVisibility(MotionState.NO_FIX)
    private var loading = false
    private var phase = HoloPhase.HIDDEN
    private var phaseStart = 0L
    private val clockStart = System.nanoTime()
    private var lastPinFrame = 0L
    private var appliedPhase: HoloPhase? = null

    suspend fun initialize() {
        val parts = withContext(Dispatchers.Default) {
            val geometry = BaseMesher.build()
            val rimMeshes = BaseMesher.rimSegments()
            val meshes = listOf(geometry.ticks, geometry.distanceRings, geometry.projector, geometry.northMarker,
                geometry.outerDash, geometry.sweep, geometry.loadingArc, BaseMesher.locationRing(),
                BaseMesher.locationDirection(), geometry.ripple, BaseMesher.landingRipple())
            baseTriangles = (rimMeshes + meshes.dropLast(1)).sumOf(MeshData::triangleCount) +
                PIN_RIPPLE_COUNT * meshes.last().triangleCount
            (rimMeshes + meshes).map { checkNotNull(it.pack(useVertexColors)) }
        }.iterator()
        val uploads = Uploads()
        repeat(BaseMesher.RIM_SEGMENTS) { rim += checkNotNull(uploads.layer(base, parts.next())) }
        repeat(3) { uploads.layer(details, parts.next()) }
        uploads.layer(northGroup, parts.next())
        outerDash = checkNotNull(uploads.layer(tableRoot, parts.next()))
        sweep = checkNotNull(uploads.layer(tableRoot, parts.next()))
        loadingArc = checkNotNull(uploads.layer(tableRoot, parts.next())).apply { setEnabled(loading) }
        uploads.layer(currentLocation, parts.next())
        headingArrow = checkNotNull(uploads.layer(currentLocation, parts.next()))
        locationRipple = checkNotNull(uploads.layer(ripples, parts.next())).apply { setEnabled(false) }
        val landingMesh = parts.next()
        repeat(PIN_RIPPLE_COUNT) {
            val node = checkNotNull(uploads.layer(ripples, landingMesh)).apply { setEnabled(false) }
            pinRipples += LandingRipple(node)
        }
        val effects = withContext(Dispatchers.Default) {
            val selected = PinMesher.selectionMarker()
            val reticle = mesh { annulus(Vec3.ZERO, 1.0, 0.94, 40, MeshPalette.amber.withAlpha(0.75)) }
            val line = mesh {
                val color = MeshPalette.magenta.withAlpha(0.60)
                crossStrip(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), 0.0012, color, color)
            }
            baseTriangles += reticle.triangleCount + 2 * line.triangleCount +
                selected.stemMesh.triangleCount + selected.headMesh.triangleCount
            listOf(selected.stemMesh, selected.headMesh, reticle, line).map { it.pack(useVertexColors) }
        }
        uploads.layer(selection, effects[0])
        selectionHead = checkNotNull(uploads.layer(selection, effects[1]))
        aimRing = checkNotNull(uploads.layer(tableRoot, effects[2])).apply { setEnabled(false) }
        leader = List(2) {
            checkNotNull(uploads.layer(tableRoot, effects[3])).apply { setEnabled(false) }
        }
        val templates = group("pin mesh templates", tableRoot).apply { setEnabled(false) }
        val (box, hover) = withContext(Dispatchers.Default) {
            PinHitBox.meshData().pack(false) to PinMesher.headMesh(MeshPalette.magenta, opacity = 0.80).pack(useVertexColors)
        }
        hitBoxTemplate = checkNotNull(uploads.layer(templates, box))
        hoverTemplate = checkNotNull(uploads.layer(templates, hover))
        Log.i(INPUT_TAG, "pinHitBoxHalfExtentM=${PinHitBox.HALF_EXTENT} " +
            "hoverScale=${PinGesture.HOVER_SCALE} pressLimitMs=${PinGesture.MAX_PRESS_MILLIS} " +
            "moveLimitM=${PinGesture.MAX_MOVEMENT_METERS}")
        baseMaxLayerMillis = uploads.maxMillis
        baseReady = true
        refreshLocation()
        refreshVisibility()
    }

    suspend fun recenter() = recentering.withLock {
        readyToPlace = false
        interaction?.refreshAvailability()
        setPhase(HoloPhase.HIDDEN)
        tableRoot.setEnabled(false)
        placement.recenter()
        readyToPlace = true
        refreshVisibility()
    }

    fun showHolo(show: Boolean) {
        wantsHolo = show
        refreshVisibility()
    }

    fun updateMotion(motion: MotionState) {
        val next = holoVisibility(motion)
        if (visibility == next) return
        visibility = next
        tableRoot.setAlpha(next.alpha)
        refreshVisibility()
    }

    fun setLoading(loading: Boolean) {
        if (this.loading == loading) return
        this.loading = loading
        if (baseReady) loadingArc.setEnabled(loading)
    }

    fun updateLocation(sample: LocationSample?) {
        if (location == sample) return
        location = sample
        refreshLocation()
    }

    private fun refreshLocation() {
        if (!baseReady) return
        val projection = content?.let(::displayedProjection)
        val position = if (projection != null) location?.let { projection.project(LatLng(it.latitude, it.longitude)) }
            ?.takeIf { it.length() <= projection.view.tableRadius } else null
        currentLocation.setEnabled(position != null)
        locationRipple.setEnabled(position != null)
        if (position != null && projection != null) {
            currentLocation.setPose(Pose(position.toVector3()))
            locationRipple.setPose(Pose((position + Vec3(0.0, 0.0015, 0.0)).toVector3()))
            val bearing = location?.bearingDeg?.takeIf(Float::isFinite)
            headingArrow.setEnabled(bearing != null)
            if (bearing != null) headingArrow.setPose(yawPose(projection.view.rotationDegrees - bearing))
        }
    }

    private fun displayedCenter(current: Content) = desiredView
        ?.takeIf { it.radiusMeters == current.view.radiusMeters }?.displayCenter() ?: current.view.center

    private fun displayedProjection(current: Content) = DioramaProjection(current.view.geometryView().copy(
        center = displayedCenter(current), rotationDegrees = displayedRotation))

    fun positionAt(point: Vec2): LatLng? = content?.let { displayedProjection(it).unproject(point.x, point.y) }

    fun setView(view: HoloViewState) {
        val previous = desiredView
        desiredView = view
        if (previous == null) {
            displayedRotation = view.rotationDegrees
            rotationTo = displayedRotation
        } else if (previous.rotationDegrees != view.rotationDegrees) {
            rotationFrom = displayedRotation
            val delta = ((view.rotationDegrees - displayedRotation) % 360 + 540) % 360 - 180
            rotationTo = rotationFrom + delta
            rotationStart = System.nanoTime()
        }
        if (baseReady && content != null) {
            applyContentPose()
            if (previous?.selectedPin?.id != view.selectedPin?.id) {
                renderedPins().firstOrNull { it.poi.id == view.selectedPin?.id }?.let { ripple(it.base, seconds()) }
                lastPinFrame = 0
            }
        }
    }

    private fun applyContentPose() {
        val current = content ?: return
        val offset = displayedProjection(current).project(current.view.center)
        val yaw = displayedRotation - current.view.rotationDegrees
        if (offset == contentOffset && yaw == contentYaw) return
        contentOffset = offset
        contentYaw = yaw
        current.root.setPose(yawPose(yaw, offset))
        northGroup.setPose(yawPose(displayedRotation))
        refreshLocation()
    }

    fun eyeInTable(): Vec3? = headPoses.value?.perceptionPosition?.let {
        session.scene.perceptionSpace.transformPoseTo(Pose(it), tableRoot).translation.toVec3()
    }

    fun perceptionPoint(local: Vec3): Vec3? {
        if (!readyToPlace) return null
        val tablePose = tableRoot.transformPoseTo(Pose.Identity, session.scene.perceptionSpace)
        return io.github.yamichi77.aura3dmaps.ar.scene.tableToPerception(tablePose, local.toVector3()).toVec3()
    }

    fun renderedPins(): List<RenderedPin> = content?.pins.orEmpty().mapNotNull { pin ->
        if (!pin.landed) null else RenderedPin(pin.poi, toTable(pin.basePosition), toTable(pin.headPosition + pin.headOffset))
    }.filter { hypot(it.base.x, it.base.z) <= 0.40 }

    private fun toTable(position: Vec3): Vec3 {
        val yaw = Math.toRadians(contentYaw)
        return contentOffset + Vec3(
            cos(yaw) * position.x + sin(yaw) * position.z, position.y,
            -sin(yaw) * position.x + cos(yaw) * position.z,
        )
    }

    fun aimAt(point: Vec2?) {
        aim = point?.let { it to System.nanoTime() }
        if (baseReady && point == null) aimRing.setEnabled(false)
    }

    fun queueDrop(id: String) {
        pendingDrops[id] = null
    }

    private fun seconds(now: Long = System.nanoTime()) = (now - clockStart) / 1_000_000_000.0

    suspend fun prepareView(view: HoloViewState) {
        val oldView = content?.view ?: return
        if (oldView.radiusMeters == view.radiusMeters || phase == HoloPhase.HIDDEN ||
            phase == HoloPhase.DISAPPEARING || phase == HoloPhase.ZOOM_WAIT) return
        if (phase != HoloPhase.ZOOM_OUT) setPhase(HoloPhase.ZOOM_OUT)
        while (phase == HoloPhase.ZOOM_OUT) withFrameNanos { }
    }

    suspend fun replaceContent(
        view: HoloViewState,
        features: MapFeatures,
        pois: List<Poi>,
        pan: HoloPanTiming? = null,
        shouldInstall: () -> Boolean = { true },
    ): HoloBuildStats? {
        val poisById = pois.associateBy(Poi::id)
        val built = withContext(Dispatchers.Default) {
            val start = System.nanoTime()
            val geometry = DioramaGeometryBuilder.build(features, pois, view.geometryView(),
                pinExtraTriangles = PinHitBox.TRIANGLES + 8)
            val rings = geometry.buildingFaces.zip(geometry.buildingEdges) { faces, edges ->
                listOf(faces.pack(useVertexColors), edges.pack(useVertexColors))
            }
            val layers = listOf(
                geometry.roads.pack(useVertexColors),
                geometry.rails.pack(useVertexColors),
                // PLAN §8: flat surfaces stay at or below 30%, even when their outlines share a material.
                geometry.water.pack(useVertexColors, fallbackAlphaLimit = 0.30f),
                geometry.parks.pack(useVertexColors, fallbackAlphaLimit = 0.30f),
            )
            val grid = geometry.grid.pack(useVertexColors)
            val pins = geometry.pins.map {
                PackedPin(poisById.getValue(it.id), it.base, it.head, it.stemMesh.pack(useVertexColors), it.headMesh.pack(useVertexColors))
            }
            Prepared(rings, layers, grid, pins, geometry.stats, (System.nanoTime() - start) / 1_000_000.0)
        }
        if (!shouldInstall()) return null
        pan?.geometryReady(built.millis, built.stats.triangleCount + baseTriangles)
        val old = content
        val showBuildingsEarly = pan != null && phase == HoloPhase.VISIBLE &&
            old?.view?.radiusMeters == view.radiusMeters && old.view.center != view.center
        val root = group("contentRoot", tableRoot).apply { setEnabled(false) }
        val buildings = group("buildings", root)
        val uploads = Uploads()
        var committed = false
        var showingEarly = false
        try {
            val rings = built.rings.mapIndexed { index, layers ->
                val ring = group("buildings $index", buildings).apply { setEnabled(false) }
                for (layer in layers) {
                    uploads.layer(ring, layer, ownFrame = pan != null)
                    if (!shouldInstall()) return null
                }
                ring.setEnabled(true)
                ring
            }
            // Replace the whole clipped city together, before uploading streets and pin meshes.
            if (showBuildingsEarly && built.stats.buildingTriangles > 0) {
                root.setPose(yawPose(displayedRotation - view.rotationDegrees))
                old.buildings.setEnabled(false)
                root.setEnabled(true)
                showingEarly = true
                withFrameNanos { if (shouldInstall()) pan.buildingsSubmitted() }
                if (!shouldInstall()) return null
            }
            val extras = group("map and pins", root).apply { setEnabled(false) }
            val map = group("roads, rails, water and parks", extras)
            built.layers.forEach { uploads.layer(map, it) }
            val grid = uploads.layer(extras, built.grid)
            val pins = built.pins.mapIndexed { index, pin ->
                if (!shouldInstall()) return null
                val node = group("pin $index", extras)
                val stem = checkNotNull(uploads.layer(node, pin.stem))
                val head = checkNotNull(uploads.layer(node, pin.head, Pose(pin.headPosition.toVector3())))
                uploads.yieldIfBusy()
                val targetStart = System.nanoTime()
                val hitBox = MeshEntity.create(session, hitBoxTemplate.mesh, hitBoxTemplate.materials, parent = node)
                val hover = MeshEntity.create(session, hoverTemplate.mesh, hoverTemplate.materials, parent = node)
                val target = HoloPinTarget(session, pin.poi, hitBox, hover) { interaction?.pickPin(it) }
                uploads.record(System.nanoTime() - targetStart)
                Pin(pin.poi, node, stem, head, target, pin.basePosition, pin.headPosition,
                    landed = phase != HoloPhase.APPEARING && pin.poi.id !in pendingDrops)
            }
            if (!shouldInstall()) return null
            content = Content(view, root, buildings, rings, map, grid, pins)
            edgeRevealStart = if (phase == HoloPhase.VISIBLE && desiredView?.drag == null &&
                old?.view?.radiusMeters == view.radiusMeters && old.view.center != view.center
            ) System.nanoTime() else 0L
            contentOffset = Vec3.ZERO
            contentYaw = 0.0
            root.setPose(Pose.Identity)
            applyContentPose()
            committed = true
            northGroup.setPose(yawPose(displayedRotation))
            refreshLocation()
            if (phase == HoloPhase.ZOOM_WAIT) setPhase(HoloPhase.ZOOM_IN)
            appliedPhase = null
            lastPinFrame = 0
            renderFrame(System.nanoTime())
            extras.setEnabled(true)
            root.setEnabled(true)
            old?.root?.let(::retire)
            pan?.uploadReady(uploads.totalMillis, uploads.maxMillis)
            if (!showingEarly && pan != null && built.stats.buildingTriangles > 0) {
                withFrameNanos { pan.buildingsSubmitted() }
            }
            return HoloBuildStats(built.millis, uploads.totalMillis, maxOf(baseMaxLayerMillis, uploads.maxMillis),
                built.stats, baseTriangles)
        } finally {
            if (!committed) {
                if (showingEarly) old?.buildings?.setEnabled(true)
                retire(root)
            }
        }
    }

    suspend fun animate() {
        while (true) withFrameNanos {
            renderFrame(System.nanoTime())
            disposeRetired()
        }
    }

    private fun retire(root: Entity) {
        root.setEnabled(false)
        retired.addLast(root)
    }

    private fun disposeRetired() {
        val start = System.nanoTime()
        while (retired.isNotEmpty() && System.nanoTime() - start < 2_000_000L) {
            val node = retired.last()
            val children = node.children
            if (children.isEmpty()) retired.removeLast().dispose()
            else retired.addAll(children)
        }
    }

    private fun refreshVisibility() {
        interaction?.refreshAvailability()
        if (!visibility.enabled || !readyToPlace || !baseReady) {
            tableRoot.setEnabled(false)
            setPhase(HoloPhase.HIDDEN)
            return
        }
        if (wantsHolo) {
            if (phase == HoloPhase.HIDDEN || phase == HoloPhase.DISAPPEARING) {
                setPhase(HoloPhase.APPEARING)
                renderFrame(phaseStart)
                tableRoot.setEnabled(true)
            }
        } else if (phase != HoloPhase.HIDDEN && phase != HoloPhase.DISAPPEARING) {
            setPhase(HoloPhase.DISAPPEARING)
        }
    }

    private fun setPhase(next: HoloPhase) {
        if (next == phase) return
        if (phase == HoloPhase.APPEARING) content?.pins?.forEach { it.root.setPose(Pose.Identity) }
        phase = next
        phaseStart = System.nanoTime()
        if (next == HoloPhase.APPEARING || next == HoloPhase.HIDDEN) {
            content?.pins?.forEach { it.landed = false }
            pinRipples.forEach { it.start = null; it.entity.setEnabled(false) }
        }
    }

    private fun renderFrame(now: Long) {
        if (phase == HoloPhase.HIDDEN) return
        var elapsed = (now - phaseStart) / 1_000_000_000.0
        if (phase == HoloPhase.APPEARING && content == null && elapsed > HoloAnimator.BEFORE_BUILDINGS_SECONDS) {
            // The rim and loading arc can be visible while tiles are still arriving.
            elapsed = HoloAnimator.BEFORE_BUILDINGS_SECONDS
            phaseStart = now - (elapsed * 1_000_000_000).toLong()
        }
        when {
            phase == HoloPhase.DISAPPEARING && elapsed >= HoloAnimator.DISAPPEAR_SECONDS -> {
                tableRoot.setEnabled(false)
                setPhase(HoloPhase.HIDDEN)
                return
            }
            phase == HoloPhase.APPEARING && elapsed >= HoloAnimator.APPEAR_SECONDS -> setPhase(HoloPhase.VISIBLE)
            phase == HoloPhase.ZOOM_OUT && elapsed >= HoloAnimator.ZOOM_OUT_SECONDS -> setPhase(HoloPhase.ZOOM_WAIT)
            phase == HoloPhase.ZOOM_IN && elapsed >= HoloAnimator.ZOOM_IN_SECONDS -> setPhase(HoloPhase.VISIBLE)
        }
        val transitioning = phase != HoloPhase.VISIBLE && phase != HoloPhase.ZOOM_WAIT
        if (transitioning || appliedPhase != phase) applyTransition(elapsed)
        appliedPhase = phase
        if (edgeRevealStart != 0L) {
            val progress = ((now - edgeRevealStart) / 180_000_000.0).coerceIn(0.0, 1.0)
            content?.rings?.lastOrNull()?.setAlpha((0.72 + 0.28 * progress).toFloat())
            if (progress == 1.0) edgeRevealStart = 0L
        }
        if (rotationStart != 0L) {
            val progress = ((now - rotationStart) / 300_000_000.0).coerceIn(0.0, 1.0)
            val eased = progress * progress * (3 - 2 * progress)
            displayedRotation = rotationFrom + (rotationTo - rotationFrom) * eased
            applyContentPose()
            if (progress == 1.0) rotationStart = 0
        }
        val seconds = seconds(now)
        aim?.let { (point, start) ->
            val progress = ((now - start) / (PlateGestureState.HOLD_MILLIS * 1_000_000.0)).coerceIn(0.0, 1.0)
            aimRing.setPose(Pose(point.atHeight(0.0025).toVector3()))
            aimRing.setScale((0.035 - 0.030 * progress).toFloat())
            if (!aimRing.isEnabled(includeParents = false)) aimRing.setEnabled(true)
        }
        outerDash.setPose(yawPose(-HoloAnimator.spin(seconds, 40.0)))
        sweep.setPose(yawPose(-HoloAnimator.spin(seconds, 8.0)))
        if (loading) loadingArc.setPose(yawPose(-HoloAnimator.spin(seconds, 1.2)))
        if (currentLocation.isEnabled(includeParents = false)) {
            val progress = (seconds % HoloAnimator.LOCATION_RIPPLE_SECONDS / HoloAnimator.LOCATION_RIPPLE_SECONDS).toFloat()
            locationRipple.setScale(progress.coerceAtLeast(0.001f))
            locationRipple.setAlpha(1f - progress)
        }
        if (now - lastPinFrame >= HoloAnimator.PIN_UPDATE_NANOS) {
            updatePins(seconds, elapsed)
            updateSelection()
            interaction?.updateLabels(renderedPins(), eyeInTable())
            lastPinFrame = now
        }
        for (ripple in pinRipples) {
            val start = ripple.start ?: continue
            val progress = ((seconds - start) / HoloAnimator.LANDING_RIPPLE_SECONDS).toFloat()
            if (progress >= 1f) {
                ripple.entity.setEnabled(false)
                ripple.start = null
            } else {
                ripple.entity.setScale(progress.coerceAtLeast(0.001f))
                ripple.entity.setAlpha(1f - progress)
            }
        }
    }

    private fun applyTransition(elapsed: Double) {
        val detail = HoloAnimator.detailAlpha(phase, elapsed)
        details.setAlpha(detail)
        northGroup.setAlpha(detail)
        outerDash.setAlpha(detail)
        sweep.setAlpha(detail)
        currentLocation.setAlpha(detail)
        ripples.setAlpha(detail)
        base.setScale(HoloAnimator.rimScale(phase, elapsed).coerceAtLeast(0.001f))
        rim.forEachIndexed { index, node -> node.setAlpha(HoloAnimator.rimAlpha(phase, elapsed, index)) }
        content?.let { current ->
            current.grid?.setAlpha(detail)
            current.map.setAlpha(detail)
            current.rings.forEachIndexed { index, node ->
                val scale = HoloAnimator.ringScale(phase, elapsed, index)
                node.setScale(Vector3(1f, scale.coerceAtLeast(0.001f), 1f))
                node.setEnabled(scale > 0f)
            }
            current.pins.forEachIndexed { index, pin ->
                pin.root.setAlpha(HoloAnimator.pinAlpha(phase, elapsed, index))
            }
        }
    }

    private fun updatePins(seconds: Double, elapsed: Double) {
        content?.pins?.forEachIndexed { index, pin ->
            val id = pin.poi.id
            val placed = id in pendingDrops
            val drop = when {
                placed -> {
                    val start = pendingDrops[id] ?: seconds.also { pendingDrops[id] = it }
                    val progress = ((seconds - start) / 0.24).coerceIn(0.0, 1.0)
                    0.06 * (1 - progress * progress)
                }
                phase == HoloPhase.APPEARING -> HoloAnimator.pinFallHeight(elapsed, index)
                else -> 0.0
            }
            if (pin.drop != drop) {
                pin.root.setPose(Pose(Vector3(0f, drop.toFloat(), 0f)))
                pin.drop = drop
            }
            val bob = if (drop > 0.0) 0.0 else HoloAnimator.pinBob(seconds, index)
            pin.headOffset = Vec3(0.0, drop + bob, 0.0)
            pin.spin = HoloAnimator.spin(seconds, 6.0) + index * 23
            pin.head.setPose(yawPose(pin.spin, pin.headPosition + Vec3(0.0, bob, 0.0)))
            if (!pin.landed && (placed && drop == 0.0 || !placed && (phase == HoloPhase.VISIBLE ||
                    phase == HoloPhase.APPEARING && elapsed >= HoloAnimator.pinLandingTime(index)))) {
                pin.landed = true
                ripple(toTable(pin.basePosition), seconds)
                if (placed) {
                    pendingDrops.remove(id)
                    interaction?.pinLanded(PinPlaced(id, toTable(pin.headPosition + pin.headOffset)))
                }
            }
        }
    }

    private fun ripple(base: Vec3, seconds: Double) {
        val ripple = pinRipples[nextRipple]
        nextRipple = (nextRipple + 1) % pinRipples.size
        ripple.start = seconds
        ripple.entity.setPose(Pose((base + Vec3(0.0, 0.001, 0.0)).toVector3()))
        ripple.entity.setScale(0.001f)
        ripple.entity.setAlpha(1f)
        ripple.entity.setEnabled(true)
    }

    private fun updateSelection() {
        val id = desiredView?.selectedPin?.id
        val pins = content?.pins.orEmpty()
        val selected = pins.firstOrNull { it.poi.id == id }
            ?.takeIf { toTable(it.basePosition).let { base -> hypot(base.x, base.z) <= 0.40 } }
            ?.takeIf { interactive && (it.landed || it.poi.id in pendingDrops) }
        for (pin in pins) {
            val localHead = PinHitBox.center(pin.headPosition, pin.headOffset.y - pin.drop)
            val pickable = interactive && desiredView?.drag == null && pin.landed &&
                toTable(pin.basePosition).let { hypot(it.x, it.z) <= 0.40 }
            pin.target.update(pickable, localHead, pin.spin)
            val showStem = pin !== selected
            val showHead = showStem && !pin.target.hovered
            if (pin.stem.isEnabled(includeParents = false) != showStem) pin.stem.setEnabled(showStem)
            if (pin.head.isEnabled(includeParents = false) != showHead) pin.head.setEnabled(showHead)
        }
        if (selection.isEnabled(includeParents = false) != (selected != null)) selection.setEnabled(selected != null)
        if (selected != null) {
            val base = toTable(selected.basePosition + Vec3(0.0, selected.drop, 0.0))
            val head = toTable(selected.headPosition + selected.headOffset)
            selection.setPose(Pose(base.toVector3()))
            selectionHead.setPose(yawPose(selected.spin + contentYaw, head - base))
            if (selectionHead.isEnabled(includeParents = false) == selected.target.hovered) {
                selectionHead.setEnabled(!selected.target.hovered)
            }
            val edge = HoloCardPanel.leftEdge
            val bend = edge - Vec3(0.075, 0.0, 0.0)
            placeLeader(leader[0], head, bend)
            placeLeader(leader[1], bend, edge)
        } else {
            for (line in leader) {
                if (line.isEnabled(includeParents = false)) line.setEnabled(false)
            }
        }
    }

    private fun placeLeader(entity: Entity, start: Vec3, end: Vec3) {
        val direction = end - start
        val yaw = Math.toDegrees(atan2(-direction.z, direction.x))
        val rise = Math.toDegrees(atan2(direction.y, hypot(direction.x, direction.z)))
        val rotation = Quaternion.fromAxisAngle(Vector3.Up, yaw.toFloat()) *
            Quaternion.fromAxisAngle(Vector3(0f, 0f, 1f), rise.toFloat())
        entity.setPose(Pose(start.toVector3(), rotation))
        entity.setScale(Vector3(direction.length().toFloat().coerceAtLeast(0.001f), 1f, 1f))
        if (!entity.isEnabled(includeParents = false)) entity.setEnabled(true)
    }

    private fun group(name: String, parent: Entity) = Entity.create(session, name, parent = parent)

    fun dispose() {
        interaction?.dispose()
        placement.dispose()
    }

    private inner class Uploads {
        private var frameStart = System.nanoTime()
        private var total = 0L
        private var max = 0L
        val totalMillis get() = total / 1_000_000.0
        val maxMillis get() = max / 1_000_000.0

        suspend fun layer(parent: Entity, data: PackedMesh?, pose: Pose = Pose.Identity, ownFrame: Boolean = false): MeshEntity? {
            if (data == null) return null
            yieldIfBusy(ownFrame)
            val layer = MeshLayerEntity(session, parent, materials)
            record(layer.replace(data, pose))
            return layer.entity
        }

        suspend fun yieldIfBusy(ownFrame: Boolean = false) {
            if (ownFrame || System.nanoTime() - frameStart >= 3_000_000L) {
                withFrameNanos { frameStart = System.nanoTime() }
            }
        }

        fun record(duration: Long) {
            total += duration
            max = maxOf(max, duration)
        }
    }

    private data class Prepared(
        val rings: List<List<PackedMesh?>>,
        val layers: List<PackedMesh?>,
        val grid: PackedMesh?,
        val pins: List<PackedPin>,
        val stats: GeometryStats,
        val millis: Double,
    )

    private data class PackedPin(val poi: Poi, val basePosition: Vec3, val headPosition: Vec3, val stem: PackedMesh?, val head: PackedMesh?)
    private data class Pin(val poi: Poi, val root: Entity, val stem: Entity, val head: Entity,
                           val target: HoloPinTarget, val basePosition: Vec3,
                           val headPosition: Vec3, var landed: Boolean, var drop: Double = 0.0,
                           var spin: Double = 0.0, var headOffset: Vec3 = Vec3.ZERO)
    private data class Content(val view: HoloViewState, val root: Entity,
                               val buildings: Entity, val rings: List<Entity>, val map: Entity, val grid: Entity?, val pins: List<Pin>)
    private data class LandingRipple(val entity: Entity, var start: Double? = null)

    private companion object {
        const val PIN_RIPPLE_COUNT = 12
    }
}
