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
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.data.pins.isShownIn
import io.github.yamichi77.aura3dmaps.diorama.geometry.BUILDING_RING_COUNT
import io.github.yamichi77.aura3dmaps.diorama.geometry.BaseMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaGeometryBuilder
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.geometry.FlatGeometryStats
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
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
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
    val inRangePins: Int,
    val clusters: Int,
) {
    val triangles get() = geometry.triangleCount + baseTriangles
}

internal data class RenderedPin(val poi: Poi, val base: Vec3, val head: Vec3, val clusterMembers: List<Poi>) {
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
    private var activePan: ActivePan? = null
    private val scanRadii = List(10) { 0.40 * (2.0 / 3.0).pow(it) }
    private val scanRings = mutableListOf<Entity>()
    private var visibleScanRing: Entity? = null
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
    private var flat: FlatContent? = null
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
            val scanMeshes = scanRadii.map(BaseMesher::panScanRing)
            baseTriangles = (rimMeshes + meshes.dropLast(1) + scanMeshes).sumOf(MeshData::triangleCount) +
                PIN_RIPPLE_COUNT * meshes.last().triangleCount
            (rimMeshes + meshes + scanMeshes).map { checkNotNull(it.pack(useVertexColors)) }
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
        repeat(scanRadii.size) {
            scanRings += checkNotNull(uploads.layer(tableRoot, parts.next())).apply { setEnabled(false) }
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
        val projection = flat?.map?.view?.let(::displayedProjection)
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

    private fun displayedProjection(view: HoloViewState): DioramaProjection {
        val center = desiredView?.takeIf { it.radiusMeters == view.radiusMeters }?.displayCenter() ?: view.center
        return DioramaProjection(view.geometryView().copy(center = center, rotationDegrees = displayedRotation))
    }

    fun positionAt(point: Vec2): LatLng? =
        flat?.map?.view?.let { displayedProjection(it).unproject(point.x, point.y) }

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
        if (previous?.pan !== view.pan) {
            val interrupted = activePan != null
            clearPan()
            val timing = view.pan
            if (timing != null && interactive && phase != HoloPhase.DISAPPEARING) {
                setPhase(HoloPhase.VISIBLE)
                val rings = content?.rings
                val scales = List(BUILDING_RING_COUNT) { index ->
                    rings?.get(index)?.takeIf { it.insideTable }?.scale ?: 0f
                }
                activePan = ActivePan(timing, HoloPanTransition(timing.releaseNs, scales))
            }
            if (activePan != null || interrupted) {
                content?.pinRoot?.setEnabled(false)
                updateSelection()
                interaction?.updateLabels(emptyList(), null)
            }
            if (activePan != null || previous?.pan != null) {
                pinRipples.forEach { it.start = null; it.entity.setEnabled(false) }
            }
        }
        if (baseReady && flat != null) {
            applyContentPose()
            if (previous?.selectedPin?.id != view.selectedPin?.id) {
                renderedPins().firstOrNull { it.poi.id == view.selectedPin?.id }?.let { ripple(it.base, seconds()) }
                lastPinFrame = 0
            }
        }
    }

    private fun applyContentPose() {
        val flatMoved = flat?.map?.let(::applyMapPose) ?: false
        val buildingsMoved = content?.map?.let(::applyMapPose) ?: false
        if (flatMoved || buildingsMoved) {
            northGroup.setPose(yawPose(displayedRotation))
            refreshLocation()
        }
    }

    private fun applyMapPose(map: MapRoot): Boolean {
        val offset = displayedProjection(map.view).project(map.view.center)
        val yaw = displayedRotation - map.view.rotationDegrees
        if (offset == map.offset && yaw == map.yaw) return false
        map.offset = offset
        map.yaw = yaw
        map.root.setPose(yawPose(yaw, offset))
        return true
    }

    fun eyeInTable(): Vec3? = headPoses.value?.perceptionPosition?.let {
        session.scene.perceptionSpace.transformPoseTo(Pose(it), tableRoot).translation.toVec3()
    }

    fun perceptionPoint(local: Vec3): Vec3? {
        if (!readyToPlace) return null
        val tablePose = tableRoot.transformPoseTo(Pose.Identity, session.scene.perceptionSpace)
        return io.github.yamichi77.aura3dmaps.ar.scene.tableToPerception(tablePose, local.toVector3()).toVec3()
    }

    fun renderedPins(): List<RenderedPin> = visiblePins().mapNotNull { pin ->
        if (!pin.landed || !pin.root.isEnabled(includeParents = false)) null else RenderedPin(pin.poi, toTable(pin.basePosition),
            toTable(pin.headPosition + pin.headOffset), pin.clusterMembers)
    }.filter { hypot(it.base.x, it.base.z) <= 0.40 }

    private fun toTable(position: Vec3): Vec3 {
        val map = checkNotNull(content).map
        val yaw = Math.toRadians(map.yaw)
        return map.offset + Vec3(
            cos(yaw) * position.x + sin(yaw) * position.z, position.y,
            -sin(yaw) * position.x + cos(yaw) * position.z,
        )
    }

    private fun visiblePins() = content?.takeIf { it.pinRoot.isEnabled(includeParents = false) }?.pins.orEmpty()

    fun applyPinGroups(groups: Set<PinDisplayGroup>) {
        for (pin in content?.pins.orEmpty()) {
            val show = pin.poi.isShownIn(groups) && pin.clusterMembers.all { it.isShownIn(groups) }
            if (pin.root.isEnabled(includeParents = false) != show) pin.root.setEnabled(show)
        }
        lastPinFrame = 0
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
        val oldView = flat?.map?.view ?: return
        if (activePan != null || oldView.radiusMeters == view.radiusMeters || phase == HoloPhase.HIDDEN ||
            phase == HoloPhase.DISAPPEARING || phase == HoloPhase.ZOOM_WAIT) return
        if (phase != HoloPhase.ZOOM_OUT) setPhase(HoloPhase.ZOOM_OUT)
        while (phase == HoloPhase.ZOOM_OUT) withFrameNanos { }
    }

    suspend fun replaceContent(
        view: HoloViewState,
        features: MapFeatures,
        pois: List<Poi>,
        pan: HoloPanTiming? = null,
        shapesReady: Boolean = true,
        shouldInstall: () -> Boolean = { true },
    ): HoloBuildStats? {
        val uploads = Uploads()
        val currentPan = activePan?.takeIf { it.timing === pan }
        val transition = currentPan?.transition
        fun relevant() = shouldInstall() &&
            (transition == null || activePan === currentPan ||
                (desiredView?.pan === pan && phase == HoloPhase.VISIBLE &&
                    transition.stage(System.nanoTime()) == HoloPanTransition.Stage.COMPLETE))
        val flatFeatures = features.copy(buildings = emptyList(), pois = emptyList())
        var pendingFlat: FlatContent? = null
        var pendingRaised: Entity? = null
        try {
            if (flat?.let { it.map.view == view && it.features == flatFeatures } != true) {
                val (layers, stats, buildMillis) = withContext(Dispatchers.Default) {
                    val start = System.nanoTime()
                    val geometry = DioramaGeometryBuilder.buildFlat(flatFeatures, view.geometryView())
                    val packed = listOf(
                        geometry.grid.pack(useVertexColors),
                        geometry.roads.pack(useVertexColors),
                        geometry.rails.pack(useVertexColors),
                        // PLAN §8: area fills share materials with their outlines in the fallback.
                        geometry.water.pack(useVertexColors, fallbackAlphaLimit = 0.30f),
                        geometry.parks.pack(useVertexColors, fallbackAlphaLimit = 0.30f),
                    )
                    Triple(packed, geometry.stats, (System.nanoTime() - start) / 1_000_000.0)
                }
                if (!relevant()) return null
                val map = MapRoot(view, group("flat map", tableRoot).apply { setEnabled(false) })
                pendingFlat = FlatContent(map, flatFeatures, stats, buildMillis)
                for (layer in layers) {
                    uploads.layer(map.root, layer, shouldInstall = ::relevant)
                    if (!relevant()) return null
                }
            }
            if (transition != null) {
                pendingFlat?.let(::showFlat)
                pendingFlat = null
                if (!transition.flatShown) {
                    transition.showFlat()
                    val old = content
                    if (old != null) {
                        // Rings that could cross the edge cannot stay on screen once the clipped map is shown.
                        val offset = hypot(old.map.offset.x, old.map.offset.z)
                        for (ring in old.rings) {
                            ring.insideTable = offset + ring.radius <= view.geometryView().tableRadius
                            applyRingScale(ring, ring.scale)
                        }
                    }
                    val counts = checkNotNull(flat).stats
                    withFrameNanos { if (relevant()) pan?.flatShown(counts.triangleCount, counts.gridTriangles) }
                    if (!relevant()) return null
                }
                if (!shapesReady) return null
            }

            val flatForStats = checkNotNull(pendingFlat ?: flat)
            val flatBuildMillis = if (pendingFlat != null || pan?.completeMs?.isNaN() == true) {
                flatForStats.buildMillis
            } else 0.0
            val built = packRaised(view, features, pois, flatForStats.stats, flatBuildMillis)
            if (!relevant()) return null
            pan?.geometryReady(built.millis, built.stats.triangleCount + baseTriangles)
            val root = group("raised map", tableRoot).apply { setEnabled(false) }
            pendingRaised = root
            val rings = built.rings.mapIndexed { index, packed ->
                val group = group("buildings $index", root).apply { setEnabled(false) }
                for (layer in packed.layers) {
                    uploads.layer(group, layer, ownFrame = transition != null, shouldInstall = ::relevant)
                    if (!relevant()) return null
                }
                Ring(group, packed.radius)
            }
            val pinRoot = group("pins", root)
            val oldPins = if (transition?.dropElapsed(System.nanoTime()) != null) {
                visiblePins().filter(Pin::landed).map { it.poi.id }.toSet()
            } else emptySet()
            val pins = built.pins.mapIndexed { index, pin ->
                if (!relevant()) return null
                val node = group("pin $index", pinRoot)
                val stem = uploads.layer(node, pin.stem, shouldInstall = ::relevant)
                if (!relevant()) return null
                val head = uploads.layer(node, pin.head, Pose(pin.headPosition.toVector3()), shouldInstall = ::relevant)
                uploads.yieldIfBusy()
                if (!relevant()) return null
                val targetStart = System.nanoTime()
                val hitBox = MeshEntity.create(session, hitBoxTemplate.mesh, hitBoxTemplate.materials, parent = node)
                val hover = MeshEntity.create(session, hoverTemplate.mesh, hoverTemplate.materials, parent = node)
                val target = HoloPinTarget(session, pin.poi, hitBox, hover) { interaction?.pickPin(it, pin.clusterMembers) }
                uploads.record(System.nanoTime() - targetStart)
                Pin(pin.poi, pin.clusterMembers, node, checkNotNull(stem), checkNotNull(head), target, pin.basePosition, pin.headPosition, landed =
                    pin.poi.id !in pendingDrops && (pin.poi.id in oldPins ||
                        (phase != HoloPhase.APPEARING && transition == null)))
            }
            if (!relevant()) return null
            val startingTransition = transition?.takeIf { it.dropElapsed(System.nanoTime()) == null }
            if (startingTransition != null) {
                while (!startingTransition.canRise(System.nanoTime())) {
                    withFrameNanos { }
                    if (!relevant()) return null
                }
            }
            pendingFlat?.let(::showFlat)
            pendingFlat = null
            val old = content
            content = Content(MapRoot(view, root), rings, pinRoot, pins)
            pendingRaised = null
            applyContentPose()
            northGroup.setPose(yawPose(displayedRotation))
            refreshLocation()
            if (phase == HoloPhase.ZOOM_WAIT) setPhase(HoloPhase.ZOOM_IN)
            appliedPhase = null
            lastPinFrame = 0
            val now = System.nanoTime()
            startingTransition?.beginRise(now)
            renderFrame(now)
            root.setEnabled(true)
            old?.map?.root?.let(::retire)
            pan?.uploadReady(uploads.totalMillis, uploads.maxMillis)
            return HoloBuildStats(built.millis, uploads.totalMillis, maxOf(baseMaxLayerMillis, uploads.maxMillis),
                built.stats, baseTriangles, built.pins.sumOf { maxOf(1, it.clusterMembers.size) },
                built.pins.count { it.clusterMembers.isNotEmpty() })
        } finally {
            pendingFlat?.map?.root?.let(::retire)
            pendingRaised?.let(::retire)
        }
    }

    private fun showFlat(next: FlatContent) {
        val old = flat
        flat = next
        applyMapPose(next.map)
        next.map.root.setAlpha(HoloAnimator.detailAlpha(phase, (System.nanoTime() - phaseStart) / 1_000_000_000.0))
        next.map.root.setEnabled(true)
        old?.map?.root?.let(::retire)
        refreshLocation()
    }

    private suspend fun packRaised(
        view: HoloViewState,
        features: MapFeatures,
        pois: List<Poi>,
        flatStats: FlatGeometryStats,
        flatBuildMillis: Double,
    ): PreparedRaised = withContext(Dispatchers.Default) {
        val start = System.nanoTime()
        val geometry = DioramaGeometryBuilder.buildRaised(features, pois, view.geometryView(),
            pinExtraTriangles = PinHitBox.TRIANGLES + 8, checkActive = { ensureActive() })
        ensureActive()
        val rings = geometry.faces.zip(geometry.edges) { faces, edges ->
            ensureActive()
            PackedRing(listOf(faces.pack(useVertexColors), edges.pack(useVertexColors)),
                maxOf(groundRadius(faces), groundRadius(edges)))
        }
        val poisById = pois.associateBy(Poi::id)
        val pins = geometry.pins.map {
            PackedPin(poisById.getValue(it.id), it.clusterMembers, it.base, it.head,
                it.stemMesh.pack(useVertexColors), it.headMesh.pack(useVertexColors))
        }
        val millis = flatBuildMillis + (System.nanoTime() - start) / 1_000_000.0
        PreparedRaised(rings, pins, geometry.stats(flatStats, millis), millis)
    }

    private fun groundRadius(mesh: MeshData): Double {
        var maxSquared = 0f
        val vertices = mesh.positions
        for (index in vertices.indices step 3) {
            val x = vertices[index]
            val z = vertices[index + 2]
            maxSquared = maxOf(maxSquared, x * x + z * z)
        }
        return sqrt(maxSquared.toDouble())
    }

    suspend fun animate() {
        while (true) withFrameNanos {
            val now = System.nanoTime()
            placement.checkAnchor(now)
            renderFrame(now)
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
                tableRoot.setAlpha(visibility.alpha)
                tableRoot.setEnabled(true)
            }
        } else if (phase != HoloPhase.HIDDEN && phase != HoloPhase.DISAPPEARING) {
            setPhase(HoloPhase.DISAPPEARING)
        }
    }

    private fun clearPan() {
        activePan = null
        visibleScanRing?.setEnabled(false)
        visibleScanRing = null
    }

    private fun setPhase(next: HoloPhase) {
        if (next == phase) return
        if (next != HoloPhase.VISIBLE) clearPan()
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
                placement.releaseAnchor()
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
        val pan = activePan
        if (pan != null) renderPan(pan, now)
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
            updatePins(seconds, elapsed, pan?.transition?.dropElapsed(now))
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
        if (pan?.transition?.stage(now) == HoloPanTransition.Stage.COMPLETE) clearPan()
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
        flat?.map?.root?.setAlpha(detail)
        if (activePan != null) return
        content?.let { current ->
            current.rings.forEachIndexed { index, ring ->
                applyRingScale(ring, HoloAnimator.ringScale(phase, elapsed, index))
            }
            current.pins.forEachIndexed { index, pin ->
                applyPinAlpha(pin, HoloAnimator.pinAlpha(phase, elapsed, index))
            }
        }
    }

    private fun renderPan(pan: ActivePan, now: Long) {
        val transition = pan.transition
        content?.rings?.forEachIndexed { index, ring ->
            applyRingScale(ring, transition.ringScale(now, index))
        }
        val dropElapsed = transition.dropElapsed(now)
        if (dropElapsed != null && pan.timing.riseStartMs.isNaN() && transition.ringScale(now, 0) > 0f) {
            pan.timing.riseStarted(now)
        }
        for ((index, pin) in visiblePins().withIndex()) {
            applyPinAlpha(pin, dropElapsed?.let { HoloAnimator.pinDropAlpha(it, index) } ?: 0f)
        }
        val scan = transition.scanProgress(now)
        if (scan > 0f && scan < 1f) {
            // Scale within [2/3, 1] so the prebuilt 6mm stroke stays 4–6mm.
            val radius = (scan * scanRadii.first()).coerceAtLeast(scanRadii.last() * (2.0 / 3.0))
            val index = scanRadii.indexOfLast { radius <= it }
            val ring = scanRings[index]
            val scale = (radius / scanRadii[index]).toFloat()
            ring.setScale(Vector3(scale, 1f, scale))
            ring.setAlpha(1f - scan)
            if (visibleScanRing !== ring) {
                visibleScanRing?.setEnabled(false)
                ring.setEnabled(true)
                visibleScanRing = ring
            }
        } else if (visibleScanRing != null) {
            visibleScanRing?.setEnabled(false)
            visibleScanRing = null
        }
    }

    private fun applyRingScale(ring: Ring, scale: Float) {
        if (ring.scale != scale) {
            ring.scale = scale
            ring.node.setScale(Vector3(1f, scale.coerceAtLeast(0.001f), 1f))
        }
        val enabled = scale > 0f && ring.insideTable
        if (ring.enabled != enabled) {
            ring.enabled = enabled
            ring.node.setEnabled(enabled)
        }
    }

    private fun applyPinAlpha(pin: Pin, alpha: Float) {
        if (pin.alpha == alpha) return
        pin.alpha = alpha
        pin.root.setAlpha(alpha)
    }

    private fun updatePins(seconds: Double, elapsed: Double, panDropElapsed: Double?) {
        visiblePins().forEachIndexed { index, pin ->
            val id = pin.poi.id
            val placed = panDropElapsed == null && id in pendingDrops
            val drop = when {
                placed -> {
                    val start = pendingDrops[id] ?: seconds.also { pendingDrops[id] = it }
                    val progress = ((seconds - start) / 0.24).coerceIn(0.0, 1.0)
                    0.06 * (1 - progress * progress)
                }
                panDropElapsed != null -> HoloAnimator.pinDropHeight(panDropElapsed, index)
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
            val hasLanded = when {
                placed -> drop == 0.0
                panDropElapsed != null -> panDropElapsed >= HoloAnimator.pinDropLandingTime(index)
                phase == HoloPhase.APPEARING -> elapsed >= HoloAnimator.pinLandingTime(index)
                else -> phase == HoloPhase.VISIBLE
            }
            if (!pin.landed && hasLanded) {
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
        val pins = visiblePins()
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
            selectionHead.setPose(yawPose(selected.spin + checkNotNull(content).map.yaw, head - base))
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

        suspend fun layer(
            parent: Entity,
            data: PackedMesh?,
            pose: Pose = Pose.Identity,
            ownFrame: Boolean = false,
            shouldInstall: () -> Boolean = { true },
        ): MeshEntity? {
            if (data == null) return null
            yieldIfBusy(ownFrame)
            if (!shouldInstall()) return null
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

    private data class PackedRing(val layers: List<PackedMesh?>, val radius: Double)
    private data class PreparedRaised(
        val rings: List<PackedRing>,
        val pins: List<PackedPin>,
        val stats: GeometryStats,
        val millis: Double,
    )

    private data class PackedPin(val poi: Poi, val clusterMembers: List<Poi>, val basePosition: Vec3,
                                 val headPosition: Vec3, val stem: PackedMesh?, val head: PackedMesh?)
    private data class Pin(val poi: Poi, val clusterMembers: List<Poi>, val root: Entity, val stem: Entity, val head: Entity,
                           val target: HoloPinTarget, val basePosition: Vec3,
                           val headPosition: Vec3, var landed: Boolean, var drop: Double = 0.0,
                           var spin: Double = 0.0, var headOffset: Vec3 = Vec3.ZERO, var alpha: Float = 1f)
    private data class MapRoot(val view: HoloViewState, val root: Entity,
                               var offset: Vec3 = Vec3.ZERO, var yaw: Double = 0.0)
    private data class FlatContent(val map: MapRoot, val features: MapFeatures, val stats: FlatGeometryStats,
                                   val buildMillis: Double)
    private data class Ring(val node: Entity, val radius: Double, var scale: Float = 0f,
                            var insideTable: Boolean = true, var enabled: Boolean = false)
    private data class Content(val map: MapRoot, val rings: List<Ring>, val pinRoot: Entity, val pins: List<Pin>)
    private data class ActivePan(val timing: HoloPanTiming, val transition: HoloPanTransition)
    private data class LandingRipple(val entity: Entity, var start: Double? = null)

    private companion object {
        const val PIN_RIPPLE_COUNT = 12
    }
}
