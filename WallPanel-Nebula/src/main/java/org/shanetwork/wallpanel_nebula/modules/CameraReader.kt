/*
 * Copyright (c) 2022 WallPanel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.shanetwork.wallpanel_nebula.modules

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.google.android.gms.vision.*
import com.google.android.gms.vision.CameraSource.CAMERA_FACING_BACK
import com.google.android.gms.vision.CameraSource.CAMERA_FACING_FRONT
import com.google.android.gms.vision.barcode.Barcode
import com.google.android.gms.vision.barcode.BarcodeDetector
import com.google.android.gms.vision.face.Face
import com.google.android.gms.vision.face.FaceDetector
import com.google.android.gms.vision.face.LargestFaceFocusingProcessor
import org.shanetwork.wallpanel_nebula.persistence.Configuration
import org.shanetwork.wallpanel_nebula.ui.views.CameraSourcePreview
import org.shanetwork.wallpanel_nebula.utils.CameraUtils
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import javax.inject.Inject


class CameraReader @Inject
constructor(private val context: Context) {

    private var cameraCallback: CameraCallback? = null
    private var faceDetector: FaceDetector? = null
    private var barcodeDetector: BarcodeDetector? = null
    private var motionDetector: MotionDetector? = null
    private var multiDetector: MultiDetector? = null
    private var streamDetector: StreamingDetector? = null
    private var cameraSource: CameraSource? = null
    private var faceDetectorProcessor: LargestFaceFocusingProcessor? = null
    private var barCodeDetectorProcessor: MultiProcessor<Barcode>? = null
    private var motionDetectorProcessor: MultiProcessor<Motion>? = null
    private var streamDetectorProcessor: MultiProcessor<Stream>? = null
    private val byteArray = MutableLiveData<ByteArray>()
    private var bitmapComplete = true;
    private var byteArrayCreateTask: Future<*>? = null
    private var frameEncoderExecutor: ExecutorService? = null
    private var frameEncoderGeneration = 0
    private var cameraOrientation: Int = 0
    private var cameraPreview: CameraSourcePreview? = null
    private val bitmapCompleteHandler = Handler(Looper.getMainLooper())
    private val bitcoinCompleteRunnable = Runnable { bitmapComplete = true }
    // When the frame being encoded for the stream was taken, on the elapsed realtime clock.
    private var streamFrameStartedAt = 0L

    /**
     * Whether anyone is watching the stream. Every frame handed to the encoder is converted,
     * rotated and compressed, which is the most expensive thing the camera does, so with
     * nobody connected the frames are dropped before that.
     */
    @Volatile
    var hasStreamViewers: () -> Boolean = { true }

    /** The size the running camera actually opened at, null while it is stopped. */
    @Volatile
    var activeResolution: CameraResolution? = null
        private set

    fun getJpeg(): LiveData<ByteArray> {
        return byteArray
    }

    private fun setJpeg(value: ByteArray) {
        this.byteArray.value = value
    }

    @Synchronized
    fun stopCamera() {
        cameraCallback = null

        cameraPreview?.stop()
        cameraPreview = null
        
        bitmapCompleteHandler.removeCallbacks(bitcoinCompleteRunnable)

        frameEncoderGeneration++
        byteArrayCreateTask?.cancel(true)
        byteArrayCreateTask = null
        frameEncoderExecutor?.shutdownNow()
        frameEncoderExecutor = null

        cameraSource?.release()
        cameraSource = null
        activeResolution = null

        faceDetector?.release()
        faceDetector = null

        barcodeDetector?.release()
        barcodeDetector = null

        motionDetector?.release()
        motionDetector = null

        streamDetector?.release()
        streamDetector = null

        multiDetector?.release()
        multiDetector = null

        faceDetectorProcessor?.release()
        faceDetectorProcessor = null

        barCodeDetectorProcessor?.release()
        barCodeDetectorProcessor = null

        motionDetectorProcessor?.release()
        motionDetectorProcessor = null

        streamDetectorProcessor?.release()
        streamDetectorProcessor = null

        // The task and the delayed reset that would set this back are both cancelled above,
        // so without it the stream gets no more frames once the camera starts again.
        bitmapComplete = true
    }

    // Camera commands arrive on the MQTT and HTTP threads, so two of them can be here at
    // once. Interleaving a stop with another call's start would leave a running camera
    // source with nothing holding it.
    @SuppressLint("MissingPermission")
    @Synchronized
    fun startCamera(callback: CameraCallback, configuration: Configuration, profile: CameraProfile = configuration.cameraIdleProfile) {
        // Starting over a camera that is already running would replace the source and the
        // detectors without handing the camera back, which leaves the device holding a
        // handle nothing can release. A repeated camera command is a restart instead.
        stopCamera()
        this.cameraCallback = callback
        if (configuration.cameraEnabled) {
            buildDetectors(configuration, profile.fps)
            multiDetector?.let {
                try {
                    cameraSource = initCamera(configuration.cameraId, profile)
                    cameraSource?.start()
                    recordActiveResolution()
                } catch (e: Exception) {
                    Timber.e(e.message)
                    try {
                        if (configuration.cameraId == CAMERA_FACING_FRONT) {
                            cameraSource = initCamera(CAMERA_FACING_BACK, profile)
                            cameraSource?.start()
                        } else {
                            cameraSource = initCamera(CAMERA_FACING_FRONT, profile)
                            cameraSource?.start()
                        }
                        recordActiveResolution()
                    } catch (e: Exception) {
                        Timber.e(e.message)
                        cameraSource?.stop()
                        cameraCallback?.onCameraError()
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Throws(IOException::class)
    fun startCameraPreview(callback: CameraCallback, configuration: Configuration, preview: CameraSourcePreview?) {
        // The camera test keeps this reader across a rotation and starts it again for the
        // new screen. Without the stop, the source and detectors of the old screen are
        // replaced without being released, and Android evicts the camera from under them.
        stopCamera()
        if (configuration.cameraEnabled && preview != null) {
            this.cameraCallback = callback
            this.cameraPreview = preview
            buildDetectors(configuration, configuration.cameraFPS)
            if (multiDetector != null) {
                cameraSource = initCamera(configuration.cameraId, configuration.cameraIdleProfile)
                cameraPreview?.start(cameraSource, object : CameraSourcePreview.OnCameraPreviewListener {
                    override fun onCameraError() {
                        Timber.e("Camera Preview Error")
                        cameraSource = if (configuration.cameraId == CAMERA_FACING_FRONT) {
                            initCamera(CAMERA_FACING_BACK, configuration.cameraIdleProfile)
                        } else {
                            initCamera(CAMERA_FACING_FRONT, configuration.cameraIdleProfile)
                        }
                        if (cameraPreview != null) {
                            try {
                                cameraPreview?.start(cameraSource, object : CameraSourcePreview.OnCameraPreviewListener {
                                    override fun onCameraError() {
                                        Timber.e("Camera Preview Error")
                                        cameraCallback?.onCameraError()
                                    }
                                })
                            } catch (e: Exception) {
                                Timber.e(e.message)
                                cameraPreview?.stop()
                                cameraSource?.stop()
                                cameraCallback?.onCameraError()
                            }
                        }
                    }
                })
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Throws(IOException::class)
    fun startCameraPreviewSolo(callback: CameraCallback, configuration: Configuration, preview: CameraSourcePreview?) {
        // The camera test keeps this reader across a rotation and starts it again for the
        // new screen. Without the stop, the source and detectors of the old screen are
        // replaced without being released, and Android evicts the camera from under them.
        stopCamera()
        if (configuration.cameraEnabled && preview != null) {
            this.cameraCallback = callback
            this.cameraPreview = preview
            buildCameraDetector(configuration)
            if (multiDetector != null) {
                cameraSource = initCamera(configuration.cameraId, configuration.cameraIdleProfile)
                cameraPreview?.start(cameraSource, object : CameraSourcePreview.OnCameraPreviewListener {
                    override fun onCameraError() {
                        Timber.e("Camera Preview Error")
                        cameraSource = if (configuration.cameraId == CAMERA_FACING_FRONT) {
                            initCamera(CAMERA_FACING_BACK, configuration.cameraIdleProfile)
                        } else {
                            initCamera(CAMERA_FACING_FRONT, configuration.cameraIdleProfile)
                        }
                        if (cameraPreview != null) {
                            try {
                                cameraPreview?.start(cameraSource, object : CameraSourcePreview.OnCameraPreviewListener {
                                    override fun onCameraError() {
                                        Timber.e("Camera Preview Error")
                                        cameraCallback?.onCameraError()
                                    }
                                })
                            } catch (e: Exception) {
                                Timber.e(e.message)
                                cameraPreview?.stop()
                                cameraSource?.stop()
                                cameraCallback?.onCameraError()
                            }
                        }
                    }
                })
            }
        }
    }

    private fun buildCameraDetector(configuration: Configuration) {
        if (!setCameraOrientation(configuration.cameraId)) {
            return
        }
        val multiDetectorBuilder = MultiDetector.Builder()
        var detectorAdded = false
        if (configuration.cameraEnabled) {
            streamDetector = StreamingDetector.Builder().build()
            streamDetectorProcessor = MultiProcessor.Builder<Stream> {
                object : Tracker<Stream>() {
                    // na-da
                }
            }.build()
            streamDetector?.setProcessor(streamDetectorProcessor!!)
            multiDetectorBuilder.add(streamDetector!!)
            detectorAdded = true
        }

        if (detectorAdded) {
            multiDetector = multiDetectorBuilder.build()
        }
    }

    private fun buildDetectors(configuration: Configuration, fps: Float) {
        if (!setCameraOrientation(configuration.cameraId)) {
            return
        }
        val multiDetectorBuilder = MultiDetector.Builder()
        var detectorAdded = false
        if (configuration.cameraEnabled && configuration.httpMJPEGEnabled) {
            // The stream never runs faster than the camera, and the stream limit caps it below
            // that: each frame is converted, rotated and compressed on the CPU.
            val frameInterval = (1000f / minOf(fps, configuration.httpMJPEGFps.toFloat()).coerceAtLeast(1f)).toLong()
            streamDetector = StreamingDetector.Builder().build()
            streamDetectorProcessor = MultiProcessor.Builder<Stream> {
                object : Tracker<Stream>() {
                    override fun onUpdate(p0: Detector.Detections<Stream>, stream: Stream) {
                        super.onUpdate(p0, stream)
                        if (stream.byteArray != null && bitmapComplete && hasStreamViewers()) {
                            encodeStreamFrame(stream, frameInterval, configuration)
                        }
                    }
                }
            }.build()
            streamDetector?.setProcessor(streamDetectorProcessor!!)
            multiDetectorBuilder.add(streamDetector!!)
            detectorAdded = true
        }

        if (configuration.cameraEnabled && configuration.cameraMotionEnabled) {
            motionDetector = MotionDetector.Builder(
                configuration.cameraMotionMinLuma, 
                configuration.cameraMotionLeniency,
                configuration.cameraMotionFrameSkip
            ).build()
            motionDetectorProcessor = MultiProcessor.Builder<Motion> {
                object : Tracker<Motion>() {
                    override fun onUpdate(p0: Detector.Detections<Motion>, motion: Motion) {
                        super.onUpdate(p0, motion)
                        if (cameraCallback != null && configuration.cameraMotionEnabled) {
                            if (Motion.MOTION_TOO_DARK == motion.type) {
                                 cameraCallback?.onTooDark()
                            } else if (Motion.MOTION_DETECTED == motion.type) {
                                cameraCallback?.onMotionDetected()
                            }
                        }
                    }
                }
            }.build()
            motionDetector?.setProcessor(motionDetectorProcessor!!)
            multiDetectorBuilder.add(motionDetector!!)
            detectorAdded = true
        }

        if (configuration.cameraEnabled && configuration.cameraFaceEnabled) {
            try {
                faceDetector = FaceDetector.Builder(context)
                        .setProminentFaceOnly(true)
                        .setTrackingEnabled(false)
                        .setMode(FaceDetector.FAST_MODE)
                        .setClassificationType(FaceDetector.NO_CLASSIFICATIONS)
                        .setLandmarkType(FaceDetector.ALL_LANDMARKS)
                        .build()

                faceDetectorProcessor = LargestFaceFocusingProcessor(faceDetector!!, object : Tracker<Face>() {
                    override fun onUpdate(detections: Detector.Detections<Face>, face: Face) {
                        super.onUpdate(detections, face)
                        val faceSize = face.width / detections.frameMetadata.width * 100 > configuration.cameraFaceSize;
                        val faceRotation = if (configuration.cameraFaceRotation) face.eulerY > -12 && face.eulerY < 12 else true;
                        if (detections.detectedItems.size() > 0 && faceSize && faceRotation) {
                            if (cameraCallback != null && configuration.cameraFaceEnabled) {
                                cameraCallback?.onFaceDetected()
                            }
                        }
                    }
                })
                faceDetector?.setProcessor(faceDetectorProcessor!!)
                multiDetectorBuilder.add(faceDetector!!)
                detectorAdded = true
            } catch (e: Exception) {
                Timber.e(e)
            }
        }

        if (configuration.cameraEnabled && configuration.cameraQRCodeEnabled) {
            barcodeDetector = BarcodeDetector.Builder(context)
                    .setBarcodeFormats(Barcode.QR_CODE)
                    .build()
            barCodeDetectorProcessor = MultiProcessor.Builder<Barcode>(MultiProcessor.Factory<Barcode> {
                object : Tracker<Barcode>() {
                    override fun onUpdate(p0: Detector.Detections<Barcode>, p1: Barcode) {
                        super.onUpdate(p0, p1)
                        if (cameraCallback != null && configuration.cameraQRCodeEnabled) {
                            cameraCallback?.onQRCode(p1.displayValue)
                        }
                    }
                }
            }).build()
            barcodeDetector?.setProcessor(barCodeDetectorProcessor!!)
            multiDetectorBuilder.add(barcodeDetector!!)
            detectorAdded = true
        }

        if (detectorAdded) {
            multiDetector = multiDetectorBuilder.build()
            multiDetector?.let {
                if (it.isOperational.not()) {
                    cameraCallback?.onDetectorError()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun initCamera(camerId: Int, profile: CameraProfile): CameraSource {
        return CameraSource.Builder(context, multiDetector!!)
                .setRequestedFps(profile.fps)
                .setAutoFocusEnabled(true)
                .setRequestedPreviewSize(profile.resolution.width, profile.resolution.height)
                .setFacing(camerId)
                .build()
    }

    // The camera opens at the supported size closest to the one asked for, which on an
    // older device is often not the one asked for.
    private fun recordActiveResolution() {
        activeResolution = cameraSource?.previewSize?.let { CameraResolution(it.width, it.height) }
        Timber.i("Camera running at $activeResolution")
    }

    private fun setCameraOrientation(cameraFacing: Int): Boolean {
        return try {
            cameraOrientation = CameraUtils.getCameraOrientation(context, cameraFacing)
            true
        } catch (e: IllegalStateException) {
            Timber.e(e, "Could not read the selected camera orientation")
            cameraCallback?.onCameraError()
            false
        }
    }

    private fun encodeStreamFrame(stream: Stream, frameInterval: Long, configuration: Configuration) {
        val frame = stream.byteArray ?: return
        val width = stream.width ?: return
        val height = stream.height ?: return
        val executor = frameEncoderExecutor ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WallPanel-MJPEG-encoder").apply { isDaemon = true }
        }.also { frameEncoderExecutor = it }
        val generation = frameEncoderGeneration
        streamFrameStartedAt = SystemClock.elapsedRealtime()
        bitmapComplete = false
        try {
            byteArrayCreateTask = executor.submit {
                val encodedFrame = try {
                    encodeFrame(
                        frame,
                        width,
                        height,
                        cameraOrientation,
                        configuration.cameraRotate,
                        configuration.cameraMirror
                    )
                } catch (e: Exception) {
                    Timber.e(e, "Could not encode an MJPEG camera frame")
                    null
                }
                if (!Thread.currentThread().isInterrupted) {
                    bitmapCompleteHandler.post {
                        if (generation != frameEncoderGeneration) {
                            return@post
                        }
                        byteArrayCreateTask = null
                        encodedFrame?.let(::setJpeg)
                        // Count encoding time against the configured frame interval.
                        val wait = frameInterval - (SystemClock.elapsedRealtime() - streamFrameStartedAt)
                        if (wait > 0) {
                            bitmapCompleteHandler.postDelayed(bitcoinCompleteRunnable, wait)
                        } else {
                            bitmapComplete = true
                        }
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            byteArrayCreateTask = null
            bitmapComplete = true
            Timber.w(e, "MJPEG frame encoder stopped before the frame was queued")
        }
    }

    private fun encodeFrame(
        yuvData: ByteArray,
        width: Int,
        height: Int,
        orientation: Int,
        rotation: Float,
        mirror: Boolean
    ): ByteArray {
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val currentRotation = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation
            ?: Surface.ROTATION_0
        var rotationDegrees = orientation
        when (currentRotation) {
            Surface.ROTATION_90 -> rotationDegrees -= 90
            Surface.ROTATION_180 -> rotationDegrees -= 180
            Surface.ROTATION_270 -> rotationDegrees -= 270
        }
        rotationDegrees = (rotationDegrees % 360) + rotation.toInt()

        val intermediateJpeg = ByteArrayOutputStream()
        val yuvImage = YuvImage(yuvData, ImageFormat.NV21, width, height, null)
        if (!yuvImage.compressToJpeg(Rect(0, 0, width, height), 100, intermediateJpeg)) {
            throw IOException("Could not convert the camera frame to JPEG")
        }
        val source = BitmapFactory.decodeByteArray(intermediateJpeg.toByteArray(), 0, intermediateJpeg.size())
            ?: throw IOException("Could not decode the camera frame")
        try {
            val matrix = Matrix().apply {
                postRotate(rotationDegrees.toFloat())
                if (mirror) {
                    postScale(-1f, 1f)
                }
            }
            val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (rotated !== source) {
                source.recycle()
            }
            try {
                val output = ByteArrayOutputStream()
                if (!rotated.compress(Bitmap.CompressFormat.JPEG, 80, output)) {
                    throw IOException("Could not compress the rotated camera frame")
                }
                return output.toByteArray()
            } finally {
                rotated.recycle()
            }
        } finally {
            if (!source.isRecycled) {
                source.recycle()
            }
        }
    }

}