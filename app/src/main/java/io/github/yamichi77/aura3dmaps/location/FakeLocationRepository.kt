// Ported from aura-walk-info/diagnostics/replay/FakeLocationRepository.kt.
package io.github.yamichi77.aura3dmaps.location

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal class FakeLocationRepository : LocationRepository {
    private val samples = MutableSharedFlow<LocationSample>(replay = 1)
    override val locations = samples.asSharedFlow()

    suspend fun emit(sample: LocationSample) {
        samples.emit(sample)
    }
}
