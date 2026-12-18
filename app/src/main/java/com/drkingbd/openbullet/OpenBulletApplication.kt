package com.drkingbd.openbullet

import android.app.Application
import androidx.work.Configuration
import com.drkingbd.openbullet.di.AppContainer
import com.drkingbd.openbullet.di.DefaultAppContainer
import com.drkingbd.openbullet.worker.BackgroundKeepAliveHelper

class OpenBulletApplication : Application(), Configuration.Provider {

    val container: AppContainer by lazy {
        DefaultAppContainer(this)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(container.workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        BackgroundKeepAliveHelper.ensureChannel(this)
    }
}
