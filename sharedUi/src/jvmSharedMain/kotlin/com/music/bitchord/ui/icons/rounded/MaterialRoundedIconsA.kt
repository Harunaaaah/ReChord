/*
 * Material Design icon vectors extracted from AndroidX Compose Material Icons
 * (Apache License 2.0) so ReChord avoids bundling material-icons-extended.
 */
package com.music.bitchord.ui.icons.rounded

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import com.music.bitchord.ui.icons.materialPath
import com.music.bitchord.ui.icons.materialVector

private var _album: ImageVector? = null

val Icons.Rounded.Album: ImageVector
    get() = _album ?: materialVector(
        name = "Rounded.Album",
    ) {
        materialPath("M12,2 C6.48,2 2,6.48 2,12 s4.48,10 10,10 s10,-4.48 10,-10 S17.52,2 12,2 Z M12,16.5 c-2.49,0 -4.5,-2.01 -4.5,-4.5 S9.51,7.5 12,7.5 s4.5,2.01 4.5,4.5 s-2.01,4.5 -4.5,4.5 Z M12,11 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z")
    }.also { _album = it }

private var _animation: ImageVector? = null

val Icons.Rounded.Animation: ImageVector
    get() = _animation ?: materialVector(
        name = "Rounded.Animation",
    ) {
        materialPath("M15,2 c-2.71,0 -5.05,1.54 -6.22,3.78 c-1.28,0.67 -2.34,1.72 -3,3 C3.54,9.95 2,12.29 2,15 c0,3.87 3.13,7 7,7 c2.71,0 5.05,-1.54 6.22,-3.78 c1.28,-0.67 2.34,-1.72 3,-3 C20.46,14.05 22,11.71 22,9 C22,5.13 18.87,2 15,2 Z M9,20 c-2.76,0 -5,-2.24 -5,-5 c0,-1.12 0.37,-2.16 1,-3 c0,3.87 3.13,7 7,7 C11.16,19.63 10.12,20 9,20 Z M12,17 c-2.76,0 -5,-2.24 -5,-5 c0,-1.12 0.37,-2.16 1,-3 c0,3.86 3.13,6.99 7,7 C14.16,16.63 13.12,17 12,17 Z M16.7,13.7 C16.17,13.89 15.6,14 15,14 c-2.76,0 -5,-2.24 -5,-5 c0,-0.6 0.11,-1.17 0.3,-1.7 C10.83,7.11 11.4,7 12,7 c2.76,0 5,2.24 5,5 C17,12.6 16.89,13.17 16.7,13.7 Z M19,12 c0,-3.86 -3.13,-6.99 -7,-7 c0.84,-0.63 1.87,-1 3,-1 c2.76,0 5,2.24 5,5 C20,10.12 19.63,11.16 19,12 Z")
    }.also { _animation = it }

private var _apps: ImageVector? = null

val Icons.Rounded.Apps: ImageVector
    get() = _apps ?: materialVector(
        name = "Rounded.Apps",
    ) {
        materialPath("M4,8 h4 L8,4 L4,4 v4 Z M10,20 h4 v-4 h-4 v4 Z M4,20 h4 v-4 L4,16 v4 Z M4,14 h4 v-4 L4,10 v4 Z M10,14 h4 v-4 h-4 v4 Z M16,4 v4 h4 L20,4 h-4 Z M10,8 h4 L14,4 h-4 v4 Z M16,14 h4 v-4 h-4 v4 Z M16,20 h4 v-4 h-4 v4 Z")
    }.also { _apps = it }

private var _arrowDownward: ImageVector? = null

val Icons.Rounded.ArrowDownward: ImageVector
    get() = _arrowDownward ?: materialVector(
        name = "Rounded.ArrowDownward",
    ) {
        materialPath("M11,5 v11.17 l-4.88,-4.88 c-0.39,-0.39 -1.03,-0.39 -1.42,0 c-0.39,0.39 -0.39,1.02 0,1.41 l6.59,6.59 c0.39,0.39 1.02,0.39 1.41,0 l6.59,-6.59 c0.39,-0.39 0.39,-1.02 0,-1.41 c-0.39,-0.39 -1.02,-0.39 -1.41,0 L13,16.17 V5 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 Z")
    }.also { _arrowDownward = it }

private var _audioFile: ImageVector? = null

val Icons.Rounded.AudioFile: ImageVector
    get() = _audioFile ?: materialVector(
        name = "Rounded.AudioFile",
    ) {
        materialPath("M19.41,7.41 l-4.83,-4.83 C14.21,2.21 13.7,2 13.17,2 H6 C4.9,2 4.01,2.9 4.01,4 L4,20 c0,1.1 0.89,2 1.99,2 H18 c1.1,0 2,-0.9 2,-2 V8.83 C20,8.3 19.79,7.79 19.41,7.41 Z M15,13 h-2 v3.61 c0,1.28 -1,2.41 -2.28,2.39 c-1.44,-0.02 -2.56,-1.39 -2.13,-2.91 c0.21,-0.72 0.8,-1.31 1.53,-1.51 c0.7,-0.19 1.36,-0.05 1.88,0.29 V12 c0,-0.55 0.45,-1 1,-1 h2 c0.55,0 1,0.45 1,1 C16,12.55 15.55,13 15,13 Z M14,9 c-0.55,0 -1,-0.45 -1,-1 V3.5 L18.5,9 H14 Z")
    }.also { _audioFile = it }

private var _autoAwesome: ImageVector? = null

val Icons.Rounded.AutoAwesome: ImageVector
    get() = _autoAwesome ?: materialVector(
        name = "Rounded.AutoAwesome",
    ) {
        materialPath("M19.46,8 l0.79,-1.75 L22,5.46 c0.39,-0.18 0.39,-0.73 0,-0.91 l-1.75,-0.79 L19.46,2 c-0.18,-0.39 -0.73,-0.39 -0.91,0 l-0.79,1.75 L16,4.54 c-0.39,0.18 -0.39,0.73 0,0.91 l1.75,0.79 L18.54,8 C18.72,8.39 19.28,8.39 19.46,8 Z M11.5,9.5 L9.91,6 C9.56,5.22 8.44,5.22 8.09,6 L6.5,9.5 L3,11.09 c-0.78,0.36 -0.78,1.47 0,1.82 l3.5,1.59 L8.09,18 c0.36,0.78 1.47,0.78 1.82,0 l1.59,-3.5 l3.5,-1.59 c0.78,-0.36 0.78,-1.47 0,-1.82 L11.5,9.5 Z M18.54,16 l-0.79,1.75 L16,18.54 c-0.39,0.18 -0.39,0.73 0,0.91 l1.75,0.79 L18.54,22 c0.18,0.39 0.73,0.39 0.91,0 l0.79,-1.75 L22,19.46 c0.39,-0.18 0.39,-0.73 0,-0.91 l-1.75,-0.79 L19.46,16 C19.28,15.61 18.72,15.61 18.54,16 Z")
    }.also { _autoAwesome = it }

private var _barChart: ImageVector? = null

val Icons.Rounded.BarChart: ImageVector
    get() = _barChart ?: materialVector(
        name = "Rounded.BarChart",
    ) {
        materialPath("M6,20 L6,20 c1.1,0 2,-0.9 2,-2 v-7 c0,-1.1 -0.9,-2 -2,-2 h0 c-1.1,0 -2,0.9 -2,2 v7 C4,19.1 4.9,20 6,20 Z")
        materialPath("M16,15 v3 c0,1.1 0.9,2 2,2 h0 c1.1,0 2,-0.9 2,-2 v-3 c0,-1.1 -0.9,-2 -2,-2 h0 C16.9,13 16,13.9 16,15 Z")
        materialPath("M12,20 L12,20 c1.1,0 2,-0.9 2,-2 V6 c0,-1.1 -0.9,-2 -2,-2 h0 c-1.1,0 -2,0.9 -2,2 v12 C10,19.1 10.9,20 12,20 Z")
    }.also { _barChart = it }

private var _batteryChargingFull: ImageVector? = null

val Icons.Rounded.BatteryChargingFull: ImageVector
    get() = _batteryChargingFull ?: materialVector(
        name = "Rounded.BatteryChargingFull",
    ) {
        materialPath("M15.67,4 L14,4 L14,3 c0,-0.55 -0.45,-1 -1,-1 h-2 c-0.55,0 -1,0.45 -1,1 v1 L8.33,4 C7.6,4 7,4.6 7,5.33 v15.33 C7,21.4 7.6,22 8.34,22 h7.32 c0.74,0 1.34,-0.6 1.34,-1.33 L17,5.33 C17,4.6 16.4,4 15.67,4 Z M14.61,13.24 l-2.67,5 c-0.24,0.45 -0.94,0.28 -0.94,-0.24 v-3.5 L9.83,14.5 c-0.38,0 -0.62,-0.4 -0.44,-0.74 l2.67,-5 c0.24,-0.45 0.94,-0.28 0.94,0.24 v3.5 h1.17 c0.37,0 0.62,0.4 0.44,0.74 Z")
    }.also { _batteryChargingFull = it }

private var _bluetooth: ImageVector? = null

val Icons.Rounded.Bluetooth: ImageVector
    get() = _bluetooth ?: materialVector(
        name = "Rounded.Bluetooth",
    ) {
        materialPath("M17,7 l-4.29,-4.29 c-0.63,-0.63 -1.71,-0.19 -1.71,0.7 v6.18 L7.11,5.7 c-0.39,-0.39 -1.02,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.02 0,1.41 L10.59,12 L5.7,16.89 c-0.39,0.39 -0.39,1.02 0,1.41 c0.39,0.39 1.02,0.39 1.41,0 L11,14.41 v6.18 c0,0.89 1.08,1.34 1.71,0.71 L17,17 c0.39,-0.39 0.39,-1.02 0,-1.41 L13.41,12 L17,8.42 c0.39,-0.39 0.39,-1.03 0,-1.42 Z M13,5.83 l1.88,1.88 L13,9.59 L13,5.83 Z M14.88,16.29 L13,18.17 v-3.76 l1.88,1.88 Z")
    }.also { _bluetooth = it }

private var _blurOff: ImageVector? = null

val Icons.Rounded.BlurOff: ImageVector
    get() = _blurOff ?: materialVector(
        name = "Rounded.BlurOff",
    ) {
        materialPath("M14,6 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M13.8,11.48 l0.2,0.02 c0.83,0 1.5,-0.67 1.5,-1.5 s-0.67,-1.5 -1.5,-1.5 s-1.5,0.67 -1.5,1.5 l0.02,0.2 c0.09,0.67 0.61,1.19 1.28,1.28 Z M14,3.5 c0.28,0 0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 s-0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 Z M10,3.5 c0.28,0 0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 s-0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 Z")
        materialPath("M18,10 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M18,6 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M21,10.5 c0.28,0 0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 s-0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 Z")
        materialPath("M10,6 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M18,14 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M6,18 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M14,20.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M21,13.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M3,13.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z")
        materialPath("M10,18 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M3,9.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M10,20.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z")
        materialPath("M6,14 m-1,0 a1,1 0 1,1 2,0 a1,1 0 1,1 -2,0")
        materialPath("M3.21,4.56 c-0.39,0.39 -0.39,1.02 0,1.41 l3.07,3.07 L6,9 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 c0,-0.1 -0.03,-0.19 -0.06,-0.28 l2.81,2.81 c-0.71,0.11 -1.25,0.73 -1.25,1.47 c0,0.83 0.67,1.5 1.5,1.5 c0.74,0 1.36,-0.54 1.47,-1.25 l2.81,2.81 c-0.09,-0.03 -0.18,-0.06 -0.28,-0.06 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 c0,-0.1 -0.03,-0.19 -0.06,-0.28 l3.08,3.07 c0.39,0.39 1.02,0.39 1.41,0 c0.39,-0.39 0.39,-1.02 0,-1.42 L4.62,4.56 c-0.39,-0.39 -1.02,-0.39 -1.41,0 Z")
    }.also { _blurOff = it }

private var _blurOn: ImageVector? = null

val Icons.Rounded.BlurOn: ImageVector
    get() = _blurOn ?: materialVector(
        name = "Rounded.BlurOn",
    ) {
        materialPath("M6,13 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M6,17 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M6,9 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M3,9.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M6,5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M21,10.5 c0.28,0 0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 s-0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 Z M14,7 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 s-1,0.45 -1,1 s0.45,1 1,1 Z M14,3.5 c0.28,0 0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 s-0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 Z M3,13.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M10,20.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M10,3.5 c0.28,0 0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 s-0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 Z M10,7 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 s-1,0.45 -1,1 s0.45,1 1,1 Z M10,12.5 c-0.83,0 -1.5,0.67 -1.5,1.5 s0.67,1.5 1.5,1.5 s1.5,-0.67 1.5,-1.5 s-0.67,-1.5 -1.5,-1.5 Z M18,13 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M18,17 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M18,9 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M18,5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M21,13.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M14,17 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M14,20.5 c-0.28,0 -0.5,0.22 -0.5,0.5 s0.22,0.5 0.5,0.5 s0.5,-0.22 0.5,-0.5 s-0.22,-0.5 -0.5,-0.5 Z M10,8.5 c-0.83,0 -1.5,0.67 -1.5,1.5 s0.67,1.5 1.5,1.5 s1.5,-0.67 1.5,-1.5 s-0.67,-1.5 -1.5,-1.5 Z M10,17 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 s1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M14,12.5 c-0.83,0 -1.5,0.67 -1.5,1.5 s0.67,1.5 1.5,1.5 s1.5,-0.67 1.5,-1.5 s-0.67,-1.5 -1.5,-1.5 Z M14,8.5 c-0.83,0 -1.5,0.67 -1.5,1.5 s0.67,1.5 1.5,1.5 s1.5,-0.67 1.5,-1.5 s-0.67,-1.5 -1.5,-1.5 Z")
    }.also { _blurOn = it }

private var _bookmarkAdd: ImageVector? = null

val Icons.Rounded.BookmarkAdd: ImageVector
    get() = _bookmarkAdd ?: materialVector(
        name = "Rounded.BookmarkAdd",
    ) {
        materialPath("M21,6 c0,0.55 -0.45,1 -1,1 h-1 v1 c0,0.55 -0.45,1 -1,1 s-1,-0.45 -1,-1 V7 h-1 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 h1 V4 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 v1 h1 C20.55,5 21,5.45 21,6 Z M19,19.48 c0,0.72 -0.73,1.2 -1.39,0.92 L12,18 l-5.61,2.4 C5.73,20.69 5,20.2 5,19.48 V5 c0,-1.1 0.9,-2 2,-2 l7,0 c-0.63,0.84 -1,1.87 -1,3 c0,2.76 2.24,5 5,5 c0.34,0 0.68,-0.03 1,-0.1 V19.48 Z")
    }.also { _bookmarkAdd = it }

private var _brightness4: ImageVector? = null

val Icons.Rounded.Brightness4: ImageVector
    get() = _brightness4 ?: materialVector(
        name = "Rounded.Brightness4",
    ) {
        materialPath("M22.6,11.29 L20,8.69 V5 c0,-0.55 -0.45,-1 -1,-1 h-3.69 l-2.6,-2.6 c-0.39,-0.39 -1.02,-0.39 -1.41,0 L8.69,4 H5 C4.45,4 4,4.45 4,5 v3.69 l-2.6,2.6 c-0.39,0.39 -0.39,1.02 0,1.41 L4,15.3 V19 c0,0.55 0.45,1 1,1 h3.69 l2.6,2.6 c0.39,0.39 1.02,0.39 1.41,0 l2.6,-2.6 H19 c0.55,0 1,-0.45 1,-1 v-3.69 l2.6,-2.6 C22.99,12.32 22.99,11.68 22.6,11.29 Z M17.92,12.98 c-0.34,2.12 -1.85,3.94 -3.88,4.66 c-1.21,0.43 -2.41,0.45 -3.5,0.18 c-0.41,-0.1 -0.48,-0.65 -0.13,-0.9 C11.98,15.84 13,14.04 13,12 s-1.02,-3.84 -2.58,-4.92 c-0.35,-0.24 -0.29,-0.79 0.13,-0.9 c1.09,-0.27 2.29,-0.25 3.5,0.18 c2.02,0.72 3.54,2.54 3.88,4.66 C17.98,11.35 18,11.68 18,12 C17.99,12.32 17.97,12.65 17.92,12.98 Z")
    }.also { _brightness4 = it }

private var _cached: ImageVector? = null

val Icons.Rounded.Cached: ImageVector
    get() = _cached ?: materialVector(
        name = "Rounded.Cached",
    ) {
        materialPath("M18.65,8.35 l-2.79,2.79 c-0.32,0.32 -0.1,0.86 0.35,0.86 H18 c0,3.31 -2.69,6 -6,6 c-0.79,0 -1.56,-0.15 -2.25,-0.44 c-0.36,-0.15 -0.77,-0.04 -1.04,0.23 c-0.51,0.51 -0.33,1.37 0.34,1.64 c0.91,0.37 1.91,0.57 2.95,0.57 c4.42,0 8,-3.58 8,-8 h1.79 c0.45,0 0.67,-0.54 0.35,-0.85 l-2.79,-2.79 c-0.19,-0.2 -0.51,-0.2 -0.7,-0.01 Z M6,12 c0,-3.31 2.69,-6 6,-6 c0.79,0 1.56,0.15 2.25,0.44 c0.36,0.15 0.77,0.04 1.04,-0.23 c0.51,-0.51 0.33,-1.37 -0.34,-1.64 C14.04,4.2 13.04,4 12,4 c-4.42,0 -8,3.58 -8,8 H2.21 c-0.45,0 -0.67,0.54 -0.35,0.85 l2.79,2.79 c0.2,0.2 0.51,0.2 0.71,0 l2.79,-2.79 c0.31,-0.31 0.09,-0.85 -0.36,-0.85 H6 Z")
    }.also { _cached = it }

private var _calendarToday: ImageVector? = null

val Icons.Rounded.CalendarToday: ImageVector
    get() = _calendarToday ?: materialVector(
        name = "Rounded.CalendarToday",
    ) {
        materialPath("M20,3 h-1 L19,2 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v1 L7,3 L7,2 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v1 L4,3 c-1.1,0 -2,0.9 -2,2 v16 c0,1.1 0.9,2 2,2 h16 c1.1,0 2,-0.9 2,-2 L22,5 c0,-1.1 -0.9,-2 -2,-2 Z M19,21 L5,21 c-0.55,0 -1,-0.45 -1,-1 L4,8 h16 v12 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _calendarToday = it }

private var _cast: ImageVector? = null

val Icons.Rounded.Cast: ImageVector
    get() = _cast ?: materialVector(
        name = "Rounded.Cast",
    ) {
        materialPath("M21,3 L3,3 c-1.1,0 -2,0.9 -2,2 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 L3,6 c0,-0.55 0.45,-1 1,-1 h16 c0.55,0 1,0.45 1,1 v12 c0,0.55 -0.45,1 -1,1 h-5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h6 c1.1,0 2,-0.9 2,-2 L23,5 c0,-1.1 -0.9,-2 -2,-2 Z M2.14,14.09 c-0.6,-0.1 -1.14,0.39 -1.14,1 c0,0.49 0.36,0.9 0.85,0.98 c2.08,0.36 3.72,2 4.08,4.08 c0.08,0.49 0.49,0.85 0.98,0.85 c0.61,0 1.09,-0.54 1,-1.14 c-0.48,-2.96 -2.82,-5.29 -5.77,-5.77 Z M1,18 v3 h3 c0,-1.66 -1.34,-3 -3,-3 Z M2.1,10.05 c-0.59,-0.05 -1.1,0.41 -1.1,1 c0,0.51 0.38,0.94 0.88,0.99 c4.27,0.41 7.67,3.81 8.08,8.08 c0.05,0.5 0.48,0.87 0.99,0.87 c0.6,0 1.06,-0.52 1,-1.11 c-0.53,-5.19 -4.66,-9.31 -9.85,-9.83 Z")
    }.also { _cast = it }

private var _castConnected: ImageVector? = null

val Icons.Rounded.CastConnected: ImageVector
    get() = _castConnected ?: materialVector(
        name = "Rounded.CastConnected",
    ) {
        materialPath("M19,16 L19,8 c0,-0.55 -0.45,-1 -1,-1 L6,7 c-0.55,0 -1,0.45 -1,1 v0.63 c3.96,1.28 7.09,4.41 8.37,8.37 L18,17 c0.55,0 1,-0.45 1,-1 Z M21,3 L3,3 c-1.1,0 -2,0.9 -2,2 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 L3,6 c0,-0.55 0.45,-1 1,-1 h16 c0.55,0 1,0.45 1,1 v12 c0,0.55 -0.45,1 -1,1 h-5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h6 c1.1,0 2,-0.9 2,-2 L23,5 c0,-1.1 -0.9,-2 -2,-2 Z M1,18 v3 h3 c0,-0.62 -0.19,-1.2 -0.51,-1.68 C2.95,18.52 2.04,18 1,18 Z M2.14,14.09 c-0.6,-0.1 -1.14,0.39 -1.14,1 c0,0.49 0.36,0.9 0.85,0.98 c2.08,0.36 3.72,2 4.08,4.08 c0.08,0.49 0.49,0.85 0.98,0.85 c0.61,0 1.09,-0.54 1,-1.14 c-0.48,-2.96 -2.82,-5.29 -5.77,-5.77 Z M2.1,10.05 c-0.59,-0.05 -1.1,0.41 -1.1,1 c0,0.51 0.38,0.94 0.88,0.99 c4.27,0.41 7.67,3.81 8.08,8.08 c0.05,0.5 0.48,0.87 0.99,0.87 c0.6,0 1.06,-0.52 1,-1.11 c-0.53,-5.19 -4.66,-9.31 -9.85,-9.83 Z")
    }.also { _castConnected = it }

private var _category: ImageVector? = null

val Icons.Rounded.Category: ImageVector
    get() = _category ?: materialVector(
        name = "Rounded.Category",
    ) {
        materialPath("M11.15,3.4 L7.43,9.48 c-0.41,0.66 0.07,1.52 0.85,1.52 h7.43 c0.78,0 1.26,-0.86 0.85,-1.52 L12.85,3.4 c-0.39,-0.64 -1.31,-0.64 -1.7,0 Z")
        materialPath("M17.5,17.5 m-4.5,0 a4.5,4.5 0 1,1 9,0 a4.5,4.5 0 1,1 -9,0")
        materialPath("M4,21.5 h6 c0.55,0 1,-0.45 1,-1 v-6 c0,-0.55 -0.45,-1 -1,-1 H4 c-0.55,0 -1,0.45 -1,1 v6 c0,0.55 0.45,1 1,1 Z")
    }.also { _category = it }

private var _chevronRight: ImageVector? = null

val Icons.Rounded.ChevronRight: ImageVector
    get() = _chevronRight ?: materialVector(
        name = "Rounded.ChevronRight",
    ) {
        materialPath("M9.29,6.71 c-0.39,0.39 -0.39,1.02 0,1.41 L13.17,12 l-3.88,3.88 c-0.39,0.39 -0.39,1.02 0,1.41 c0.39,0.39 1.02,0.39 1.41,0 l4.59,-4.59 c0.39,-0.39 0.39,-1.02 0,-1.41 L10.7,6.7 c-0.38,-0.38 -1.02,-0.38 -1.41,0.01 Z")
    }.also { _chevronRight = it }

private var _cloud: ImageVector? = null

val Icons.Rounded.Cloud: ImageVector
    get() = _cloud ?: materialVector(
        name = "Rounded.Cloud",
    ) {
        materialPath("M19.35,10.04 C18.67,6.59 15.64,4 12,4 C9.11,4 6.6,5.64 5.35,8.04 C2.34,8.36 0,10.91 0,14 c0,3.31 2.69,6 6,6 h13 c2.76,0 5,-2.24 5,-5 c0,-2.64 -2.05,-4.78 -4.65,-4.96 Z")
    }.also { _cloud = it }

private var _cloudDone: ImageVector? = null

val Icons.Rounded.CloudDone: ImageVector
    get() = _cloudDone ?: materialVector(
        name = "Rounded.CloudDone",
    ) {
        materialPath("M19.35,10.04 C18.67,6.59 15.64,4 12,4 C9.11,4 6.6,5.64 5.35,8.04 C2.34,8.36 0,10.91 0,14 c0,3.31 2.69,6 6,6 h13 c2.76,0 5,-2.24 5,-5 c0,-2.64 -2.05,-4.78 -4.65,-4.96 Z M10.71,16.29 c-0.39,0.39 -1.02,0.39 -1.41,0 L7.2,14.2 c-0.39,-0.39 -0.39,-1.02 0,-1.41 c0.39,-0.39 1.02,-0.39 1.41,0 L10,14.18 l4.48,-4.48 c0.39,-0.39 1.02,-0.39 1.41,0 c0.39,0.39 0.39,1.02 0,1.41 l-5.18,5.18 Z")
    }.also { _cloudDone = it }

private var _cloudOff: ImageVector? = null

val Icons.Rounded.CloudOff: ImageVector
    get() = _cloudOff ?: materialVector(
        name = "Rounded.CloudOff",
    ) {
        materialPath("M24,15 c0,-2.64 -2.05,-4.78 -4.65,-4.96 C18.67,6.59 15.64,4 12,4 c-1.33,0 -2.57,0.36 -3.65,0.97 l1.49,1.49 C10.51,6.17 11.23,6 12,6 c3.04,0 5.5,2.46 5.5,5.5 v0.5 H19 c1.66,0 3,1.34 3,3 c0,0.99 -0.48,1.85 -1.21,2.4 l1.41,1.41 c1.09,-0.92 1.8,-2.27 1.8,-3.81 Z M3.71,4.56 c-0.39,0.39 -0.39,1.02 0,1.41 l2.06,2.06 h-0.42 c-3.28,0.35 -5.76,3.34 -5.29,6.79 C0.46,17.84 3.19,20 6.22,20 h11.51 l1.29,1.29 c0.39,0.39 1.02,0.39 1.41,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L5.12,4.56 c-0.39,-0.39 -1.02,-0.39 -1.41,0 Z M6,18 c-2.21,0 -4,-1.79 -4,-4 s1.79,-4 4,-4 h1.73 l8,8 H6 Z")
    }.also { _cloudOff = it }

private var _contentCopy: ImageVector? = null

val Icons.Rounded.ContentCopy: ImageVector
    get() = _contentCopy ?: materialVector(
        name = "Rounded.ContentCopy",
    ) {
        materialPath("M15,20 H5 V7 c0,-0.55 -0.45,-1 -1,-1 h0 C3.45,6 3,6.45 3,7 v13 c0,1.1 0.9,2 2,2 h10 c0.55,0 1,-0.45 1,-1 v0 C16,20.45 15.55,20 15,20 Z M20,16 V4 c0,-1.1 -0.9,-2 -2,-2 H9 C7.9,2 7,2.9 7,4 v12 c0,1.1 0.9,2 2,2 h9 C19.1,18 20,17.1 20,16 Z M18,16 H9 V4 h9 V16 Z")
    }.also { _contentCopy = it }

private var _createNewFolder: ImageVector? = null

val Icons.Rounded.CreateNewFolder: ImageVector
    get() = _createNewFolder ?: materialVector(
        name = "Rounded.CreateNewFolder",
    ) {
        materialPath("M20,6 h-8 l-1.41,-1.41 C10.21,4.21 9.7,4 9.17,4 L4,4 c-1.11,0 -1.99,0.89 -1.99,2 L2,18 c0,1.11 0.89,2 2,2 h16 c1.1,0 2,-0.9 2,-2 L22,8 c0,-1.1 -0.9,-2 -2,-2 Z M18,14 h-2 v2 c0,0.55 -0.45,1 -1,1 s-1,-0.45 -1,-1 v-2 h-2 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 h2 v-2 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 v2 h2 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 Z")
    }.also { _createNewFolder = it }

private var _crop169: ImageVector? = null

val Icons.Rounded.Crop169: ImageVector
    get() = _crop169 ?: materialVector(
        name = "Rounded.Crop169",
    ) {
        materialPath("M19,7 H5 C3.9,7 3,7.9 3,9 v6 c0,1.1 0.9,2 2,2 h14 c1.1,0 2,-0.9 2,-2 V9 C21,7.9 20.1,7 19,7 Z M19,15 H5 V9 h14 V15 Z")
    }.also { _crop169 = it }

private var _cropSquare: ImageVector? = null

val Icons.Rounded.CropSquare: ImageVector
    get() = _cropSquare ?: materialVector(
        name = "Rounded.CropSquare",
    ) {
        materialPath("M18,4 L6,4 c-1.1,0 -2,0.9 -2,2 v12 c0,1.1 0.9,2 2,2 h12 c1.1,0 2,-0.9 2,-2 L20,6 c0,-1.1 -0.9,-2 -2,-2 Z M17,18 L7,18 c-0.55,0 -1,-0.45 -1,-1 L6,7 c0,-0.55 0.45,-1 1,-1 h10 c0.55,0 1,0.45 1,1 v10 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _cropSquare = it }

private var _deleteSweep: ImageVector? = null

val Icons.Rounded.DeleteSweep: ImageVector
    get() = _deleteSweep ?: materialVector(
        name = "Rounded.DeleteSweep",
    ) {
        materialPath("M16,16 h2 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 h-2 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M16,8 h5 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 h-5 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M16,12 h4 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 h-4 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M3,18 c0,1.1 0.9,2 2,2 h6 c1.1,0 2,-0.9 2,-2 L13,8 L3,8 v10 Z M13,5 h-2 l-0.71,-0.71 c-0.18,-0.18 -0.44,-0.29 -0.7,-0.29 L6.41,4 c-0.26,0 -0.52,0.11 -0.7,0.29 L5,5 L3,5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h10 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 Z")
    }.also { _deleteSweep = it }

private var _directionsCar: ImageVector? = null

val Icons.Rounded.DirectionsCar: ImageVector
    get() = _directionsCar ?: materialVector(
        name = "Rounded.DirectionsCar",
    ) {
        materialPath("M18.92,6.01 C18.72,5.42 18.16,5 17.5,5 h-11 c-0.66,0 -1.21,0.42 -1.42,1.01 l-1.97,5.67 c-0.07,0.21 -0.11,0.43 -0.11,0.66 v7.16 c0,0.83 0.67,1.5 1.5,1.5 S6,20.33 6,19.5 L6,19 h12 v0.5 c0,0.82 0.67,1.5 1.5,1.5 c0.82,0 1.5,-0.67 1.5,-1.5 v-7.16 c0,-0.22 -0.04,-0.45 -0.11,-0.66 l-1.97,-5.67 Z M6.5,16 c-0.83,0 -1.5,-0.67 -1.5,-1.5 S5.67,13 6.5,13 s1.5,0.67 1.5,1.5 S7.33,16 6.5,16 Z M17.5,16 c-0.83,0 -1.5,-0.67 -1.5,-1.5 s0.67,-1.5 1.5,-1.5 s1.5,0.67 1.5,1.5 s-0.67,1.5 -1.5,1.5 Z M5,11 l1.27,-3.82 c0.14,-0.4 0.52,-0.68 0.95,-0.68 h9.56 c0.43,0 0.81,0.28 0.95,0.68 L19,11 L5,11 Z")
    }.also { _directionsCar = it }

private var _dns: ImageVector? = null

val Icons.Rounded.Dns: ImageVector
    get() = _dns ?: materialVector(
        name = "Rounded.Dns",
    ) {
        materialPath("M19,13 H5 c-1.1,0 -2,0.9 -2,2 v4 c0,1.1 0.9,2 2,2 h14 c1.1,0 2,-0.9 2,-2 v-4 c0,-1.1 -0.9,-2 -2,-2 Z M7,19 c-1.1,0 -2,-0.9 -2,-2 s0.9,-2 2,-2 s2,0.9 2,2 s-0.9,2 -2,2 Z M19,3 H5 c-1.1,0 -2,0.9 -2,2 v4 c0,1.1 0.9,2 2,2 h14 c1.1,0 2,-0.9 2,-2 V5 c0,-1.1 -0.9,-2 -2,-2 Z M7,9 c-1.1,0 -2,-0.9 -2,-2 s0.9,-2 2,-2 s2,0.9 2,2 s-0.9,2 -2,2 Z")
    }.also { _dns = it }

private var _download: ImageVector? = null

val Icons.Rounded.Download: ImageVector
    get() = _download ?: materialVector(
        name = "Rounded.Download",
    ) {
        materialPath("M16.59,9 H15 V4 c0,-0.55 -0.45,-1 -1,-1 h-4 c-0.55,0 -1,0.45 -1,1 v5 H7.41 c-0.89,0 -1.34,1.08 -0.71,1.71 l4.59,4.59 c0.39,0.39 1.02,0.39 1.41,0 l4.59,-4.59 c0.63,-0.63 0.19,-1.71 -0.7,-1.71 Z M5,19 c0,0.55 0.45,1 1,1 h12 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H6 c-0.55,0 -1,0.45 -1,1 Z")
    }.also { _download = it }

private var _downloadDone: ImageVector? = null

val Icons.Rounded.DownloadDone: ImageVector
    get() = _downloadDone ?: materialVector(
        name = "Rounded.DownloadDone",
    ) {
        materialPath("M6,18 h12 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 L6,20 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M11.01,13.9 c-0.78,0.77 -2.04,0.77 -2.82,-0.01 L6,11.7 c-0.55,-0.55 -0.54,-1.44 0.03,-1.97 c0.54,-0.52 1.4,-0.5 1.92,0.02 L9.6,11.4 l6.43,-6.43 c0.54,-0.54 1.41,-0.54 1.95,0 l0.04,0.04 c0.54,0.54 0.54,1.42 -0.01,1.96 l-7,6.93 Z")
    }.also { _downloadDone = it }

private var _dragHandle: ImageVector? = null

val Icons.Rounded.DragHandle: ImageVector
    get() = _dragHandle ?: materialVector(
        name = "Rounded.DragHandle",
    ) {
        materialPath("M19,9 H5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h14 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M5,15 h14 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H5 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z")
    }.also { _dragHandle = it }

private var _draw: ImageVector? = null

val Icons.Rounded.Draw: ImageVector
    get() = _draw ?: materialVector(
        name = "Rounded.Draw",
    ) {
        materialPath("M18.85,10.39 l1.06,-1.06 c0.78,-0.78 0.78,-2.05 0,-2.83 L18.5,5.09 c-0.78,-0.78 -2.05,-0.78 -2.83,0 l-1.06,1.06 L18.85,10.39 Z M13.19,7.56 l-9.05,9.05 C4.05,16.7 4,16.83 4,16.96 v3.54 C4,20.78 4.22,21 4.5,21 h3.54 c0.13,0 0.26,-0.05 0.35,-0.15 l9.05,-9.05 L13.19,7.56 Z M19,17.5 c0,2.19 -2.54,3.5 -5,3.5 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 c1.54,0 3,-0.73 3,-1.5 c0,-0.47 -0.48,-0.87 -1.23,-1.2 l1.48,-1.48 C18.32,15.45 19,16.29 19,17.5 Z M4.58,13.35 C3.61,12.79 3,12.06 3,11 c0,-1.8 1.89,-2.63 3.56,-3.36 C7.59,7.18 9,6.56 9,6 c0,-0.41 -0.78,-1 -2,-1 C5.74,5 5.2,5.61 5.17,5.64 C4.82,6.05 4.19,6.1 3.77,5.76 C3.36,5.42 3.28,4.81 3.62,4.38 C3.73,4.24 4.76,3 7,3 c2.24,0 4,1.32 4,3 c0,1.87 -1.93,2.72 -3.64,3.47 C6.42,9.88 5,10.5 5,11 c0,0.31 0.43,0.6 1.07,0.86 L4.58,13.35 Z")
    }.also { _draw = it }

private var _earbuds: ImageVector? = null

val Icons.Rounded.Earbuds: ImageVector
    get() = _earbuds ?: materialVector(
        name = "Rounded.Earbuds",
    ) {
        materialPath("M6.2,3.01 C4.44,2.89 3,4.42 3,6.19 L3,16 c0,2.76 2.24,5 5,5 h0 c2.76,0 5,-2.24 5,-5 V8 c0,-1.66 1.34,-3 3,-3 h0 c1.66,0 3,1.34 3,3 v7 l-0.83,0 c-1.61,0 -3.06,1.18 -3.17,2.79 c-0.12,1.69 1.16,3.1 2.8,3.21 c1.76,0.12 3.2,-1.42 3.2,-3.18 L21,8 c0,-2.76 -2.24,-5 -5,-5 h0 c-2.76,0 -5,2.24 -5,5 v8 c0,1.66 -1.34,3 -3,3 l0,0 c-1.66,0 -3,-1.34 -3,-3 V9 l0.83,0 C7.44,9 8.89,7.82 9,6.21 C9.11,4.53 7.83,3.11 6.2,3.01 Z")
    }.also { _earbuds = it }

private var _equalizer: ImageVector? = null

val Icons.Rounded.Equalizer: ImageVector
    get() = _equalizer ?: materialVector(
        name = "Rounded.Equalizer",
    ) {
        materialPath("M12,20 c1.1,0 2,-0.9 2,-2 L14,6 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 v12 c0,1.1 0.9,2 2,2 Z M6,20 c1.1,0 2,-0.9 2,-2 v-4 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 v4 c0,1.1 0.9,2 2,2 Z M16,11 v7 c0,1.1 0.9,2 2,2 s2,-0.9 2,-2 v-7 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 Z")
    }.also { _equalizer = it }

private var _errorOutline: ImageVector? = null

val Icons.Rounded.ErrorOutline: ImageVector
    get() = _errorOutline ?: materialVector(
        name = "Rounded.ErrorOutline",
    ) {
        materialPath("M12,7 c0.55,0 1,0.45 1,1 v4 c0,0.55 -0.45,1 -1,1 s-1,-0.45 -1,-1 L11,8 c0,-0.55 0.45,-1 1,-1 Z M11.99,2 C6.47,2 2,6.48 2,12 s4.47,10 9.99,10 C17.52,22 22,17.52 22,12 S17.52,2 11.99,2 Z M12,20 c-4.42,0 -8,-3.58 -8,-8 s3.58,-8 8,-8 s8,3.58 8,8 s-3.58,8 -8,8 Z M13,17 h-2 v-2 h2 v2 Z")
    }.also { _errorOutline = it }

private var _expandLess: ImageVector? = null

val Icons.Rounded.ExpandLess: ImageVector
    get() = _expandLess ?: materialVector(
        name = "Rounded.ExpandLess",
    ) {
        materialPath("M11.29,8.71 L6.7,13.3 c-0.39,0.39 -0.39,1.02 0,1.41 c0.39,0.39 1.02,0.39 1.41,0 L12,10.83 l3.88,3.88 c0.39,0.39 1.02,0.39 1.41,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L12.7,8.71 c-0.38,-0.39 -1.02,-0.39 -1.41,0 Z")
    }.also { _expandLess = it }

private var _expandMore: ImageVector? = null

val Icons.Rounded.ExpandMore: ImageVector
    get() = _expandMore ?: materialVector(
        name = "Rounded.ExpandMore",
    ) {
        materialPath("M15.88,9.29 L12,13.17 L8.12,9.29 c-0.39,-0.39 -1.02,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.02 0,1.41 l4.59,4.59 c0.39,0.39 1.02,0.39 1.41,0 l4.59,-4.59 c0.39,-0.39 0.39,-1.02 0,-1.41 c-0.39,-0.38 -1.03,-0.39 -1.42,0 Z")
    }.also { _expandMore = it }

private var _extension: ImageVector? = null

val Icons.Rounded.Extension: ImageVector
    get() = _extension ?: materialVector(
        name = "Rounded.Extension",
    ) {
        materialPath("M20.5,11 H19 V7 c0,-1.1 -0.9,-2 -2,-2 h-4 V3.5 C13,2.12 11.88,1 10.5,1 S8,2.12 8,3.5 V5 H4 c-1.1,0 -1.99,0.9 -1.99,2 v3.8 H3.5 c1.49,0 2.7,1.21 2.7,2.7 s-1.21,2.7 -2.7,2.7 H2 V20 c0,1.1 0.9,2 2,2 h3.8 v-1.5 c0,-1.49 1.21,-2.7 2.7,-2.7 s2.7,1.21 2.7,2.7 V22 H17 c1.1,0 2,-0.9 2,-2 v-4 h1.5 c1.38,0 2.5,-1.12 2.5,-2.5 S21.88,11 20.5,11 Z")
    }.also { _extension = it }

private var _fileDownload: ImageVector? = null

val Icons.Rounded.FileDownload: ImageVector
    get() = _fileDownload ?: materialVector(
        name = "Rounded.FileDownload",
    ) {
        materialPath("M16.59,9 H15 V4 c0,-0.55 -0.45,-1 -1,-1 h-4 C9.45,3 9,3.45 9,4 v5 H7.41 c-0.89,0 -1.34,1.08 -0.71,1.71 l4.59,4.59 c0.39,0.39 1.02,0.39 1.41,0 l4.59,-4.59 C17.92,10.08 17.48,9 16.59,9 Z M5,19 c0,0.55 0.45,1 1,1 h12 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H6 C5.45,18 5,18.45 5,19 Z")
    }.also { _fileDownload = it }

private var _fileDownloadOff: ImageVector? = null

val Icons.Rounded.FileDownloadOff: ImageVector
    get() = _fileDownloadOff ?: materialVector(
        name = "Rounded.FileDownloadOff",
    ) {
        materialPath("M9,6.17 V4 c0,-0.55 0.45,-1 1,-1 h4 c0.55,0 1,0.45 1,1 v5 h1.59 c0.89,0 1.33,1.08 0.7,1.71 l-1.88,1.88 L9,6.17 Z M20.49,20.49 L3.51,3.51 c-0.39,-0.39 -1.02,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.02 0,1.41 l4.5,4.5 c-0.26,0.37 -0.28,0.91 0.1,1.28 l4.59,4.59 c0.35,0.35 0.88,0.37 1.27,0.09 L15.17,18 H6 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h11.17 l1.9,1.9 c0.39,0.39 1.02,0.39 1.41,0 C20.88,21.51 20.88,20.88 20.49,20.49 Z")
    }.also { _fileDownloadOff = it }

private var _fileUpload: ImageVector? = null

val Icons.Rounded.FileUpload: ImageVector
    get() = _fileUpload ?: materialVector(
        name = "Rounded.FileUpload",
    ) {
        materialPath("M7.4,10 h1.59 v5 c0,0.55 0.45,1 1,1 h4 c0.55,0 1,-0.45 1,-1 v-5 h1.59 c0.89,0 1.34,-1.08 0.71,-1.71 L12.7,3.7 c-0.39,-0.39 -1.02,-0.39 -1.41,0 L6.7,8.29 C6.07,8.92 6.51,10 7.4,10 Z M5,19 c0,0.55 0.45,1 1,1 h12 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H6 C5.45,18 5,18.45 5,19 Z")
    }.also { _fileUpload = it }

private var _filterAlt: ImageVector? = null

val Icons.Rounded.FilterAlt: ImageVector
    get() = _filterAlt ?: materialVector(
        name = "Rounded.FilterAlt",
    ) {
        materialPath("M4.25,5.61 C6.57,8.59 10,13 10,13 v5 c0,1.1 0.9,2 2,2 h0 c1.1,0 2,-0.9 2,-2 v-5 c0,0 3.43,-4.41 5.75,-7.39 C20.26,4.95 19.79,4 18.95,4 H5.04 C4.21,4 3.74,4.95 4.25,5.61 Z")
    }.also { _filterAlt = it }

private var _folder: ImageVector? = null

val Icons.Rounded.Folder: ImageVector
    get() = _folder ?: materialVector(
        name = "Rounded.Folder",
    ) {
        materialPath("M10.59,4.59 C10.21,4.21 9.7,4 9.17,4 H4 c-1.1,0 -1.99,0.9 -1.99,2 L2,18 c0,1.1 0.9,2 2,2 h16 c1.1,0 2,-0.9 2,-2 V8 c0,-1.1 -0.9,-2 -2,-2 h-8 l-1.41,-1.41 Z")
    }.also { _folder = it }

private var _folderOpen: ImageVector? = null

val Icons.Rounded.FolderOpen: ImageVector
    get() = _folderOpen ?: materialVector(
        name = "Rounded.FolderOpen",
    ) {
        materialPath("M20,6 h-8 l-1.41,-1.41 C10.21,4.21 9.7,4 9.17,4 L4,4 c-1.1,0 -1.99,0.9 -1.99,2 L2,18 c0,1.1 0.9,2 2,2 h16 c1.1,0 2,-0.9 2,-2 L22,8 c0,-1.1 -0.9,-2 -2,-2 Z M19,18 L5,18 c-0.55,0 -1,-0.45 -1,-1 L4,9 c0,-0.55 0.45,-1 1,-1 h14 c0.55,0 1,0.45 1,1 v8 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _folderOpen = it }

private var _fullscreen: ImageVector? = null

val Icons.Rounded.Fullscreen: ImageVector
    get() = _fullscreen ?: materialVector(
        name = "Rounded.Fullscreen",
    ) {
        materialPath("M6,14 c-0.55,0 -1,0.45 -1,1 v3 c0,0.55 0.45,1 1,1 h3 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L7,17 v-2 c0,-0.55 -0.45,-1 -1,-1 Z M6,10 c0.55,0 1,-0.45 1,-1 L7,7 h2 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L6,5 c-0.55,0 -1,0.45 -1,1 v3 c0,0.55 0.45,1 1,1 Z M17,17 h-2 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h3 c0.55,0 1,-0.45 1,-1 v-3 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v2 Z M14,6 c0,0.55 0.45,1 1,1 h2 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 L19,6 c0,-0.55 -0.45,-1 -1,-1 h-3 c-0.55,0 -1,0.45 -1,1 Z")
    }.also { _fullscreen = it }

private var _fullscreenExit: ImageVector? = null

val Icons.Rounded.FullscreenExit: ImageVector
    get() = _fullscreenExit ?: materialVector(
        name = "Rounded.FullscreenExit",
    ) {
        materialPath("M6,16 h2 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-3 c0,-0.55 -0.45,-1 -1,-1 L6,14 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z M8,8 L6,8 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h3 c0.55,0 1,-0.45 1,-1 L10,6 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v2 Z M15,19 c0.55,0 1,-0.45 1,-1 v-2 h2 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 h-3 c-0.55,0 -1,0.45 -1,1 v3 c0,0.55 0.45,1 1,1 Z M16,8 L16,6 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v3 c0,0.55 0.45,1 1,1 h3 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 h-2 Z")
    }.also { _fullscreenExit = it }

private var _gradient: ImageVector? = null

val Icons.Rounded.Gradient: ImageVector
    get() = _gradient ?: materialVector(
        name = "Rounded.Gradient",
    ) {
        materialPath("M11,9 h2 v2 h-2 L11,9 Z M9,11 h2 v2 L9,13 v-2 Z M13,11 h2 v2 h-2 v-2 Z M15,9 h2 v2 h-2 L15,9 Z M7,9 h2 v2 L7,11 L7,9 Z M19,3 L5,3 c-1.1,0 -2,0.9 -2,2 v14 c0,1.1 0.9,2 2,2 h14 c1.1,0 2,-0.9 2,-2 L21,5 c0,-1.1 -0.9,-2 -2,-2 Z M9,18 L7,18 v-2 h2 v2 Z M13,18 h-2 v-2 h2 v2 Z M17,18 h-2 v-2 h2 v2 Z M19,11 h-2 v2 h2 v2 h-2 v-2 h-2 v2 h-2 v-2 h-2 v2 L9,15 v-2 L7,13 v2 L5,15 v-2 h2 v-2 L5,11 L5,6 c0,-0.55 0.45,-1 1,-1 h12 c0.55,0 1,0.45 1,1 v5 Z")
    }.also { _gradient = it }

private var _graphicEq: ImageVector? = null

val Icons.Rounded.GraphicEq: ImageVector
    get() = _graphicEq ?: materialVector(
        name = "Rounded.GraphicEq",
    ) {
        materialPath("M8,18 c0.55,0 1,-0.45 1,-1 L9,7 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v10 c0,0.55 0.45,1 1,1 Z M12,22 c0.55,0 1,-0.45 1,-1 L13,3 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v18 c0,0.55 0.45,1 1,1 Z M4,14 c0.55,0 1,-0.45 1,-1 v-2 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v2 c0,0.55 0.45,1 1,1 Z M16,18 c0.55,0 1,-0.45 1,-1 L17,7 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v10 c0,0.55 0.45,1 1,1 Z M19,11 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-2 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 Z")
    }.also { _graphicEq = it }

private var _groups: ImageVector? = null

val Icons.Rounded.Groups: ImageVector
    get() = _groups ?: materialVector(
        name = "Rounded.Groups",
    ) {
        materialPath("M12,12.75 c1.63,0 3.07,0.39 4.24,0.9 c1.08,0.48 1.76,1.56 1.76,2.73 L18,17 c0,0.55 -0.45,1 -1,1 H7 c-0.55,0 -1,-0.45 -1,-1 l0,-0.61 c0,-1.18 0.68,-2.26 1.76,-2.73 C8.93,13.14 10.37,12.75 12,12.75 Z M4,13 c1.1,0 2,-0.9 2,-2 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 C2,12.1 2.9,13 4,13 Z M5.13,14.1 C4.76,14.04 4.39,14 4,14 c-0.99,0 -1.93,0.21 -2.78,0.58 C0.48,14.9 0,15.62 0,16.43 L0,17 c0,0.55 0.45,1 1,1 l3.5,0 v-1.61 C4.5,15.56 4.73,14.78 5.13,14.1 Z M20,13 c1.1,0 2,-0.9 2,-2 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 C18,12.1 18.9,13 20,13 Z M24,16.43 c0,-0.81 -0.48,-1.53 -1.22,-1.85 C21.93,14.21 20.99,14 20,14 c-0.39,0 -0.76,0.04 -1.13,0.1 c0.4,0.68 0.63,1.46 0.63,2.29 V18 l3.5,0 c0.55,0 1,-0.45 1,-1 L24,16.43 Z M12,6 c1.66,0 3,1.34 3,3 c0,1.66 -1.34,3 -3,3 s-3,-1.34 -3,-3 C9,7.34 10.34,6 12,6 Z")
    }.also { _groups = it }

private var _headphones: ImageVector? = null

val Icons.Rounded.Headphones: ImageVector
    get() = _headphones ?: materialVector(
        name = "Rounded.Headphones",
    ) {
        materialPath("M3,12 v7 c0,1.1 0.9,2 2,2 h2 c1.1,0 2,-0.9 2,-2 v-4 c0,-1.1 -0.9,-2 -2,-2 H5 v-1 c0,-3.87 3.13,-7 7,-7 s7,3.13 7,7 v1 h-2 c-1.1,0 -2,0.9 -2,2 v4 c0,1.1 0.9,2 2,2 h2 c1.1,0 2,-0.9 2,-2 v-7 c0,-4.97 -4.03,-9 -9,-9 S3,7.03 3,12 Z")
    }.also { _headphones = it }

private var _history: ImageVector? = null

val Icons.Rounded.History: ImageVector
    get() = _history ?: materialVector(
        name = "Rounded.History",
    ) {
        materialPath("M13.26,3 C8.17,2.86 4,6.95 4,12 L2.21,12 c-0.45,0 -0.67,0.54 -0.35,0.85 l2.79,2.8 c0.2,0.2 0.51,0.2 0.71,0 l2.79,-2.8 c0.31,-0.31 0.09,-0.85 -0.36,-0.85 L6,12 c0,-3.9 3.18,-7.05 7.1,-7 c3.72,0.05 6.85,3.18 6.9,6.9 c0.05,3.91 -3.1,7.1 -7,7.1 c-1.61,0 -3.1,-0.55 -4.28,-1.48 c-0.4,-0.31 -0.96,-0.28 -1.32,0.08 c-0.42,0.42 -0.39,1.13 0.08,1.49 C9,20.29 10.91,21 13,21 c5.05,0 9.14,-4.17 9,-9.26 c-0.13,-4.69 -4.05,-8.61 -8.74,-8.74 Z M12.75,8 c-0.41,0 -0.75,0.34 -0.75,0.75 v3.68 c0,0.35 0.19,0.68 0.49,0.86 l3.12,1.85 c0.36,0.21 0.82,0.09 1.03,-0.26 c0.21,-0.36 0.09,-0.82 -0.26,-1.03 l-2.88,-1.71 v-3.4 c0,-0.4 -0.34,-0.74 -0.75,-0.74 Z")
    }.also { _history = it }

private var _image: ImageVector? = null

val Icons.Rounded.Image: ImageVector
    get() = _image ?: materialVector(
        name = "Rounded.Image",
    ) {
        materialPath("M21,19 V5 c0,-1.1 -0.9,-2 -2,-2 H5 c-1.1,0 -2,0.9 -2,2 v14 c0,1.1 0.9,2 2,2 h14 c1.1,0 2,-0.9 2,-2 Z M8.9,13.98 l2.1,2.53 l3.1,-3.99 c0.2,-0.26 0.6,-0.26 0.8,0.01 l3.51,4.68 c0.25,0.33 0.01,0.8 -0.4,0.8 H6.02 c-0.42,0 -0.65,-0.48 -0.39,-0.81 L8.12,14 c0.19,-0.26 0.57,-0.27 0.78,-0.02 Z")
    }.also { _image = it }

private var _iosShare: ImageVector? = null

val Icons.Rounded.IosShare: ImageVector
    get() = _iosShare ?: materialVector(
        name = "Rounded.IosShare",
    ) {
        materialPath("M18,8 h-2 c-0.55,0 -1,0.45 -1,1 v0 c0,0.55 0.45,1 1,1 h2 v11 H6 V10 h2 c0.55,0 1,-0.45 1,-1 v0 c0,-0.55 -0.45,-1 -1,-1 H6 c-1.1,0 -2,0.9 -2,2 v11 c0,1.1 0.9,2 2,2 h12 c1.1,0 2,-0.9 2,-2 V10 C20,8.9 19.1,8 18,8 Z")
        materialPath("M12,16 L12,16 c0.55,0 1,-0.45 1,-1 V5 h1.79 c0.45,0 0.67,-0.54 0.35,-0.85 l-2.79,-2.79 c-0.2,-0.2 -0.51,-0.2 -0.71,0 L8.85,4.15 C8.54,4.46 8.76,5 9.21,5 H11 v10 C11,15.55 11.45,16 12,16 Z")
    }.also { _iosShare = it }

private var _key: ImageVector? = null

val Icons.Rounded.Key: ImageVector
    get() = _key ?: materialVector(
        name = "Rounded.Key",
    ) {
        materialPath("M20.59,10 h-7.94 C11.7,7.31 8.89,5.5 5.77,6.12 c-2.29,0.46 -4.15,2.3 -4.63,4.58 C0.32,14.58 3.26,18 7,18 c2.61,0 4.83,-1.67 5.65,-4 H13 l1.29,1.29 c0.39,0.39 1.02,0.39 1.41,0 L17,14 l1.29,1.29 c0.39,0.39 1.03,0.39 1.42,0 l2.59,-2.61 c0.39,-0.39 0.39,-1.03 -0.01,-1.42 l-0.99,-0.97 C21.1,10.1 20.85,10 20.59,10 Z M7,15 c-1.65,0 -3,-1.35 -3,-3 c0,-1.65 1.35,-3 3,-3 s3,1.35 3,3 C10,13.65 8.65,15 7,15 Z")
    }.also { _key = it }

private var _lan: ImageVector? = null

val Icons.Rounded.Lan: ImageVector
    get() = _lan ?: materialVector(
        name = "Rounded.Lan",
    ) {
        materialPath("M15,22 h4 c1.1,0 2,-0.9 2,-2 v-3 c0,-1.1 -0.9,-2 -2,-2 h-1 v-2 c0,-1.1 -0.9,-2 -2,-2 h-3 V9 h1 c1.1,0 2,-0.9 2,-2 V4 c0,-1.1 -0.9,-2 -2,-2 h-4 C8.9,2 8,2.9 8,4 v3 c0,1.1 0.9,2 2,2 h1 v2 H8 c-1.1,0 -2,0.9 -2,2 v2 H5 c-1.1,0 -2,0.9 -2,2 v3 c0,1.1 0.9,2 2,2 h4 c1.1,0 2,-0.9 2,-2 v-3 c0,-1.1 -0.9,-2 -2,-2 H8 v-2 h8 v2 h-1 c-1.1,0 -2,0.9 -2,2 v3 C13,21.1 13.9,22 15,22 Z")
    }.also { _lan = it }

private var _language: ImageVector? = null

val Icons.Rounded.Language: ImageVector
    get() = _language ?: materialVector(
        name = "Rounded.Language",
    ) {
        materialPath("M11.99,2 C6.47,2 2,6.48 2,12 s4.47,10 9.99,10 C17.52,22 22,17.52 22,12 S17.52,2 11.99,2 Z M18.92,8 h-2.95 c-0.32,-1.25 -0.78,-2.45 -1.38,-3.56 c1.84,0.63 3.37,1.91 4.33,3.56 Z M12,4.04 c0.83,1.2 1.48,2.53 1.91,3.96 h-3.82 c0.43,-1.43 1.08,-2.76 1.91,-3.96 Z M4.26,14 C4.1,13.36 4,12.69 4,12 s0.1,-1.36 0.26,-2 h3.38 c-0.08,0.66 -0.14,1.32 -0.14,2 s0.06,1.34 0.14,2 L4.26,14 Z M5.08,16 h2.95 c0.32,1.25 0.78,2.45 1.38,3.56 c-1.84,-0.63 -3.37,-1.9 -4.33,-3.56 Z M8.03,8 L5.08,8 c0.96,-1.66 2.49,-2.93 4.33,-3.56 C8.81,5.55 8.35,6.75 8.03,8 Z M12,19.96 c-0.83,-1.2 -1.48,-2.53 -1.91,-3.96 h3.82 c-0.43,1.43 -1.08,2.76 -1.91,3.96 Z M14.34,14 L9.66,14 c-0.09,-0.66 -0.16,-1.32 -0.16,-2 s0.07,-1.35 0.16,-2 h4.68 c0.09,0.65 0.16,1.32 0.16,2 s-0.07,1.34 -0.16,2 Z M14.59,19.56 c0.6,-1.11 1.06,-2.31 1.38,-3.56 h2.95 c-0.96,1.65 -2.49,2.93 -4.33,3.56 Z M16.36,14 c0.08,-0.66 0.14,-1.32 0.14,-2 s-0.06,-1.34 -0.14,-2 h3.38 c0.16,0.64 0.26,1.31 0.26,2 s-0.1,1.36 -0.26,2 h-3.38 Z")
    }.also { _language = it }

private var _libraryMusic: ImageVector? = null

val Icons.Rounded.LibraryMusic: ImageVector
    get() = _libraryMusic ?: materialVector(
        name = "Rounded.LibraryMusic",
    ) {
        materialPath("M20,2 L8,2 c-1.1,0 -2,0.9 -2,2 v12 c0,1.1 0.9,2 2,2 h12 c1.1,0 2,-0.9 2,-2 L22,4 c0,-1.1 -0.9,-2 -2,-2 Z M17,7 h-2 v5.37 c0,1.27 -0.9,2.44 -2.16,2.6 c-1.69,0.23 -3.11,-1.25 -2.8,-2.95 c0.2,-1.1 1.18,-1.95 2.3,-2.02 c0.63,-0.04 1.2,0.16 1.66,0.51 L14,6 c0,-0.55 0.45,-1 1,-1 h2 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 Z M3,6 c-0.55,0 -1,0.45 -1,1 v13 c0,1.1 0.9,2 2,2 h13 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L5,20 c-0.55,0 -1,-0.45 -1,-1 L4,7 c0,-0.55 -0.45,-1 -1,-1 Z")
    }.also { _libraryMusic = it }

private var _lightMode: ImageVector? = null

val Icons.Rounded.LightMode: ImageVector
    get() = _lightMode ?: materialVector(
        name = "Rounded.LightMode",
    ) {
        materialPath("M12,7 c-2.76,0 -5,2.24 -5,5 s2.24,5 5,5 s5,-2.24 5,-5 S14.76,7 12,7 L12,7 Z M2,13 l2,0 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 l-2,0 c-0.55,0 -1,0.45 -1,1 S1.45,13 2,13 Z M20,13 l2,0 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 l-2,0 c-0.55,0 -1,0.45 -1,1 S19.45,13 20,13 Z M11,2 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 V2 c0,-0.55 -0.45,-1 -1,-1 S11,1.45 11,2 Z M11,20 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-2 c0,-0.55 -0.45,-1 -1,-1 C11.45,19 11,19.45 11,20 Z M5.99,4.58 c-0.39,-0.39 -1.03,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.03 0,1.41 l1.06,1.06 c0.39,0.39 1.03,0.39 1.41,0 s0.39,-1.03 0,-1.41 L5.99,4.58 Z M18.36,16.95 c-0.39,-0.39 -1.03,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.03 0,1.41 l1.06,1.06 c0.39,0.39 1.03,0.39 1.41,0 c0.39,-0.39 0.39,-1.03 0,-1.41 L18.36,16.95 Z M19.42,5.99 c0.39,-0.39 0.39,-1.03 0,-1.41 c-0.39,-0.39 -1.03,-0.39 -1.41,0 l-1.06,1.06 c-0.39,0.39 -0.39,1.03 0,1.41 s1.03,0.39 1.41,0 L19.42,5.99 Z M7.05,18.36 c0.39,-0.39 0.39,-1.03 0,-1.41 c-0.39,-0.39 -1.03,-0.39 -1.41,0 l-1.06,1.06 c-0.39,0.39 -0.39,1.03 0,1.41 s1.03,0.39 1.41,0 L7.05,18.36 Z")
    }.also { _lightMode = it }

private var _link: ImageVector? = null

val Icons.Rounded.Link: ImageVector
    get() = _link ?: materialVector(
        name = "Rounded.Link",
    ) {
        materialPath("M17,7 h-3 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h3 c1.65,0 3,1.35 3,3 s-1.35,3 -3,3 h-3 c-0.55,0 -1,0.45 -1,1 c0,0.55 0.45,1 1,1 h3 c2.76,0 5,-2.24 5,-5 S19.76,7 17,7 Z M8,12 c0,0.55 0.45,1 1,1 h6 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H9 C8.45,11 8,11.45 8,12 Z M10,15 H7 c-1.65,0 -3,-1.35 -3,-3 s1.35,-3 3,-3 h3 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H7 c-2.76,0 -5,2.24 -5,5 s2.24,5 5,5 h3 c0.55,0 1,-0.45 1,-1 C11,15.45 10.55,15 10,15 Z")
    }.also { _link = it }
