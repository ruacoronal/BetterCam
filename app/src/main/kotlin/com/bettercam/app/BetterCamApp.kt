package com.bettercam.app

import android.app.Application
import android.content.Context
import com.bettercam.app.data.Languages
import com.bettercam.app.data.LookStore
import com.bettercam.app.data.SettingsStore
import com.bettercam.app.media.MediaItem
import com.bettercam.app.media.MediaRepository
import com.bettercam.app.photo.PhotoPipeline
import com.bettercam.app.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** Holds the few objects that outlive a screen. */
class BetterCamApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings by lazy { SettingsStore(this) }
    val looks by lazy { LookStore(this) }
    val media by lazy { MediaRepository(this) }
    val pipeline by lazy { PhotoPipeline(this, media, looks, scope) }

    val updater by lazy { Updater(this, scope) }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Languages.wrap(base))

    private val refresh = MutableStateFlow(0)

    /** Everything BetterCam has saved, newest first. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val library: StateFlow<List<MediaItem>> by lazy {
        refresh.flatMapLatest { media.observe() }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())
    }

    /** Needed once after the storage permission arrives on Android 9 and older. */
    fun reloadLibrary() { refresh.value++ }
}

val Context.app: BetterCamApp get() = applicationContext as BetterCamApp
