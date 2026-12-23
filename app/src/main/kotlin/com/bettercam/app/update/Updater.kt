package com.bettercam.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import com.bettercam.app.BuildConfig
import com.bettercam.app.app
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data class Available(val release: Release, val apk: Asset) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val problem: UpdateProblem, val retry: Available? = null) : UpdateState
}

enum class UpdateProblem { OFFLINE, BAD_FILE, INSTALL }

/**
 * Updates from the project's GitHub releases. Nothing is downloaded before a tap, and Android asks once more before it
 * installs. A file is only offered to Android when its checksum, package name, version and signing key all fit.
 */
class Updater(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val folder get() = File(context.cacheDir, "update")

    val canInstall get() = context.packageManager.canRequestPackageInstalls()

    /** At most once a day, or on every start while a known update is waiting. */
    fun autoCheck() {
        if (!AVAILABLE || _state.value != UpdateState.Idle) return
        val waiting = Release.isNewer(prefs.getString(FOUND, "").orEmpty(), BuildConfig.VERSION_NAME)
        val age = System.currentTimeMillis() - prefs.getLong(CHECKED, 0)
        if (waiting || age !in 0 until DAY_MS) check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        val now = _state.value
        if (!AVAILABLE || now is UpdateState.Checking || now is UpdateState.Downloading || now is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        scope.launch {
            _state.value = try {
                val release = withContext(Dispatchers.IO) { folder.deleteRecursively(); latest() }
                prefs.edit { putLong(CHECKED, System.currentTimeMillis()); putString(FOUND, release?.version) }
                val apk = release?.apkFor(Build.SUPPORTED_ABIS.toList())
                if (release != null && apk != null && Release.isNewer(release.version, BuildConfig.VERSION_NAME)) UpdateState.Available(release, apk)
                else UpdateState.Latest
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Looking for updates failed", e)
                if (quiet) UpdateState.Idle else UpdateState.Failed(UpdateProblem.OFFLINE)
            }
        }
    }

    fun install(update: UpdateState.Available) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        _state.value = UpdateState.Downloading(update.release, 0f)
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { download(update) }
                _state.value = UpdateState.Installing(update.release)
                withContext(Dispatchers.IO) { hand(file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.e(TAG, "The update was refused", e)
                _state.value = UpdateState.Failed(UpdateProblem.BAD_FILE, update)
            } catch (e: Exception) {
                Log.w(TAG, "Updating failed", e)
                _state.value = UpdateState.Failed(if (_state.value is UpdateState.Installing) UpdateProblem.INSTALL else UpdateProblem.OFFLINE, update)
            }
        }
    }

    /** Android's answer. After a success the app has already been replaced, so only the other ones arrive here. */
    internal fun onInstallResult(status: Int, message: String?) {
        scope.launch(Dispatchers.IO) { folder.deleteRecursively() }
        if (status == PackageInstaller.STATUS_SUCCESS) { _state.value = UpdateState.Latest; return }
        Log.w(TAG, "Install ended with $status: $message")
        _state.value = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) UpdateState.Idle else UpdateState.Failed(UpdateProblem.INSTALL)
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) check(quiet = true)
    }

    // ---- network ----

    private fun open(address: String): HttpURLConnection {
        // Debug builds may talk to a test server on the same machine.
        if (!address.startsWith("https://") && !BuildConfig.DEBUG) throw SecurityException("Not an https address")
        return (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "BetterCam")
        }
    }

    /** Null when the project has no release yet. */
    private fun latest(): Release? {
        val c = open("${BuildConfig.UPDATE_API}/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
        try {
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            return Release.parse(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private suspend fun download(update: UpdateState.Available): File = withContext(Dispatchers.IO) {
        folder.deleteRecursively()
        folder.mkdirs()
        val file = File(folder, "update.apk")
        val apk = update.apk
        if (apk.size !in 1..MAX_BYTES) throw SecurityException("Unlikely size ${apk.size}")
        val hash = MessageDigest.getInstance("SHA-256")
        val c = open(apk.url)
        try {
            if (c.responseCode != 200) throw IOException("The download answered ${c.responseCode}")
            var done = 0L
            var shown = 0f
            c.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > apk.size) throw SecurityException("The file is larger than announced")
                        hash.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        val progress = done.toFloat() / apk.size
                        if (progress - shown >= 0.01f) { shown = progress; _state.value = UpdateState.Downloading(update.release, progress) }
                    }
                }
            }
            if (done != apk.size) throw IOException("The download stopped at $done of ${apk.size}")
        } finally {
            c.disconnect()
        }
        try {
            val sum = hash.digest().joinToString("") { "%02x".format(it) }
            if (apk.digest != null && !apk.digest.equals("sha256:$sum", ignoreCase = true)) throw SecurityException("Wrong checksum")
            verify(file)
        } catch (e: SecurityException) {
            file.delete()
            throw e
        }
        file
    }

    // ---- package ----

    /** Android refuses a foreign key as well; checking first gives a clear message instead of a failed install. */
    private fun verify(file: File) {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val fresh = pm.getPackageArchiveInfo(file.path, flags) ?: throw SecurityException("Not an APK")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (fresh.packageName != context.packageName) throw SecurityException("A different app: ${fresh.packageName}")
        if (PackageInfoCompat.getLongVersionCode(fresh) <= PackageInfoCompat.getLongVersionCode(installed)) throw SecurityException("Not a newer version")
        val keys = signers(fresh, history = true)
        // Some versions of Android cannot read the key of a file; they still check it while installing.
        if (keys.isNotEmpty() && !keys.containsAll(signers(installed, history = false))) throw SecurityException("Signed with another key")
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo, history: Boolean): Set<Signature> {
        if (Build.VERSION.SDK_INT < 28) return info.signatures.orEmpty().toSet()
        val signing = info.signingInfo ?: return emptySet()
        // A renewed key carries the proof of its predecessors along.
        return (if (history && !signing.hasMultipleSigners()) signing.signingCertificateHistory else signing.apkContentsSigners).orEmpty().toSet()
    }

    private fun hand(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                session.openWrite("BetterCam.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val answer = Intent(context, InstallReceiver::class.java).setPackage(context.packageName)
                // Android fills in the result, so this one has to be mutable. It names our own receiver, nobody else gets it.
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, answer, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
        }
    }

    companion object {
        /** False in builds without an update source; those do not even hold the internet permission. */
        const val AVAILABLE = BuildConfig.UPDATE_REPO != ""
        private const val TAG = "Updater"
        private const val CHECKED = "checked"
        private const val FOUND = "found"
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val MAX_BYTES = 400L * 1024 * 1024
    }
}

/** Not exported: only Android's installer, through our own PendingIntent, reaches it. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            context.app.updater.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
