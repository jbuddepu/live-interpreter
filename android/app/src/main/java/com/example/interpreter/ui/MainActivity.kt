package com.example.interpreter.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.interpreter.BuildConfig
import com.example.interpreter.audio.AudioLogger
import com.example.interpreter.audio.AudioLoopbackService
import com.example.interpreter.audio.AudioLoopbackState
import com.example.interpreter.translation.TranslationSettings
import com.example.interpreter.translation.VoiceGender
import com.example.interpreter.translation.VoicePreviewPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class MainActivity : ComponentActivity() {

    private var boundService by mutableStateOf<AudioLoopbackService?>(null)
    private var isBound = false
    private var missingPermissions by mutableStateOf<List<String>>(emptyList())
    private var currentSettings by mutableStateOf(TranslationSettings())
    private var availableWavFiles by mutableStateOf<List<String>>(emptyList())
    private var requestedScreen by mutableStateOf<String?>(null)

    private val fallbackState = MutableStateFlow(AudioLoopbackState())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updatePermissionState()
        if (hasCoreAudioPermissions()) {
            bindLoopbackService()
        }
    }

    private val importWavLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            copyWavToFilesDir(uri)
            refreshWavFiles()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AudioLoopbackService.LocalBinder ?: return
            boundService = binder.getService()
            isBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundService = null
            isBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentSettings = TranslationSettings.load(this)
        updatePermissionState()
        refreshWavFiles()
        bindLoopbackService()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val serviceState by (boundService?.state ?: fallbackState).collectAsStateWithLifecycle()
                val logs by AudioLogger.lines.collectAsStateWithLifecycle()

                MainScreen(
                    hasRequiredPermissions = hasCoreAudioPermissions(),
                    missingPermissions = missingPermissions,
                    onRequestPermissions = { requestMissingPermissions() },
                    state = serviceState,
                    logLines = logs,
                    currentSettings = currentSettings,
                    availableWavFiles = availableWavFiles,
                    onCompleteOnboarding = {
                        val updated = currentSettings.copy(onboardingCompleted = true)
                        TranslationSettings.save(this, updated)
                        currentSettings = updated
                    },
                    onSaveSettings = { updated ->
                        TranslationSettings.save(this, updated)
                        currentSettings = updated
                        boundService?.updateSettingsLive(updated)
                    },
                    onPreviewVoice = { voice, speed -> previewVoiceSample(voice, speed) },
                    onStart = { startLoopbackService(null, 1) },
                    onStop = { stopLoopbackService() },
                    onSpeakPressed = { boundService?.onSpeakPressed() },
                    onSpeakReleased = { boundService?.onSpeakReleased() },
                    onRefreshDevices = {
                        boundService?.refreshDevicesNow()
                        refreshWavFiles()
                    },
                    onClearStats = { boundService?.clearLatencyStats() },
                    onOpenBatterySettings = { openBatteryOptimizationSettings() },
                    onImportWav = {
                        if (BuildConfig.DEBUG) {
                            importWavLauncher.launch(arrayOf("audio/*", "*/*"))
                        }
                    },
                    onStartFileTest = { fileName, loops ->
                        if (BuildConfig.DEBUG) {
                            startLoopbackService(fileName, loops)
                        }
                    },
                    requestedScreen = requestedScreen,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!BuildConfig.DEBUG) return
        intent.getStringExtra("open_screen")?.let { requestedScreen = it }
        if (intent.getBooleanExtra("test_stop", false)) {
            stopLoopbackService()
            return
        }
        val wav = intent.getStringExtra("test_wav")
        if (!wav.isNullOrBlank() || intent.getBooleanExtra("test_start", false)) {
            val loops = intent.getIntExtra("test_loops", 1)
            val sil = intent.getIntExtra("test_silence_ms", -1)
            val simple = if (intent.hasExtra("test_simple_en")) intent.getBooleanExtra("test_simple_en", false) else null
            val handsFree = if (intent.hasExtra("test_hands_free")) intent.getBooleanExtra("test_hands_free", false) else null
            startLoopbackService(wav, loops, sil, simple, handsFree)
        }
    }

    override fun onStart() {
        super.onStart()
        updatePermissionState()
        refreshWavFiles()
        if (!isBound) {
            bindLoopbackService()
        }
    }

    override fun onDestroy() {
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onDestroy()
    }

    private fun previewVoiceSample(voice: VoiceGender, speed: Float) {
        VoicePreviewPlayer.preview(
            context = this,
            baseUrl = currentSettings.backendBaseUrl,
            voice = voice,
            speed = speed,
            onError = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun openBatteryOptimizationSettings() {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun refreshWavFiles() {
        if (!BuildConfig.DEBUG) {
            availableWavFiles = emptyList()
            return
        }
        availableWavFiles = filesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".wav", ignoreCase = true) }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
    }

    private fun copyWavToFilesDir(uri: Uri) {
        val fileName = resolveDisplayName(uri)
            ?.takeIf { it.endsWith(".wav", ignoreCase = true) }
            ?: "test_german.wav"
        val dest = File(filesDir, fileName)
        runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            AudioLogger.i("Imported test WAV: ${dest.name} (${dest.length()} bytes)")
        }.onFailure { err ->
            AudioLogger.e("Failed to import WAV", err)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun requiredPermissions(): List<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms
    }

    private fun updatePermissionState() {
        missingPermissions = requiredPermissions().filter { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasCoreAudioPermissions(): Boolean {
        val micOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val btOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return micOk && btOk
    }

    private fun requestMissingPermissions() {
        val toRequest = missingPermissions.toTypedArray()
        if (toRequest.isNotEmpty()) {
            permissionLauncher.launch(toRequest)
        }
    }

    private fun bindLoopbackService() {
        val intent = Intent(this, AudioLoopbackService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun startLoopbackService(
        testWavName: String?,
        loops: Int,
        overrideSilenceMs: Int = -1,
        overrideSimpleEn: Boolean? = null,
        overrideHandsFree: Boolean? = null,
    ) {
        if (!hasCoreAudioPermissions()) {
            updatePermissionState()
            return
        }
        val intent = Intent(this, AudioLoopbackService::class.java).apply {
            action = AudioLoopbackService.ACTION_START
            if (BuildConfig.DEBUG && !testWavName.isNullOrBlank()) {
                putExtra(AudioLoopbackService.EXTRA_TEST_WAV_NAME, testWavName)
                putExtra(AudioLoopbackService.EXTRA_TEST_WAV_LOOPS, loops)
            }
            if (BuildConfig.DEBUG && overrideSilenceMs > 0) {
                putExtra(AudioLoopbackService.EXTRA_TEST_SILENCE_MS, overrideSilenceMs)
            }
            if (BuildConfig.DEBUG && overrideSimpleEn != null) {
                putExtra(AudioLoopbackService.EXTRA_TEST_SIMPLE_EN, overrideSimpleEn)
            }
            if (BuildConfig.DEBUG && overrideHandsFree != null) {
                putExtra(AudioLoopbackService.EXTRA_TEST_HANDS_FREE, overrideHandsFree)
            }
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopLoopbackService() {
        val intent = Intent(this, AudioLoopbackService::class.java).apply {
            action = AudioLoopbackService.ACTION_STOP
        }
        startService(intent)
    }
}
