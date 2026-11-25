package io.github.yamichi77.aura3dmaps.diorama.scene

import androidx.compose.runtime.withFrameNanos
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.diorama.geometry.BaseMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaGeometryBuilder
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.geometry.GeometryStats
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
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

internal class HoloTableScene(
    private val session: Session,
    headPoses: StateFlow<HeadPose?>,
    private val useVertexColors: Boolean,
) {
    private val tableRoot = group("tableRoot", session.scene.activitySpace).apply { setEnabled(false) }
    private val placement = TablePlacement(session, tableRoot, headPoses)
    private val materials = MeshLayerEntity.Materials(session)
    private val base = group("base", tableRoot)
    private val northGroup = group("northGroup", tableRoot)
    private val details = group("ticks and projection", base)
    private val currentLocation = group("currentLocation", tableRoot).apply { setEnabled(false) }
    private val ripples = group("ripples", tableRoot)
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
        baseMaxLayerMillis = uploads.maxMillis
        baseReady = true
        refreshLocation()
        refreshVisibility()
    }

    suspend fun recenter() {
        readyToPlace = false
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
        val projection = content?.projection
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

    suspend fun prepareView(view: HoloViewState) {
        val oldView = content?.view ?: return
        if (oldView.radiusMeters == view.radiusMeters || phase == HoloPhase.HIDDEN ||
            phase == HoloPhase.DISAPPEARING || phase == HoloPhase.ZOOM_WAIT) return
        if (phase != HoloPhase.ZOOM_OUT) setPhase(HoloPhase.ZOOM_OUT)
        while (phase == HoloPhase.ZOOM_OUT) withFrameNanos { }
    }

    suspend fun replaceContent(view: HoloViewState, features: MapFeatures, pois: List<Poi>): HoloBuildStats {
        val built = withContext(Dispatchers.Default) {
            val start = System.nanoTime()
            val geometry = DioramaGeometryBuilder.build(features, pois, view.geometryView())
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
                PackedPin(it.base, it.head, it.stemMesh.pack(useVertexColors), it.headMesh.pack(useVertexColors))
            }
            Prepared(rings, layers, grid, pins, geometry.stats, (System.nanoTime() - start) / 1_000_000.0)
        }
        // Assemble off-screen and switch parents in the same main-thread turn.
        val root = group("contentRoot", tableRoot).apply { setEnabled(false) }
        val uploads = Uploads()
        var committed = false
        try {
            val rings = built.rings.mapIndexed { index, layers ->
                group("buildings $index", root).also { ring -> layers.forEach { uploads.layer(ring, it) } }
            }
            val map = group("roads, rails, water and parks", root)
            built.layers.forEach { uploads.layer(map, it) }
            val grid = uploads.layer(root, built.grid)
            val pins = built.pins.mapIndexed { index, pin ->
                val node = group("pin $index", root)
                uploads.layer(node, pin.stem)
                val head = checkNotNull(uploads.layer(node, pin.head, Pose(pin.headPosition.toVector3())))
                Pin(node, head, pin.basePosition, pin.headPosition, landed = phase != HoloPhase.APPEARING)
            }
            val old = content
            content = Content(view, DioramaProjection(view.geometryView()), root, rings, map, grid, pins)
            committed = true
            northGroup.setPose(yawPose(view.rotationDegrees))
            refreshLocation()
            if (phase == HoloPhase.ZOOM_WAIT) setPhase(HoloPhase.ZOOM_IN)
            appliedPhase = null
            lastPinFrame = 0
            renderFrame(System.nanoTime())
            root.setEnabled(true)
            old?.root?.dispose()
            return HoloBuildStats(built.millis, uploads.totalMillis, maxOf(baseMaxLayerMillis, uploads.maxMillis),
                built.stats, baseTriangles)
        } finally {
            if (!committed) root.dispose()
        }
    }

    suspend fun animate() {
        while (true) withFrameNanos { renderFrame(System.nanoTime()) }
    }

    private fun refreshVisibility() {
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
        val seconds = (now - clockStart) / 1_000_000_000.0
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
            val drop = if (phase == HoloPhase.APPEARING) HoloAnimator.pinFallHeight(elapsed, index) else 0.0
            if (phase == HoloPhase.APPEARING) pin.root.setPose(Pose(Vector3(0f, drop.toFloat(), 0f)))
            val bob = if (drop > 0.0) 0.0 else HoloAnimator.pinBob(seconds, index)
            pin.head.setPose(yawPose(HoloAnimator.spin(seconds, 6.0) + index * 23,
                pin.headPosition + Vec3(0.0, bob, 0.0)))
            if (!pin.landed && (phase == HoloPhase.VISIBLE ||
                    phase == HoloPhase.APPEARING && elapsed >= HoloAnimator.pinLandingTime(index))) {
                pin.landed = true
                val ripple = pinRipples[nextRipple]
                nextRipple = (nextRipple + 1) % pinRipples.size
                ripple.start = seconds
                ripple.entity.setPose(Pose((pin.basePosition + Vec3(0.0, 0.001, 0.0)).toVector3()))
                ripple.entity.setEnabled(true)
            }
        }
    }

    private fun group(name: String, parent: Entity) = Entity.create(session, name, parent = parent)

    fun dispose() = placement.dispose()

    private inner class Uploads {
        private var frameStart = System.nanoTime()
        private var total = 0L
        private var max = 0L
        val totalMillis get() = total / 1_000_000.0
        val maxMillis get() = max / 1_000_000.0

        suspend fun layer(parent: Entity, data: PackedMesh?, pose: Pose = Pose.Identity): Entity? {
            if (data == null) return null
            if (System.nanoTime() - frameStart >= 5_000_000L) {
                withFrameNanos { frameStart = System.nanoTime() }
            }
            val layer = MeshLayerEntity(session, parent, materials)
            val duration = layer.replace(data, pose)
            total += duration
            max = maxOf(max, duration)
            return layer.entity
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

    private data class PackedPin(val basePosition: Vec3, val headPosition: Vec3, val stem: PackedMesh?, val head: PackedMesh?)
    private data class Pin(val root: Entity, val head: Entity, val basePosition: Vec3, val headPosition: Vec3,
                           var landed: Boolean = false)
    private data class Content(val view: HoloViewState, val projection: DioramaProjection, val root: Entity,
                               val rings: List<Entity>, val map: Entity, val grid: Entity?, val pins: List<Pin>)
    private data class LandingRipple(val entity: Entity, var start: Double? = null)

    private companion object {
        const val PIN_RIPPLE_COUNT = 12
    }
}
