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

package org.shanetwork.wallpanel_nebula.utils

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import org.shanetwork.wallpanel_nebula.R
import timber.log.Timber
import java.util.ArrayList
import kotlin.math.abs

class CameraUtils {

    companion object {

        open class CameraList {
            var cameraId: Int = 0
            var description: String = ""
            var width: Int = 640
            var height: Int = 480
            var orientation: Int = 0
        }

        fun getCameraList(context: Context): ArrayList<CameraList> {
            val cameraManager = cameraManager(context)
            val cameras = ArrayList<CameraList>()
            try {
                cameraManager.cameraIdList.forEachIndexed { index, cameraId ->
                    try {
                        val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                        val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
                        val orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                        val previewSize = characteristics
                            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                            ?.getOutputSizes(SurfaceTexture::class.java)
                            ?.minByOrNull {
                                abs(it.width.toLong() * it.height - DEFAULT_PREVIEW_AREA)
                            }
                        val width = previewSize?.width ?: 640
                        val height = previewSize?.height ?: 480
                        val facing = if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
                            context.getString(R.string.text_front)
                        } else {
                            context.getString(R.string.text_back)
                        }
                        cameras.add(CameraList().apply {
                            this.cameraId = index
                            description = java.text.MessageFormat.format(
                                context.getString(R.string.text_camera_pattern),
                                index,
                                facing,
                                orientation,
                                width,
                                height
                            )
                            this.width = width
                            this.height = height
                            this.orientation = orientation
                        })
                    } catch (e: Exception) {
                        Timber.e(e, "Could not inspect camera $index")
                        cameras.add(CameraList().apply {
                            this.cameraId = index
                            description = java.text.MessageFormat.format("{0}: Error", index)
                        })
                    }
                }
            } catch (e: Exception) {
                throw IllegalStateException("Could not inspect the available cameras", e)
            }
            return cameras
        }

        fun getCameraOrientation(context: Context, cameraFacing: Int): Int {
            val cameraManager = cameraManager(context)
            return try {
                val targetFacing = if (cameraFacing == 1) {
                    CameraCharacteristics.LENS_FACING_FRONT
                } else {
                    CameraCharacteristics.LENS_FACING_BACK
                }
                val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                    cameraManager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.LENS_FACING) == targetFacing
                } ?: throw IllegalStateException("No camera is available for facing $cameraFacing")
                cameraManager.getCameraCharacteristics(cameraId)
                    .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            } catch (e: Exception) {
                throw IllegalStateException("Could not inspect the selected camera", e)
            }
        }

        private fun cameraManager(context: Context): CameraManager {
            return context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: throw IllegalStateException("Camera service is unavailable")
        }

        private const val DEFAULT_PREVIEW_AREA = 640L * 480L
    }
}
