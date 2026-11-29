package com.carlauncher.app

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * Полноэкранная системная заставка поверх всех окон и приложений.
 * Читает assets/splash.mp4 напрямую из flutter_assets.
 */
class SplashOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: FrameLayout? = null
    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var isDismissing = false

    private val fallbackRunnable = Runnable { dismissWithFade() }

    /**
     * Показывает заставку поверх всего экрана.
     * @param maxDurationMs страховка, чтобы оверлей гарантированно закрылся.
     */
    fun show(maxDurationMs: Long = 12_000L) {
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                !Settings.canDrawOverlays(context)
            ) {
                return@post
            }

            // Если заставка уже открыта — пересоздаём с нуля
            dismissImmediateInternal()
            isDismissing = false

            val container = FrameLayout(context).apply {
                setBackgroundColor(Color.BLACK)
                alpha = 1f
            }

            val textureView = TextureView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            container.addView(textureView)

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            try {
                wm.addView(container, params)
                rootView = container
            } catch (_: Exception) {
                return@post
            }

            mainHandler.postDelayed(fallbackRunnable, maxDurationMs)

            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    startVideo(textureView, st)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    releasePlayer()
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
    }

    private fun startVideo(textureView: TextureView, st: SurfaceTexture) {
        try {
            val s = Surface(st)
            surface = s
            val afd = context.assets.openFd("flutter_assets/assets/splash.mp4")

            val mp = MediaPlayer().apply {
                setSurface(s)
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, w, h ->
                    applyCenterCrop(textureView, w, h)
                }
                setOnPreparedListener { player ->
                    player.start()
                }
                setOnCompletionListener {
                    dismissWithFade()
                }
                setOnErrorListener { _, _, _ ->
                    dismissWithFade()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (_: Exception) {
            mainHandler.removeCallbacks(fallbackRunnable)
            mainHandler.postDelayed(fallbackRunnable, 1500L)
        }
    }

    private fun applyCenterCrop(tv: TextureView, videoW: Int, videoH: Int) {
        val viewW = tv.width.toFloat()
        val viewH = tv.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoW <= 0 || videoH <= 0) return

        val scale = maxOf(viewW / videoW, viewH / videoH)
        val scaleX = (videoW * scale) / viewW
        val scaleY = (videoH * scale) / viewH

        val matrix = Matrix().apply {
            setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        }
        tv.setTransform(matrix)
    }

    fun dismissWithFade() {
        mainHandler.post {
            if (isDismissing) return@post
            isDismissing = true
            mainHandler.removeCallbacks(fallbackRunnable)

            val view = rootView
            if (view == null) {
                releasePlayer()
                return@post
            }

            view.animate()
                .alpha(0f)
                .setDuration(600L)
                .withEndAction { dismissImmediateInternal() }
                .start()
        }
    }

    fun dismissImmediate() {
        mainHandler.post { dismissImmediateInternal() }
    }

    private fun dismissImmediateInternal() {
        mainHandler.removeCallbacks(fallbackRunnable)
        releasePlayer()
        rootView?.let {
            try {
                wm.removeViewImmediate(it)
            } catch (_: Exception) {}
        }
        rootView = null
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null

        try {
            surface?.release()
        } catch (_: Exception) {}
        surface = null
    }
}
