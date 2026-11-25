package io.github.yamichi77.aura3dmaps

import android.app.Application

class Aura3dMapsApplication : Application() {
    internal val container by lazy { AppContainer(this) }
}
