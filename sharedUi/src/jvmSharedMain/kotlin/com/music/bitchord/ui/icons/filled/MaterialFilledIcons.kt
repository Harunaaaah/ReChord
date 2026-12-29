/*
 * Material Design icon vectors extracted from AndroidX Compose Material Icons
 * (Apache License 2.0) so ReChord avoids bundling material-icons-extended.
 */
package com.music.bitchord.ui.icons.filled

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import com.music.bitchord.ui.icons.materialPath
import com.music.bitchord.ui.icons.materialVector

private var _graphicEq: ImageVector? = null

val Icons.Filled.GraphicEq: ImageVector
    get() = _graphicEq ?: materialVector(
        name = "Filled.GraphicEq",
    ) {
        materialPath("M7,18 h2 L9,6 L7,6 v12 Z M11,22 h2 L13,2 h-2 v20 Z M3,14 h2 v-4 L3,10 v4 Z M15,18 h2 L17,6 h-2 v12 Z M19,10 v4 h2 v-4 h-2 Z")
    }.also { _graphicEq = it }

private var _restartAlt: ImageVector? = null

val Icons.Filled.RestartAlt: ImageVector
    get() = _restartAlt ?: materialVector(
        name = "Filled.RestartAlt",
    ) {
        materialPath("M12,5 V2 L8,6 l4,4 V7 c3.31,0 6,2.69 6,6 c0,2.97 -2.17,5.43 -5,5.91 v2.02 c3.95,-0.49 7,-3.85 7,-7.93 C20,8.58 16.42,5 12,5 Z")
        materialPath("M6,13 c0,-1.65 0.67,-3.15 1.76,-4.24 L6.34,7.34 C4.9,8.79 4,10.79 4,13 c0,4.08 3.05,7.44 7,7.93 v-2.02 C8.17,18.43 6,15.97 6,13 Z")
    }.also { _restartAlt = it }

private var _tune: ImageVector? = null

val Icons.Filled.Tune: ImageVector
    get() = _tune ?: materialVector(
        name = "Filled.Tune",
    ) {
        materialPath("M3,17 v2 h6 v-2 L3,17 Z M3,5 v2 h10 L13,5 L3,5 Z M13,21 v-2 h8 v-2 h-8 v-2 h-2 v6 h2 Z M7,9 v2 L3,11 v2 h4 v2 h2 L9,9 L7,9 Z M21,13 v-2 L11,11 v2 h10 Z M15,9 h2 L17,7 h4 L21,5 h-4 L17,3 h-2 v6 Z")
    }.also { _tune = it }
