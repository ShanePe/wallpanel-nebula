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

package org.shanetwork.wallpanel_nebula.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import org.shanetwork.wallpanel_nebula.modules.CameraCallback
import org.shanetwork.wallpanel_nebula.modules.CameraReader
import org.shanetwork.wallpanel_nebula.persistence.Configuration
import org.shanetwork.wallpanel_nebula.ui.views.CameraSourcePreview
import org.shanetwork.wallpanel_nebula.utils.CameraUtils
import timber.log.Timber
import java.util.*
import javax.inject.Inject

/**
 * Created by Michael Ritchie on 6/28/18.
 */
class DetectionViewModel @Inject
constructor(application: Application, private val configuration: Configuration,
            private val cameraReader: CameraReader) : AndroidViewModel(application) {

    private val cameras = MutableLiveData<ArrayList<String>>()

    fun getCameras(): LiveData<ArrayList<String>> {
        return cameras
    }

    private fun setCameras(cameras: ArrayList<String>) {
        this.cameras.value = cameras
    }

    init {
        getCameraList()
    }

    //prevents memory leaks by disposing pending observable objects
    public override fun onCleared() {
        cameraReader.stopCamera()
    }

    private fun getCameraList() {
        val descriptions = try {
            CameraUtils.getCameraList(getApplication())
                .map { it.description }
        } catch (e: IllegalStateException) {
            Timber.e(e, "Could not read the available cameras")
            emptyList()
        }
        setCameras(ArrayList(descriptions))
    }

    fun startCameraPreview(callback: CameraCallback, preview: CameraSourcePreview?) {
        if (configuration.hasCameraDetections()) {
            cameraReader.startCameraPreview(callback, configuration, preview)
        } else if (configuration.cameraEnabled) {
            cameraReader.startCameraPreviewSolo(callback, configuration, preview)
        }
    }

    companion object {

    }
}