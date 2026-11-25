package io.github.yamichi77.aura3dmaps

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.runtime.Session
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.scene.ArSceneSession
import io.github.yamichi77.aura3dmaps.diagnostics.DebugLaunchOptions
import io.github.yamichi77.aura3dmaps.diagnostics.PROBE_TAG
import io.github.yamichi77.aura3dmaps.diagnostics.runMeshProbe
import io.github.yamichi77.aura3dmaps.diagnostics.runPlateDiagnosis
import io.github.yamichi77.aura3dmaps.data.pins.PinCatalog
import io.github.yamichi77.aura3dmaps.data.pins.UserPinRepository
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloAreaSource
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloSceneSession
import io.github.yamichi77.aura3dmaps.location.FakeLocationRepository
import io.github.yamichi77.aura3dmaps.ui.fallback.PhoneScreen
import io.github.yamichi77.aura3dmaps.ui.hud.SpatialHud
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val XR_FEATURE = "android.software.xr.api.spatial"
private const val HEAD_TRACKING = "android.permission.HEAD_TRACKING"
private const val SCENE_UNDERSTANDING = "android.permission.SCENE_UNDERSTANDING_COARSE"

class MainActivity : ComponentActivity() {
    private val container get() = (application as Aura3dMapsApplication).container
    private lateinit var debug: DebugLaunchOptions
    private val controller by viewModels<ModeController> {
        viewModelFactory { initializer { ModeController(container.settings, debug.startMode) } }
    }
    private val supportsXr by lazy { packageManager.hasSystemFeature(XR_FEATURE) }
    private val locationGranted = MutableStateFlow(false)
    private var headGranted by mutableStateOf(false)

    // Permission result handling follows aura-walk-info/MainActivity.kt.
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        debug = DebugLaunchOptions.from(intent)
        refreshPermissions()
        if (savedInstanceState == null) {
            val missing = buildList {
                if (!debug.demoTokyo && !locationGranted.value) {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
                if (supportsXr && !headGranted) add(HEAD_TRACKING)
                if (supportsXr && checkSelfPermission(SCENE_UNDERSTANDING) != PackageManager.PERMISSION_GRANTED) {
                    add(SCENE_UNDERSTANDING)
                }
            }
            if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
        }

        val demo = if (debug.demoTokyo) FakeLocationRepository() else null
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (demo != null) {
                    launch { controller.observeLocation(demo) }
                    while (true) {
                        demo.emit(debug.tokyoSample())
                        delay(1_000)
                    }
                } else {
                    locationGranted.collectLatest { granted ->
                        controller.observeLocation(if (granted) container.locationRepository else null)
                    }
                }
            }
        }
        setContent { AdditiveDisplayTheme { MapsScreen() } }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun refreshPermissions() {
        locationGranted.value = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        headGranted = supportsXr && checkSelfPermission(HEAD_TRACKING) == PackageManager.PERMISSION_GRANTED
    }

    @Composable
    private fun MapsScreen() {
        val state by controller.state.collectAsStateWithLifecycle()
        val owner = LocalLifecycleOwner.current
        var noticePending by remember { mutableStateOf(!container.settings.noticeShown) }
        val dismissNotice: () -> Unit = {
            if (noticePending && !controller.state.value.hiddenForSpeed) {
                container.settings.noticeShown = true
                noticePending = false
            }
        }
        val showNotice = noticePending && !state.hiddenForSpeed
        LaunchedEffect(showNotice, owner) {
            if (showNotice) {
                owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    delay(15_000)
                    dismissNotice()
                }
            }
        }

        var banner by remember { mutableStateOf<AppMode?>(null) }
        val changeMode: (AppMode) -> Unit = { mode ->
            val previous = controller.state.value
            if (mode != previous.mode) {
                controller.setMode(mode)
                banner = mode.takeIf { it == AppMode.AR && !previous.hiddenForSpeed }
            }
        }
        LaunchedEffect(banner, state.hiddenForSpeed) {
            if (banner != null) {
                if (!state.hiddenForSpeed) delay(2_000)
                banner = null
            }
        }

        // Compose for XR creates and owns the Activity Session (aura-walk-info/ui/hud/HudScene.kt).
        val session = if (supportsXr) LocalSession.current else null
        LaunchedEffect(session, headGranted, owner) {
            if (session == null || !headGranted) return@LaunchedEffect
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    val configured = container.headPoseSource.configureSpatialTracking(session)
                    if (BuildConfig.DEBUG) Log.i("Aura3d", "SPATIAL ${if (configured) "PASS" else "FAIL"}")
                    if (configured) container.headPoseSource.poses(session).collect(controller::updateHeadPose)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("Aura3d", "SPATIAL FAIL: ${error.javaClass.simpleName}")
                } finally {
                    controller.updateHeadPose(null)
                }
            }
        }

        if (session != null && LocalSpatialCapabilities.current.isSpatialUiEnabled) {
            val ar = remember(session) {
                ArSession(session, controller, container, debug, !assets.list(DemoDataset.TOKYO_DIRECTORY).isNullOrEmpty())
            }
            LaunchedEffect(session, owner) {
                owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { runSpatialScene(session, ar) }
            }
            if (debug.mode != "platetest" || state.hiddenForSpeed || showNotice) {
                SpatialHud(session, state, showNotice, banner, dismissNotice, changeMode, ar, controller::cycleFloorOffset)
            }
        } else {
            PhoneScreen(state, showNotice, dismissNotice)
        }
    }

    private suspend fun runSpatialScene(session: Session, ar: ArSession) {
        try {
            if (debug.mode in setOf("meshprobe", "holotest", "platetest")) {
                controller.state.map { it.hiddenForSpeed }.distinctUntilChanged().collectLatest { fast ->
                    if (fast) {
                        Log.i(PROBE_TAG, "${debug.mode} aborted=FAST")
                    } else if (debug.mode == "meshprobe") {
                        runMeshProbe(session, controller.headPose, debug.useVertexColors)
                    } else if (debug.mode == "platetest") {
                        runPlateDiagnosis(session, window.decorView, controller.headPose)
                    } else {
                        runHoloSession(session)
                    }
                }
            } else coroutineScope {
                val scene = ArSceneSession(session, window.decorView, controller, ar)
                launch { scene.run() }
                runHoloSession(session, scene, ar)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("Aura3d", "spatial scene FAIL: ${error.javaClass.simpleName}", error)
        }
    }

    private suspend fun runHoloSession(
        session: Session, arScene: ArSceneSession? = null, ar: ArSession? = null,
    ) = coroutineScope {
        // holotest exercises the same repository API without touching the user's pins.
        val testDir = if (debug.mode == "holotest") createTempDirectory(cacheDir.toPath(), "holotest-").toFile() else null
        try {
            val userPins = testDir?.let(::UserPinRepository) ?: container.userPinRepository
            val catalog = if (testDir == null) container.pinCatalog
                else PinCatalog(userPins, MutableStateFlow(emptyList()), this)
            HoloSceneSession(
                session, window.decorView, debug, controller, HoloAreaSource(container.mapAreaRepository) {
                    !assets.list(DemoDataset.TOKYO_DIRECTORY).isNullOrEmpty()
                }, userPins, catalog, container.pinDetailsRepository,
                cachedPosition = {
                    if (locationGranted.value) container.locationRepository.lastKnownPosition() else null
                },
                onTableMode = { mode, heads, begin ->
                    if (arScene != null) arScene.modeChanged(mode, heads, begin) else begin()
                },
                onPinPlaced = { holo, id, point ->
                    if (ar != null && arScene != null && !ar.fast) {
                        holo.realSpaceNorthMissing.value = !ar.hud.value.hasNorth
                        if (ar.hud.value.hasNorth) arScene.placed(id, point)
                    }
                },
            ).run()
        } finally {
            if (testDir != null) {
                coroutineContext.cancelChildren()
                testDir.deleteRecursively()
            }
        }
    }
}
