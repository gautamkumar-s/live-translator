package com.livetranslator.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.livetranslator.app.audio.AudioCaptureService
import com.livetranslator.app.data.TranslatorStateHolder
import com.livetranslator.app.ui.MainViewModel
import com.livetranslator.app.ui.screens.HomeScreen
import com.livetranslator.app.ui.screens.SettingsScreen
import com.livetranslator.app.ui.theme.LiveTranslatorTheme

/**
 * Main entry point of LiveTranslator.
 *
 * Manages:
 * - Runtime RECORD_AUDIO & POST_NOTIFICATIONS permissions
 * - Overlay ("Display over other apps") explanation dialog & system settings intent
 * - Fresh single-use MediaProjection permission requests (never reusing expired sessions)
 * - Navigation between HomeScreen and SettingsScreen
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var showOverlayRationaleDialog by mutableStateOf(false)
    private var pendingStartAfterPermissions = false

    private val recordAudioLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissionFlags()
        if (granted) {
            if (pendingStartAfterPermissions) {
                continueStartTranslationFlow()
            }
        } else {
            pendingStartAfterPermissions = false
            TranslatorStateHolder.setError(
                "Audio capture permission (RECORD_AUDIO) is required by Android to read media playback audio."
            )
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshPermissionFlags()
        if (pendingStartAfterPermissions) {
            continueStartTranslationFlow()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        pendingStartAfterPermissions = false
        val projectionData = result.data
        if (result.resultCode == Activity.RESULT_OK && projectionData != null) {
            // Pass the fresh, single-use MediaProjection consent Intent straight to AudioCaptureService
            val startIntent = AudioCaptureService.createStartIntent(
                context = this,
                resultCode = result.resultCode,
                projectionData = projectionData
            )
            ContextCompat.startForegroundService(this, startIntent)
        } else {
            TranslatorStateHolder.setError(
                "Screen/audio capture permission was cancelled. LiveTranslator did not start."
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermissionFlags()

        setContent {
            LiveTranslatorTheme {
                val uiState by viewModel.uiState.collectAsState()
                val backendCheckState by viewModel.backendCheckState.collectAsState()
                val navController = rememberNavController()

                NavHost(navController = navController, startDestination = "home") {
                    composable("home") {
                        HomeScreen(
                            uiState = uiState,
                            onStartClicked = { beginStartTranslationFlow() },
                            onStopClicked = { stopTranslationSession() },
                            onSourceLanguageSelected = viewModel::selectSourceLanguage,
                            onTargetLanguageSelected = viewModel::selectTargetLanguage,
                            onOpenSettings = { navController.navigate("settings") },
                            onRequestOverlayPermission = { showOverlayRationaleDialog = true },
                            onDismissError = viewModel::dismissError,
                            onClearHistory = viewModel::clearHistory
                        )
                    }

                    composable("settings") {
                        SettingsScreen(
                            uiState = uiState,
                            backendCheckState = backendCheckState,
                            onNavigateBack = { navController.popBackStack() },
                            onFontSizeChanged = viewModel::updateFontSize,
                            onOpacityChanged = viewModel::updateBackgroundOpacity,
                            onTextColorChanged = viewModel::updateTextColor,
                            onBackendUrlSaved = viewModel::updateBackendUrl,
                            onTestBackendConnection = viewModel::testBackendConnection,
                            onOpenOverlaySettings = { openOverlayPermissionSettings() }
                        )
                    }
                }

                if (showOverlayRationaleDialog) {
                    AlertDialog(
                        onDismissRequest = { showOverlayRationaleDialog = false },
                        title = { Text("Allow Floating Subtitles") },
                        text = {
                            Text(
                                "LiveTranslator needs Android's 'Display over other apps' permission " +
                                    "so translated subtitles can float cleanly above YouTube, Reels, " +
                                    "and other video apps while you watch."
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showOverlayRationaleDialog = false
                                    openOverlayPermissionSettings()
                                }
                            ) {
                                Text("Open Settings")
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { showOverlayRationaleDialog = false }
                            ) {
                                Text("Not Now")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionFlags()
    }

    private fun beginStartTranslationFlow() {
        TranslatorStateHolder.setError(null)
        pendingStartAfterPermissions = true
        continueStartTranslationFlow()
    }

    private fun continueStartTranslationFlow() {
        // 1. Android 13+ notification permission so the persistent Stop notification is visible
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        // 2. Runtime RECORD_AUDIO permission required by AudioRecord + AudioPlaybackCapture
        if (!hasRecordAudioPermission()) {
            recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        // 3. Always request a brand-new MediaProjection session (Android 14+ forbids reusing tokens)
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun stopTranslationSession() {
        startService(AudioCaptureService.createStopIntent(this))
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun refreshPermissionFlags() {
        TranslatorStateHolder.updatePermissions(
            hasRecordAudio = hasRecordAudioPermission(),
            hasOverlay = Settings.canDrawOverlays(this),
            hasNotification = hasNotificationPermission()
        )
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
}
