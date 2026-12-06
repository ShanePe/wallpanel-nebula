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

import android.util.SparseArray

import com.google.android.gms.vision.Detector
import com.google.android.gms.vision.Frame

/**
 * Created by Michael Ritchie on 7/6/18.
 */
class StreamingDetector private constructor() : Detector<Stream>() {
    init {
    }
    override fun detect(frame: Frame): SparseArray<Stream> {
        val bytes = frame.grayscaleImageData?.array() ?: return SparseArray()
        val stream = Stream().apply {
            byteArray = bytes
            width = frame.metadata.width
            height = frame.metadata.height
        }
        return SparseArray<Stream>().apply { put(0, stream) }
    }
    class Builder() {
        fun build(): StreamingDetector {
            return StreamingDetector()
        }
    }
}