package com.bettercam.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.app.ActivityCompat
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.data.CameraMode
import com.bettercam.app.data.Languages
import com.bettercam.app.data.VolumeKey
import com.bettercam.app.ui.Welcome
import com.bettercam.app.ui.camera.CameraScreen
import com.bettercam.app.ui.editor.EditorScreen
import com.bettercam.app.ui.editor.VideoEditorScreen
import com.bettercam.app.ui.gallery.GalleryScreen
import com.bettercam.app.ui.kit.Haptics
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.settings.SettingsScreen

sealed interface Screen {
    data object Gallery : Screen
    data object Settings : Screen
    data class Edit(val uri: Uri) : Screen
    data class EditVideo(val uri: Uri) : Screen
}

/** What lies on top of the camera, which is always at the bottom. */
class Navigator(application: Application) : AndroidViewModel(application), ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    val stack = mutableStateListOf<Screen>()

    /** The copy an editor has just saved; the gallery opens it. */
    var saved by mutableStateOf<Uri?>(null)

    /** Editors hold whole pictures in memory, so their models go when the editor closes. */
    override val viewModelStore = ViewModelStore()
    override val defaultViewModelProviderFactory = ViewModelProvider.AndroidViewModelFactory.getInstance(application)

    fun open(screen: Screen) { if (stack.lastOrNull() != screen) stack += screen }

    fun back() { stack.removeLastOrNull() }

    fun home() = stack.clear()

    /** Called once a screen has faded out. A mere restart of the activity keeps the edit. */
    fun release(screen: Screen) { if (screen !in stack) viewModelStore.clear() }

    override fun onCleared() = viewModelStore.clear()
}

class MainActivity : ComponentActivity() {
    private val camera: CameraViewModel by viewModels()
    private val navigator: Navigator by viewModels()
    private var allowed by mutableStateOf(false)
    private var blocked by mutableStateOf(false)
    private var cameraShown = false

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        camera.update { it.copy(introSeen = true) }
        checkPermissions()
        // No dialog can appear any more once this is false right after a refusal.
        blocked = !allowed && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)
        if (allowed) app.reloadLibrary()
    }

    private val askMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) {
            camera.update { it.copy(microphone = false) }
            Toast.makeText(this, R.string.mic_denied, Toast.LENGTH_LONG).show()
        }
    }

    /** Shared storage needs a permission only up to Android 9. */
    private val needed = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun checkPermissions() {
        allowed = needed.all(::has)
        if (allowed) blocked = false
        camera.onPermission(allowed)
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Languages.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        // Not before the welcome page has said what the app does.
        if (app.settings.value.run { introSeen && autoUpdate }) app.updater.autoCheck()
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // The person may just have come back from the system settings.
        checkPermissions()
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA -> start { it.copy(mode = CameraMode.PHOTO) }
            MediaStore.INTENT_ACTION_VIDEO_CAMERA, "com.bettercam.app.VIDEO" -> start { it.copy(mode = CameraMode.VIDEO) }
            "com.bettercam.app.SELFIE" -> start { it.copy(mode = CameraMode.PHOTO, front = true) }
            "com.bettercam.app.PRO" -> start { it.copy(mode = CameraMode.PRO, front = false) }
            Intent.ACTION_EDIT -> edit(intent.data)
            Intent.ACTION_SEND -> edit(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
    }

    private fun start(change: (com.bettercam.app.data.AppSettings) -> com.bettercam.app.data.AppSettings) {
        navigator.home()
        camera.update(change)
    }

    private fun edit(uri: Uri?) {
        // A file path from another app could point into our own private folder.
        if (uri == null || uri.scheme != "content") return
        navigator.home()
        navigator.open(Screen.Edit(uri))
    }

    @Composable
    private fun Root() {
        val settings by camera.settings.collectAsStateWithLifecycle()
        val recording by camera.engine.recordingState.collectAsStateWithLifecycle()
        val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val view = LocalView.current
        val haptics = remember(view) { Haptics(view) { camera.settings.value.haptics } }
        val top = navigator.stack.lastOrNull()
        val visible = top == null && allowed && life.isAtLeast(Lifecycle.State.STARTED)

        LaunchedEffect(visible) { cameraShown = visible; camera.onVisible(visible) }
        LaunchedEffect(top == null) {
            // The camera never turns on a phone: its icons do. Pictures and editors may.
            requestedOrientation = if (top == null && resources.configuration.smallestScreenWidthDp < 600) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        LaunchedEffect(recording != null) {
            if (recording != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        LaunchedEffect(settings.mode, settings.microphone, visible) {
            if (visible && settings.mode == CameraMode.VIDEO && settings.microphone && !has(Manifest.permission.RECORD_AUDIO)) askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }

        val places = rememberSaveableStateHolder()
        val inGallery = Screen.Gallery in navigator.stack
        LaunchedEffect(inGallery) { if (!inGallery) places.removeState("gallery") }

        CompositionLocalProvider(LocalHaptics provides haptics) {
            Box(Modifier.fillMaxSize()) {
                if (allowed) Box(if (top == null) Modifier else Modifier.clearAndSetSemantics {}) { // A covered viewfinder must not be read out.
                    CameraScreen(camera, visible, ::openPhoneGallery, { navigator.open(Screen.Gallery) }, { navigator.open(Screen.Settings) })
                }
                else if (top == null) Welcome(blocked) {
                    if (blocked) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
                    else askCamera.launch(needed.toTypedArray())
                }
                AnimatedContent(top, transitionSpec = {
                    // Pages rise from the camera and sink back into it; the settings come from the side.
                    val side = targetState == Screen.Settings || initialState == Screen.Settings
                    val glide = spring<androidx.compose.ui.unit.IntOffset>(0.92f, 380f)
                    if (side) (slideInHorizontally(glide) { if (targetState == null) 0 else it } + fadeIn(tween(160))) togetherWith (slideOutHorizontally(glide) { if (targetState == null) it else 0 } + fadeOut(tween(260)))
                    else (fadeIn(tween(200)) + scaleIn(spring(0.86f, 380f), 0.92f)) togetherWith (fadeOut(tween(180)) + scaleOut(tween(220), 0.94f))
                }, label = "screen") { screen ->
                    when (screen) {
                        null -> Unit
                        // Keeps the place in the gallery while an editor covers it.
                        Screen.Gallery -> places.SaveableStateProvider("gallery") { GalleryScreen(navigator.saved, { navigator.saved = null }, navigator::back, { navigator.open(Screen.Edit(it)) }, { navigator.open(Screen.EditVideo(it)) }) }
                        Screen.Settings -> SettingsScreen(camera, { navigator.open(Screen.Gallery) }, navigator::back)
                        is Screen.Edit -> Editing(screen) { EditorScreen(screen.uri, ::closeEditor) }
                        is Screen.EditVideo -> Editing(screen) { VideoEditorScreen(screen.uri, ::closeEditor) }
                    }
                }
            }
        }
    }

    @Composable
    private fun Editing(screen: Screen, content: @Composable () -> Unit) {
        DisposableEffect(screen) { onDispose { navigator.release(screen) } }
        CompositionLocalProvider(LocalViewModelStoreOwner provides navigator, content = content)
    }

    /** The newest picture in whatever gallery the phone uses; our own is only the last resort. */
    private fun openPhoneGallery() {
        val newest = app.library.value.firstOrNull()
        val gallery = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val preferred = gallery.resolveActivity(packageManager)?.packageName?.takeIf { it != "android" }
        val view = newest?.let { Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val ways = buildList {
            if (view != null) {
                // REVIEW is what camera apps send: the gallery then lets you swipe on through the camera roll.
                if (preferred != null) add(Intent(view).setAction("com.android.camera.action.REVIEW").setPackage(preferred))
                if (preferred != null) add(Intent(view).setPackage(preferred))
                add(view)
            }
            add(gallery)
        }
        if (ways.none { runCatching { startActivity(it) }.isSuccess }) navigator.open(Screen.Gallery)
    }

    /** Opened from another app, closing the editor leads back there. */
    private fun closeEditor(saved: Uri?) {
        val alone = navigator.stack.size == 1
        navigator.back()
        navigator.saved = saved.takeUnless { alone }
        if (alone) finish()
    }

    // ---- hardware keys ----

    private var held = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!cameraShown) return super.onKeyDown(keyCode, event)
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        val use = camera.settings.value.volumeKey
        if (volume && use == VolumeKey.ZOOM) {
            camera.setZoom(camera.engine.zoom.value * if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1.06f else 1 / 1.06f)
            return true
        }
        if (isShutter(keyCode)) {
            // Held down, the key repeats: that is a burst.
            if (event.repeatCount == 1) { held = true; camera.startBurst() }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (volume && cameraShown && camera.settings.value.volumeKey == VolumeKey.ZOOM) return true
        if (!cameraShown || !isShutter(keyCode)) return super.onKeyUp(keyCode, event)
        if (held) camera.endBurst() else camera.shutter()
        held = false
        return true
    }

    private fun isShutter(keyCode: Int) = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> camera.settings.value.volumeKey == VolumeKey.SHUTTER
        KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_HEADSETHOOK -> true
        else -> false
    }
}
