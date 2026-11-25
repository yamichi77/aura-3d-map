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
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.diagnostics.DebugLaunchOptions
import io.github.yamichi77.aura3dmaps.location.FakeLocationRepository
import io.github.yamichi77.aura3dmaps.ui.fallback.PhoneScreen
import io.github.yamichi77.aura3dmaps.ui.hud.SpatialHud
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val XR_FEATURE = "android.software.xr.api.spatial"
private const val HEAD_TRACKING = "android.permission.HEAD_TRACKING"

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
                banner = mode.takeUnless { previous.hiddenForSpeed }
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
        var configured by remember(session, headGranted) { mutableStateOf(false) }
        LaunchedEffect(session, headGranted, owner) {
            if (session == null || !headGranted) return@LaunchedEffect
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    configured = container.headPoseSource.configureSpatialTracking(session)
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

        if (session != null && configured && LocalSpatialCapabilities.current.isSpatialUiEnabled) {
            SpatialHud(session, state, showNotice, banner, dismissNotice, changeMode)
        } else {
            PhoneScreen(state, showNotice, dismissNotice)
        }
    }
}
