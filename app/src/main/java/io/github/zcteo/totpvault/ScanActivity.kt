package io.github.zcteo.totpvault

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.widget.TextView
import android.widget.Toast

/** 相机扫码页：Camera2 预览 + ZXing 解码 otpauth 二维码，识别后直接保存并返回。 */
class ScanActivity : Activity(), TextureView.SurfaceTextureListener {

    private lateinit var preview: TextureView
    private lateinit var scanFrame: View
    private lateinit var permissionView: View
    private lateinit var permissionTitle: TextView
    private lateinit var permissionBody: TextView
    private lateinit var permissionButton: TextView
    private lateinit var overlay: QrOverlayView

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastDecodeAt = 0L
    private var handled = false
    @Volatile
    private var lastWarnedText: String? = null
    private var permissionDenied = false
    private var permanentlyDenied = false
    private var previewSize: Size? = null
    private var previewRotation = 0
    private var previewRotated = true
    @Volatile
    private var selectionMode = false
    @Volatile
    private var suppressMultiUntil = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_scan)
        findViewById<View>(R.id.scan_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        preview = findViewById(R.id.preview)
        scanFrame = findViewById(R.id.scan_frame)
        permissionView = findViewById(R.id.permission_view)
        permissionTitle = findViewById(R.id.permission_title)
        permissionBody = findViewById(R.id.permission_body)
        permissionButton = findViewById(R.id.permission_button)
        overlay = findViewById(R.id.qr_overlay)
        overlay.onSelect = { text -> selectMultiTarget(text) }
        overlay.onCancel = { cancelMultiSelection() }

        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        permissionButton.setOnClickListener {
            if (permanentlyDenied) {
                openAppSettings()
            } else {
                requestCameraPermission()
            }
        }
        preview.surfaceTextureListener = this
        permissionDenied = savedInstanceState?.getBoolean(KEY_PERMISSION_DENIED, false) ?: false
        permanentlyDenied = savedInstanceState?.getBoolean(KEY_PERMANENTLY_DENIED, false) ?: false
        // 默认打开就申请相机权限，被拒绝后才显示拒绝页
        if (savedInstanceState == null && !hasCameraPermission()) requestCameraPermission()
    }

    override fun onResume() {
        super.onResume()
        startBackgroundThread()
        updatePermissionUi()
        if (!selectionMode && hasCameraPermission() && preview.isAvailable) startCamera()
    }

    override fun onPause() {
        closeCamera()
        stopBackgroundThread()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PERMISSION_DENIED, permissionDenied)
        outState.putBoolean(KEY_PERMANENTLY_DENIED, permanentlyDenied)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            permissionDenied = false
            permanentlyDenied = false
        } else {
            permissionDenied = true
            permanentlyDenied = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        }
        updatePermissionUi()
        if (hasCameraPermission() && preview.isAvailable) startCamera()
    }

    private fun hasCameraPermission(): Boolean =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun updatePermissionUi() {
        val granted = hasCameraPermission()
        val showDenied = !granted && permissionDenied
        permissionView.visibility = if (showDenied) View.VISIBLE else View.GONE
        preview.visibility = if (granted) View.VISIBLE else View.GONE
        scanFrame.visibility = if (granted) View.VISIBLE else View.GONE
        if (showDenied) {
            permissionTitle.setText(R.string.camera_permission_denied_title)
            if (permanentlyDenied) {
                permissionBody.setText(R.string.camera_permission_settings_body)
                permissionButton.setText(R.string.action_open_settings)
            } else {
                permissionBody.setText(R.string.camera_permission_body)
                permissionButton.setText(R.string.action_grant_camera)
            }
        }
    }

    private fun requestCameraPermission() {
        requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        } catch (_: Exception) {
            toast(getString(R.string.camera_unavailable))
        }
    }

    private fun startBackgroundThread() {
        if (backgroundThread != null) return
        val thread = HandlerThread("totp-camera")
        thread.start()
        backgroundThread = thread
        backgroundHandler = Handler(thread.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join(500)
        } catch (_: InterruptedException) {
        }
        backgroundThread = null
        backgroundHandler = null
    }

    @SuppressLint("MissingPermission")
    private fun startCamera() {
        if (cameraDevice != null || !hasCameraPermission()) return
        val manager = getSystemService(CameraManager::class.java) ?: return
        val cameraId = chooseCameraId(manager) ?: run {
            toast(getString(R.string.camera_unavailable))
            return
        }
        val characteristics = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (_: Exception) {
            toast(getString(R.string.camera_unavailable))
            return
        }
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            ?: emptyArray()
        val size = chooseSize(sizes) ?: run {
            toast(getString(R.string.camera_unavailable))
            return
        }
        previewSize = size
        updatePreviewRotation(characteristics)
        applyPreviewTransform()
        val texture = preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(size.width, size.height)
        val previewSurface = Surface(texture)
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onFrame(r) }, backgroundHandler)
        try {
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        createSession(camera, previewSurface, reader, characteristics)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        closeCamera()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        closeCamera()
                        mainHandler.post { toast(getString(R.string.camera_unavailable)) }
                    }
                },
                backgroundHandler
            )
        } catch (_: Exception) {
            toast(getString(R.string.camera_unavailable))
        }
    }

    private fun createSession(
        camera: CameraDevice,
        previewSurface: Surface,
        reader: ImageReader,
        characteristics: CameraCharacteristics
    ) {
        try {
            val requestBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            requestBuilder.addTarget(previewSurface)
            requestBuilder.addTarget(reader.surface)
            val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            if (afModes != null && afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                requestBuilder.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
            }
            camera.createCaptureSession(
                listOf(previewSurface, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraDevice == null) {
                            session.close()
                            return
                        }
                        captureSession = session
                        try {
                            session.setRepeatingRequest(requestBuilder.build(), null, backgroundHandler)
                        } catch (_: Exception) {
                            mainHandler.post { toast(getString(R.string.camera_unavailable)) }
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        mainHandler.post { toast(getString(R.string.camera_unavailable)) }
                    }
                },
                backgroundHandler
            )
        } catch (_: Exception) {
            mainHandler.post { toast(getString(R.string.camera_unavailable)) }
        }
    }

    private fun closeCamera() {
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
    }

    private fun onFrame(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return
        try {
            if (handled || selectionMode) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastDecodeAt < DECODE_INTERVAL_MS) return
            lastDecodeAt = now
            val plane = image.planes.firstOrNull() ?: return
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val buffer = plane.buffer
            val luma = ByteArray(width * height)
            if (pixelStride == 1) {
                for (row in 0 until height) {
                    val start = row * rowStride
                    if (start + width > buffer.limit()) break
                    buffer.position(start)
                    buffer.get(luma, row * width, width)
                }
            } else {
                for (row in 0 until height) {
                    val rowStart = row * rowStride
                    for (col in 0 until width) {
                        val idx = rowStart + col * pixelStride
                        if (idx >= buffer.limit()) break
                        luma[row * width + col] = buffer.get(idx)
                    }
                }
            }
            val hits = QrCodec.decodeMultiLuma(luma, width, height)
            if (hits.isEmpty()) return
            val otp = hits.filter { it.text.startsWith("otpauth://", ignoreCase = true) }
            if (otp.isEmpty()) {
                val text = hits.firstOrNull()?.text ?: return
                if (text != lastWarnedText) {
                    lastWarnedText = text
                    mainHandler.post { toast(getString(R.string.not_totp_qr)) }
                }
                return
            }
            if (otp.size == 1) {
                if (selectionMode) return
                handled = true
                mainHandler.post { handleResult(otp[0].text) }
            } else {
                if (SystemClock.elapsedRealtime() < suppressMultiUntil) return
                mainHandler.post { showMultiSelection(otp) }
            }
        } catch (_: Exception) {
        } finally {
            try {
                image.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleResult(text: String) {
        if (isFinishing || isDestroyed) return
        try {
            OtpauthUri.parse(text)
        } catch (e: Exception) {
            if (text != lastWarnedText) {
                lastWarnedText = text
                toast(getString(R.string.unsupported_qr, e.displayMessage(this)))
            }
            handled = false
            return
        }
        // 不直接保存：跳到确认编辑页，由用户确认后保存
        startActivity(
            Intent(this, EntryEditActivity::class.java)
                .putExtra(EntryEditActivity.EXTRA_PREFILL_URI, text)
        )
        finish()
    }

    private fun selectMultiTarget(text: String) {
        if (handled) return
        handled = true
        selectionMode = false
        overlay.setTargets(emptyList())
        handleResult(text)
    }

    private fun cancelMultiSelection() {
        selectionMode = false
        suppressMultiUntil = SystemClock.elapsedRealtime() + MULTI_SUPPRESS_MS
        overlay.setTargets(emptyList())
        if (hasCameraPermission() && preview.isAvailable) startCamera()
    }

    private fun showMultiSelection(hits: List<QrCodec.QrHit>) {
        if (isFinishing || isDestroyed || handled) return
        val targets = hits.mapNotNull { hit ->
            val pos = mapToView(hit.centerX, hit.centerY) ?: return@mapNotNull null
            if (pos[0] < 0f || pos[0] > preview.width || pos[1] < 0f || pos[1] > preview.height) {
                return@mapNotNull null
            }
            QrOverlayView.Target(hit.text, pos[0], pos[1])
        }
        if (targets.isEmpty()) return
        selectionMode = true
        closeCamera() // 冻结当前预览画面并停止后续解码
        overlay.setTargets(targets)
    }

    /** 把相机 luma 坐标映射到 TextureView 屏幕坐标（考虑旋转与 cover 缩放裁剪）。 */
    private fun mapToView(lx: Float, ly: Float): FloatArray? {
        val size = previewSize ?: return null
        val bw = size.width.toFloat()
        val bh = size.height.toFloat()
        val dx: Float
        val dy: Float
        when (previewRotation) {
            90 -> {
                dx = bh - ly
                dy = lx
            }
            180 -> {
                dx = bw - lx
                dy = bh - ly
            }
            270 -> {
                dx = ly
                dy = bw - lx
            }
            else -> {
                dx = lx
                dy = ly
            }
        }
        val dispW = if (previewRotated) bh else bw
        val dispH = if (previewRotated) bw else bh
        val vw = preview.width.toFloat()
        val vh = preview.height.toFloat()
        if (vw <= 0f || vh <= 0f) return null
        val scale = maxOf(vw / dispW, vh / dispH)
        val offsetX = (vw - dispW * scale) / 2f
        val offsetY = (vh - dispH * scale) / 2f
        return floatArrayOf(offsetX + dx * scale, offsetY + dy * scale)
    }

    private fun updatePreviewRotation(characteristics: CameraCharacteristics) {
        val sensor = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val displayDegrees = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        previewRotation = (sensor - displayDegrees + 360) % 360
        previewRotated = previewRotation % 180 != 0
    }

    /** 预览按屏幕比例等比缩放并居中裁剪（cover），避免与 TextureView 尺寸不一致时被拉伸变形。 */
    private fun applyPreviewTransform() {
        val size = previewSize ?: return
        val vw = preview.width.toFloat()
        val vh = preview.height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        // 相机输出为横向；系统已按传感器方向旋转显示，显示宽高需要交换
        val dispW = if (previewRotated) size.height.toFloat() else size.width.toFloat()
        val dispH = if (previewRotated) size.width.toFloat() else size.height.toFloat()
        val centerX = vw / 2f
        val centerY = vh / 2f
        val viewRect = RectF(0f, 0f, vw, vh)
        val bufferRect = RectF(0f, 0f, dispW, dispH)
        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
        val matrix = Matrix()
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = maxOf(vw / dispW, vh / dispH)
        matrix.postScale(scale, scale, centerX, centerY)
        preview.setTransform(matrix)
    }

    private fun chooseCameraId(manager: CameraManager): String? {
        val ids = try {
            manager.cameraIdList
        } catch (_: Exception) {
            return null
        }
        var fallback: String? = null
        for (id in ids) {
            val facing = try {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            } catch (_: Exception) {
                null
            }
            if (facing == CameraCharacteristics.LENS_FACING_BACK) return id
            if (fallback == null) fallback = id
        }
        return fallback
    }

    private fun chooseSize(sizes: Array<Size>): Size? {
        if (sizes.isEmpty()) return null
        val filtered = sizes.filter { it.width * it.height <= 1280 * 960 }
        return filtered.maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { it.width * it.height }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        startBackgroundThread()
        if (!selectionMode && hasCameraPermission()) startCamera()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        applyPreviewTransform()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    companion object {
        private const val REQ_CAMERA = 101
        private const val DECODE_INTERVAL_MS = 150L
        private const val KEY_PERMISSION_DENIED = "permission_denied"
        private const val KEY_PERMANENTLY_DENIED = "permanently_denied"
        private const val MULTI_SUPPRESS_MS = 2000L
    }
}
