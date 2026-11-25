package io.github.yamichi77.aura3dmaps.data

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.AppContainer
import io.github.yamichi77.aura3dmaps.app.DataStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows

@RunWith(AndroidJUnit4::class)
class NetworkMonitorTest {
    @Test
    fun exposesOfflineStatusFromTheAppContainerWithoutADefaultNetwork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(ConnectivityManager::class.java)
        Shadows.shadowOf(manager).setActiveNetworkInfo(null)

        val container = AppContainer(context)
        assertFalse(container.networkMonitor.online.value)
        assertEquals(DataStatus.OFFLINE, container.dataStatus.value)
    }
}
