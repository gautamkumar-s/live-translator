package com.livetranslator.app.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.livetranslator.app.audio.AudioCaptureService
import com.livetranslator.app.data.TranslationStatus
import com.livetranslator.app.data.TranslatorStateHolder
import kotlin.math.roundToInt

/**
 * Dedicated Android service rendering a draggable, semi-transparent Jetpack Compose
 * floating subtitle overlay above YouTube, Reels, and other video apps.
 *
 * Uses WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY with FLAG_NOT_FOCUSABLE so
 * touch interactions outside the subtitle bar pass directly through to the video app.
 */
class OverlaySubtitleService :
    Service(),
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    companion object {
        private const val ACTION_SHOW = "com.livetranslator.app.overlay.SHOW"
        private const val ACTION_HIDE = "com.livetranslator.app.overlay.HIDE"

        fun createShowIntent(context: Context): Intent =
            Intent(context, OverlaySubtitleService::class.java).apply {
                action = ACTION_SHOW
            }

        fun createHideIntent(context: Context): Intent =
            Intent(context, OverlaySubtitleService::class.java).apply {
                action = ACTION_HIDE
            }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    private var windowManager: WindowManager? = null
    private var overlayView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW -> attachOverlayIfPermitted()
            ACTION_HIDE -> {
                removeOverlay()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun attachOverlayIfPermitted() {
        if (!Settings.canDrawOverlays(this)) {
            TranslatorStateHolder.setError(
                "Overlay permission is disabled. Subtitles are visible inside LiveTranslator; " +
                    "enable 'Display over other apps' in Settings to float subtitles over videos."
            )
            stopSelf()
            return
        }

        if (overlayView != null) return

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 180
        }
        layoutParams = params

        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@OverlaySubtitleService)
            setViewTreeSavedStateRegistryOwner(this@OverlaySubtitleService)
            setViewTreeViewModelStoreOwner(this@OverlaySubtitleService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)

            setContent {
                FloatingSubtitleOverlayContent(
                    onDragDelta = { dx, dy ->
                        val currentParams =
                            this@OverlaySubtitleService.layoutParams ?: return@FloatingSubtitleOverlayContent
                        currentParams.x += dx.roundToInt()
                        // Gravity is BOTTOM, so dragging down decreases Y offset from bottom
                        currentParams.y = (currentParams.y - dy.roundToInt()).coerceAtLeast(24)
                        overlayView?.let { view ->
                            runCatching { windowManager?.updateViewLayout(view, currentParams) }
                        }
                    },
                    onStopClicked = {
                        // Stop both audio capture and overlay immediately from anywhere
                        startService(AudioCaptureService.createStopIntent(this@OverlaySubtitleService))
                        removeOverlay()
                        stopSelf()
                    }
                )
            }
        }

        runCatching {
            windowManager?.addView(composeView, params)
            overlayView = composeView
        }.onFailure { error ->
            TranslatorStateHolder.setError(
                "Could not open floating subtitle overlay: ${error.localizedMessage}"
            )
            stopSelf()
        }
    }

    private fun removeOverlay() {
        overlayView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        overlayView = null
        layoutParams = null
    }

    override fun onDestroy() {
        removeOverlay()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }
}

@Composable
private fun FloatingSubtitleOverlayContent(
    onDragDelta: (dx: Float, dy: Float) -> Unit,
    onStopClicked: () -> Unit
) {
    val uiState by TranslatorStateHolder.uiState.collectAsState()
    val settings = uiState.subtitleSettings
    val textColor = Color(settings.textColorHex)
    val backgroundColor = Color(0xFF090D14).copy(alpha = settings.backgroundOpacity)

    val displayText = when {
        uiState.captureBlockedWarning != null ->
            "Audio blocked by playing app or muted"
        uiState.currentSubtitle != null ->
            uiState.currentSubtitle!!.translatedText
        uiState.status == TranslationStatus.TRANSLATING ->
            "Translating speech..."
        else ->
            "Listening for ${uiState.sourceLanguage.displayName} → ${uiState.targetLanguage.displayName}"
    }

    Box(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .widthIn(min = 240.dp, max = 360.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(backgroundColor)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDragDelta(dragAmount.x, dragAmount.y)
                }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Compact drag bar with status label and always-accessible Stop button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DragIndicator,
                        contentDescription = "Drag subtitles",
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${uiState.status.label} · ${uiState.targetLanguage.displayName}",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onStopClicked,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Stop Translation",
                        tint = Color(0xFFF87171),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Subtitle text sized and colored per user settings; capped at 3 lines to avoid blocking video
            Text(
                text = displayText,
                color = textColor,
                fontSize = settings.fontSizeSp.sp,
                lineHeight = (settings.fontSizeSp * 1.32f).sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp)
            )
        }
    }
}
