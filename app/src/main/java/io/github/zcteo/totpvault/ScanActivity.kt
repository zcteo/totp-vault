package io.github.zcteo.totpvault

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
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

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastDecodeAt = 0L
    private var handled = false
    private var nonOtpWarned = false
    private var permanentlyDenied = false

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

        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        permissionButton.setOnClickListener {
            if (permanentlyDenied) {
                openAppSettings()
            } else {
                requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            }
        }
        preview.surfaceTextureListener = this
    }

    override fun onResume() {
        super.onResume()
        startBackgroundThread()
        updatePermissionUi()
        if (hasCameraPermission() && preview.isAvailable) startCamera()
    }

    override fun onPause() {
        closeCamera()
        stopBackgroundThread()
        super.onPause()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            permanentlyDenied = false
        } else {
            permanentlyDenied = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        }
        updatePermissionUi()
        if (hasCameraPermission() && preview.isAvailable) startCamera()
    }

    private fun hasCameraPermission(): Boolean =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun updatePermissionUi() {
        val granted = hasCameraPermission()
        permissionView.visibility = if (granted) View.GONE else View.VISIBLE
        preview.visibility = if (granted) View.VISIBLE else View.GONE
        scanFrame.visibility = if (granted) View.VISIBLE else View.GONE
        if (!granted) {
            if (permanentlyDenied) {
                permissionTitle.setText(R.string.camera_permission_denied_title)
                permissionBody.setText(R.string.camera_permission_settings_body)
                permissionButton.setText(R.string.action_open_settings)
            } else {
                permissionTitle.setText(R.string.camera_permission_title)
                permissionBody.setText(R.string.camera_permission_body)
                permissionButton.setText(R.string.action_grant_camera)
            }
        }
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
            if (handled) return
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
            val text = QrCodec.decodeLuma(luma, width, height) ?: return
            if (!text.startsWith("otpauth://", ignoreCase = true)) {
                if (!nonOtpWarned) {
                    nonOtpWarned = true
                    mainHandler.post { toast(getString(R.string.not_totp_qr)) }
                }
                return
            }
            handled = true
            mainHandler.post { handleResult(text) }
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
            toast(getString(R.string.unsupported_qr, e.message.orEmpty()))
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
        if (hasCameraPermission()) startCamera()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    companion object {
        private const val REQ_CAMERA = 101
        private const val DECODE_INTERVAL_MS = 150L
    }
}




