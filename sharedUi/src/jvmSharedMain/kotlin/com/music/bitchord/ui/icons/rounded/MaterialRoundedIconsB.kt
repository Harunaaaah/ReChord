/*
 * Material Design icon vectors extracted from AndroidX Compose Material Icons
 * (Apache License 2.0) so ReChord avoids bundling material-icons-extended.
 */
package com.music.bitchord.ui.icons.rounded

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import com.music.bitchord.ui.icons.materialPath
import com.music.bitchord.ui.icons.materialVector

private var _localOffer: ImageVector? = null

val Icons.Rounded.LocalOffer: ImageVector
    get() = _localOffer ?: materialVector(
        name = "Rounded.LocalOffer",
    ) {
        materialPath("M21.41,11.58 l-9,-9 C12.05,2.22 11.55,2 11,2 H4 c-1.1,0 -2,0.9 -2,2 v7 c0,0.55 0.22,1.05 0.59,1.42 l9,9 c0.36,0.36 0.86,0.58 1.41,0.58 s1.05,-0.22 1.41,-0.59 l7,-7 c0.37,-0.36 0.59,-0.86 0.59,-1.41 s-0.23,-1.06 -0.59,-1.42 Z M5.5,7 C4.67,7 4,6.33 4,5.5 S4.67,4 5.5,4 S7,4.67 7,5.5 S6.33,7 5.5,7 Z")
    }.also { _localOffer = it }

private var _lockOpen: ImageVector? = null

val Icons.Rounded.LockOpen: ImageVector
    get() = _lockOpen ?: materialVector(
        name = "Rounded.LockOpen",
    ) {
        materialPath("M12,13 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 s2,-0.9 2,-2 s-0.9,-2 -2,-2 Z M18,8 h-1 L17,6 c0,-2.76 -2.24,-5 -5,-5 c-2.28,0 -4.27,1.54 -4.84,3.75 c-0.14,0.54 0.18,1.08 0.72,1.22 c0.53,0.14 1.08,-0.18 1.22,-0.72 C9.44,3.93 10.63,3 12,3 c1.65,0 3,1.35 3,3 v2 L6,8 c-1.1,0 -2,0.9 -2,2 v10 c0,1.1 0.9,2 2,2 h12 c1.1,0 2,-0.9 2,-2 L20,10 c0,-1.1 -0.9,-2 -2,-2 Z M18,19 c0,0.55 -0.45,1 -1,1 L7,20 c-0.55,0 -1,-0.45 -1,-1 v-8 c0,-0.55 0.45,-1 1,-1 h10 c0.55,0 1,0.45 1,1 v8 Z")
    }.also { _lockOpen = it }

private var _login: ImageVector? = null

val Icons.Rounded.Login: ImageVector
    get() = _login ?: materialVector(
        name = "Rounded.Login",
    ) {
        materialPath("M10.3,7.7 L10.3,7.7 c-0.39,0.39 -0.39,1.01 0,1.4 l1.9,1.9 H3 c-0.55,0 -1,0.45 -1,1 v0 c0,0.55 0.45,1 1,1 h9.2 l-1.9,1.9 c-0.39,0.39 -0.39,1.01 0,1.4 l0,0 c0.39,0.39 1.01,0.39 1.4,0 l3.59,-3.59 c0.39,-0.39 0.39,-1.02 0,-1.41 L11.7,7.7 C11.31,7.31 10.69,7.31 10.3,7.7 Z M20,19 h-7 c-0.55,0 -1,0.45 -1,1 v0 c0,0.55 0.45,1 1,1 h7 c1.1,0 2,-0.9 2,-2 V5 c0,-1.1 -0.9,-2 -2,-2 h-7 c-0.55,0 -1,0.45 -1,1 v0 c0,0.55 0.45,1 1,1 h7 V19 Z")
    }.also { _login = it }

private var _logout: ImageVector? = null

val Icons.Rounded.Logout: ImageVector
    get() = _logout ?: materialVector(
        name = "Rounded.Logout",
    ) {
        materialPath("M5,5 h6 c0.55,0 1,-0.45 1,-1 v0 c0,-0.55 -0.45,-1 -1,-1 H5 C3.9,3 3,3.9 3,5 v14 c0,1.1 0.9,2 2,2 h6 c0.55,0 1,-0.45 1,-1 v0 c0,-0.55 -0.45,-1 -1,-1 H5 V5 Z")
        materialPath("M20.65,11.65 l-2.79,-2.79 C17.54,8.54 17,8.76 17,9.21 V11 h-7 c-0.55,0 -1,0.45 -1,1 v0 c0,0.55 0.45,1 1,1 h7 v1.79 c0,0.45 0.54,0.67 0.85,0.35 l2.79,-2.79 C20.84,12.16 20.84,11.84 20.65,11.65 Z")
    }.also { _logout = it }

private var _manageAccounts: ImageVector? = null

val Icons.Rounded.ManageAccounts: ImageVector
    get() = _manageAccounts ?: materialVector(
        name = "Rounded.ManageAccounts",
    ) {
        materialPath("M10.67,13.02 C10.45,13.01 10.23,13 10,13 c-2.42,0 -4.68,0.67 -6.61,1.82 C2.51,15.34 2,16.32 2,17.35 V19 c0,0.55 0.45,1 1,1 h8.26 C10.47,18.87 10,17.49 10,16 C10,14.93 10.25,13.93 10.67,13.02 Z")
        materialPath("M10,8 m-4,0 a4,4 0 1,1 8,0 a4,4 0 1,1 -8,0")
        materialPath("M20.75,16 c0,-0.22 -0.03,-0.42 -0.06,-0.63 l0.84,-0.73 c0.18,-0.16 0.22,-0.42 0.1,-0.63 l-0.59,-1.02 c-0.12,-0.21 -0.37,-0.3 -0.59,-0.22 l-1.06,0.36 c-0.32,-0.27 -0.68,-0.48 -1.08,-0.63 l-0.22,-1.09 c-0.05,-0.23 -0.25,-0.4 -0.49,-0.4 h-1.18 c-0.24,0 -0.44,0.17 -0.49,0.4 l-0.22,1.09 c-0.4,0.15 -0.76,0.36 -1.08,0.63 l-1.06,-0.36 c-0.23,-0.08 -0.47,0.02 -0.59,0.22 l-0.59,1.02 c-0.12,0.21 -0.08,0.47 0.1,0.63 l0.84,0.73 c-0.03,0.21 -0.06,0.41 -0.06,0.63 s0.03,0.42 0.06,0.63 l-0.84,0.73 c-0.18,0.16 -0.22,0.42 -0.1,0.63 l0.59,1.02 c0.12,0.21 0.37,0.3 0.59,0.22 l1.06,-0.36 c0.32,0.27 0.68,0.48 1.08,0.63 l0.22,1.09 c0.05,0.23 0.25,0.4 0.49,0.4 h1.18 c0.24,0 0.44,-0.17 0.49,-0.4 l0.22,-1.09 c0.4,-0.15 0.76,-0.36 1.08,-0.63 l1.06,0.36 c0.23,0.08 0.47,-0.02 0.59,-0.22 l0.59,-1.02 c0.12,-0.21 0.08,-0.47 -0.1,-0.63 l-0.84,-0.73 C20.72,16.42 20.75,16.22 20.75,16 Z M17,18 c-1.1,0 -2,-0.9 -2,-2 s0.9,-2 2,-2 s2,0.9 2,2 S18.1,18 17,18 Z")
    }.also { _manageAccounts = it }

private var _memory: ImageVector? = null

val Icons.Rounded.Memory: ImageVector
    get() = _memory ?: materialVector(
        name = "Rounded.Memory",
    ) {
        materialPath("M14,9 h-4 c-0.55,0 -1,0.45 -1,1 v4 c0,0.55 0.45,1 1,1 h4 c0.55,0 1,-0.45 1,-1 v-4 c0,-0.55 -0.45,-1 -1,-1 Z M13,13 h-2 v-2 h2 v2 Z M21,10 c0,-0.55 -0.45,-1 -1,-1 h-1 L19,7 c0,-1.1 -0.9,-2 -2,-2 h-2 L15,4 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v1 h-2 L11,4 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v1 L7,5 c-1.1,0 -2,0.9 -2,2 v2 L4,9 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h1 v2 L4,13 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h1 v2 c0,1.1 0.9,2 2,2 h2 v1 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-1 h2 v1 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-1 h2 c1.1,0 2,-0.9 2,-2 v-2 h1 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 h-1 v-2 h1 c0.55,0 1,-0.45 1,-1 Z M16,17 L8,17 c-0.55,0 -1,-0.45 -1,-1 L7,8 c0,-0.55 0.45,-1 1,-1 h8 c0.55,0 1,0.45 1,1 v8 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _memory = it }

private var _moreHoriz: ImageVector? = null

val Icons.Rounded.MoreHoriz: ImageVector
    get() = _moreHoriz ?: materialVector(
        name = "Rounded.MoreHoriz",
    ) {
        materialPath("M6,10 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 s2,-0.9 2,-2 s-0.9,-2 -2,-2 Z M18,10 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 s2,-0.9 2,-2 s-0.9,-2 -2,-2 Z M12,10 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 s2,-0.9 2,-2 s-0.9,-2 -2,-2 Z")
    }.also { _moreHoriz = it }

private var _motionPhotosOff: ImageVector? = null

val Icons.Rounded.MotionPhotosOff: ImageVector
    get() = _motionPhotosOff ?: materialVector(
        name = "Rounded.MotionPhotosOff",
    ) {
        materialPath("M12,6 c-0.92,0 -1.8,0.22 -2.58,0.59 l7.99,7.99 C17.78,13.8 18,12.92 18,12 C18,8.69 15.31,6 12,6 Z")
        materialPath("M2.1,3.51 L2.1,3.51 c-0.39,0.39 -0.39,1.03 0,1.42 l1.56,1.56 c-1.25,1.88 -1.88,4.21 -1.59,6.7 c0.52,4.54 4.21,8.23 8.75,8.75 c2.49,0.28 4.81,-0.34 6.69,-1.59 l1.56,1.56 c0.39,0.39 1.03,0.39 1.42,0 l0,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L3.51,3.51 C3.13,3.13 2.49,3.12 2.1,3.51 Z M12,20 c-4.41,0 -8,-3.59 -8,-8 c0,-1.48 0.41,-2.86 1.12,-4.06 l1.47,1.47 C6.22,10.2 6,11.08 6,12 c0,3.31 2.69,6 6,6 c0.92,0 1.8,-0.22 2.58,-0.59 l1.47,1.47 C14.86,19.59 13.48,20 12,20 Z")
        materialPath("M12,4 c4.41,0 8,3.59 8,8 c0,1.48 -0.41,2.86 -1.12,4.05 l1.45,1.45 C21.39,15.93 22,14.04 22,12 c0,-5.52 -4.48,-10 -10,-10 C9.96,2 8.07,2.61 6.49,3.66 l1.45,1.45 C9.14,4.41 10.52,4 12,4 Z")
    }.also { _motionPhotosOff = it }

private var _musicNote: ImageVector? = null

val Icons.Rounded.MusicNote: ImageVector
    get() = _musicNote ?: materialVector(
        name = "Rounded.MusicNote",
    ) {
        materialPath("M12,5 v8.55 c-0.94,-0.54 -2.1,-0.75 -3.33,-0.32 c-1.34,0.48 -2.37,1.67 -2.61,3.07 c-0.46,2.74 1.86,5.08 4.59,4.65 c1.96,-0.31 3.35,-2.11 3.35,-4.1 V7 h2 c1.1,0 2,-0.9 2,-2 s-0.9,-2 -2,-2 h-2 c-1.1,0 -2,0.9 -2,2 Z")
    }.also { _musicNote = it }

private var _musicOff: ImageVector? = null

val Icons.Rounded.MusicOff: ImageVector
    get() = _musicOff ?: materialVector(
        name = "Rounded.MusicOff",
    ) {
        materialPath("M14,9.61 V7 h2 c1.1,0 2,-0.9 2,-2 s-0.9,-2 -2,-2 h-3 c-0.55,0 -1,0.45 -1,1 v3.61 l2,2 Z M5.12,3.56 c-0.39,-0.39 -1.02,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.02 0,1.41 l8.29,8.3 v0.28 c-0.94,-0.54 -2.1,-0.75 -3.33,-0.32 c-1.34,0.48 -2.37,1.67 -2.61,3.07 c-0.46,2.74 1.86,5.08 4.59,4.65 c1.96,-0.31 3.35,-2.11 3.35,-4.1 v-1.58 l5.02,5.02 c0.39,0.39 1.02,0.39 1.41,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L5.12,3.56 Z")
    }.also { _musicOff = it }

private var _newReleases: ImageVector? = null

val Icons.Rounded.NewReleases: ImageVector
    get() = _newReleases ?: materialVector(
        name = "Rounded.NewReleases",
    ) {
        materialPath("M22.42,11.34 l-1.86,-2.12 l0.26,-2.81 c0.05,-0.5 -0.29,-0.96 -0.77,-1.07 l-2.76,-0.63 l-1.44,-2.43 c-0.26,-0.43 -0.79,-0.61 -1.25,-0.41 L12,3 L9.41,1.89 c-0.46,-0.2 -1,-0.02 -1.25,0.41 L6.71,4.72 l-2.75,0.62 c-0.49,0.11 -0.83,0.56 -0.78,1.07 l0.26,2.8 l-1.86,2.13 c-0.33,0.38 -0.33,0.94 0,1.32 l1.86,2.12 l-0.26,2.82 c-0.05,0.5 0.29,0.96 0.77,1.07 l2.76,0.63 l1.44,2.42 c0.26,0.43 0.79,0.61 1.26,0.41 L12,21 l2.59,1.11 c0.46,0.2 1,0.02 1.25,-0.41 l1.44,-2.43 l2.76,-0.63 c0.49,-0.11 0.82,-0.57 0.77,-1.07 l-0.26,-2.81 l1.86,-2.12 c0.34,-0.36 0.34,-0.92 0.01,-1.3 Z M13,17 h-2 v-2 h2 v2 Z M12,13 c-0.55,0 -1,-0.45 -1,-1 L11,8 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 v4 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _newReleases = it }

private var _northWest: ImageVector? = null

val Icons.Rounded.NorthWest: ImageVector
    get() = _northWest ?: materialVector(
        name = "Rounded.NorthWest",
    ) {
        materialPath("M6,15 L6,15 c0.56,0 1,-0.45 1,-1 V8.41 L17.89,19.3 c0.39,0.39 1.02,0.39 1.41,0 l0,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L8.41,7 H14 c0.55,0 1,-0.45 1,-1 V6 c0,-0.55 -0.45,-1 -1,-1 H6 C5.45,5 5,5.45 5,6 V14 C5,14.55 5.45,15 6,15 Z")
    }.also { _northWest = it }

private var _pause: ImageVector? = null

val Icons.Rounded.Pause: ImageVector
    get() = _pause ?: materialVector(
        name = "Rounded.Pause",
    ) {
        materialPath("M8,19 c1.1,0 2,-0.9 2,-2 L10,7 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 v10 c0,1.1 0.9,2 2,2 Z M14,7 v10 c0,1.1 0.9,2 2,2 s2,-0.9 2,-2 L18,7 c0,-1.1 -0.9,-2 -2,-2 s-2,0.9 -2,2 Z")
    }.also { _pause = it }

private var _phoneAndroid: ImageVector? = null

val Icons.Rounded.PhoneAndroid: ImageVector
    get() = _phoneAndroid ?: materialVector(
        name = "Rounded.PhoneAndroid",
    ) {
        materialPath("M16,1 L8,1 C6.34,1 5,2.34 5,4 v16 c0,1.66 1.34,3 3,3 h8 c1.66,0 3,-1.34 3,-3 L19,4 c0,-1.66 -1.34,-3 -3,-3 Z M13.5,21 h-3 c-0.28,0 -0.5,-0.22 -0.5,-0.5 s0.22,-0.5 0.5,-0.5 h3 c0.28,0 0.5,0.22 0.5,0.5 s-0.22,0.5 -0.5,0.5 Z M17,18 L7,18 L7,4 h10 v14 Z")
    }.also { _phoneAndroid = it }

private var _playCircle: ImageVector? = null

val Icons.Rounded.PlayCircle: ImageVector
    get() = _playCircle ?: materialVector(
        name = "Rounded.PlayCircle",
    ) {
        materialPath("M12,2 C6.48,2 2,6.48 2,12 s4.48,10 10,10 s10,-4.48 10,-10 S17.52,2 12,2 Z M9.5,14.67 V9.33 c0,-0.79 0.88,-1.27 1.54,-0.84 l4.15,2.67 c0.61,0.39 0.61,1.29 0,1.68 l-4.15,2.67 C10.38,15.94 9.5,15.46 9.5,14.67 Z")
    }.also { _playCircle = it }

private var _playlistAdd: ImageVector? = null

val Icons.Rounded.PlaylistAdd: ImageVector
    get() = _playlistAdd ?: materialVector(
        name = "Rounded.PlaylistAdd",
    ) {
        materialPath("M13,10 L3,10 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h10 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M13,6 L3,6 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h10 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M18,14 v-3 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v3 h-3 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h3 v3 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-3 h3 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 h-3 Z M3,16 h6 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L3,14 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z")
    }.also { _playlistAdd = it }

private var _playlistAddCheck: ImageVector? = null

val Icons.Rounded.PlaylistAddCheck: ImageVector
    get() = _playlistAddCheck ?: materialVector(
        name = "Rounded.PlaylistAddCheck",
    ) {
        materialPath("M13,10 L3,10 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h10 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M13,6 L3,6 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h10 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 Z M3,16 h6 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L3,14 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z M22.21,12.21 l0.09,0.09 c0.39,0.39 0.39,1.02 0,1.41 l-5.58,5.59 c-0.39,0.39 -1.02,0.39 -1.41,0 l-3.09,-3.09 c-0.39,-0.39 -0.39,-1.02 0,-1.41 l0.09,-0.09 c0.39,-0.39 1.02,-0.39 1.41,0 l2.3,2.3 l4.78,-4.79 c0.38,-0.4 1.02,-0.4 1.41,-0.01 Z")
    }.also { _playlistAddCheck = it }

private var _playlistPlay: ImageVector? = null

val Icons.Rounded.PlaylistPlay: ImageVector
    get() = _playlistPlay ?: materialVector(
        name = "Rounded.PlaylistPlay",
    ) {
        materialPath("M5,10 h10 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 L5,12 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M5,6 h10 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 L5,8 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M5,14 h6 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 L5,16 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M14,14.88 v4.23 c0,0.39 0.42,0.63 0.76,0.43 l3.53,-2.12 c0.32,-0.19 0.32,-0.66 0,-0.86 l-3.53,-2.12 c-0.34,-0.19 -0.76,0.05 -0.76,0.44 Z")
    }.also { _playlistPlay = it }

private var _public: ImageVector? = null

val Icons.Rounded.Public: ImageVector
    get() = _public ?: materialVector(
        name = "Rounded.Public",
    ) {
        materialPath("M12,2 C6.48,2 2,6.48 2,12 s4.48,10 10,10 s10,-4.48 10,-10 S17.52,2 12,2 Z M11,19.93 c-3.95,-0.49 -7,-3.85 -7,-7.93 c0,-0.62 0.08,-1.21 0.21,-1.79 L9,15 v1 c0,1.1 0.9,2 2,2 v1.93 Z M17.9,17.39 c-0.26,-0.81 -1,-1.39 -1.9,-1.39 h-1 v-3 c0,-0.55 -0.45,-1 -1,-1 L8,12 v-2 h2 c0.55,0 1,-0.45 1,-1 L11,7 h2 c1.1,0 2,-0.9 2,-2 v-0.41 c2.93,1.19 5,4.06 5,7.41 c0,2.08 -0.8,3.97 -2.1,5.39 Z")
    }.also { _public = it }

private var _radio: ImageVector? = null

val Icons.Rounded.Radio: ImageVector
    get() = _radio ?: materialVector(
        name = "Rounded.Radio",
    ) {
        materialPath("M3.24,6.15 C2.51,6.43 2,7.17 2,8 v12 c0,1.1 0.9,2 2,2 h16 c1.11,0 2,-0.9 2,-2 L22,8 c0,-1.1 -0.9,-2 -2,-2 L8.3,6 l7.43,-3 c0.46,-0.19 0.68,-0.71 0.49,-1.17 c-0.19,-0.46 -0.71,-0.68 -1.17,-0.49 L3.24,6.15 Z M7,20 c-1.66,0 -3,-1.34 -3,-3 s1.34,-3 3,-3 s3,1.34 3,3 s-1.34,3 -3,3 Z M20,12 h-2 v-1 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v1 L4,12 L4,9 c0,-0.55 0.45,-1 1,-1 h14 c0.55,0 1,0.45 1,1 v3 Z")
    }.also { _radio = it }

private var _radioButtonChecked: ImageVector? = null

val Icons.Rounded.RadioButtonChecked: ImageVector
    get() = _radioButtonChecked ?: materialVector(
        name = "Rounded.RadioButtonChecked",
    ) {
        materialPath("M12,2 C6.48,2 2,6.48 2,12 s4.48,10 10,10 s10,-4.48 10,-10 S17.52,2 12,2 Z M12,20 c-4.42,0 -8,-3.58 -8,-8 s3.58,-8 8,-8 s8,3.58 8,8 s-3.58,8 -8,8 Z")
        materialPath("M12,12 m-5,0 a5,5 0 1,1 10,0 a5,5 0 1,1 -10,0")
    }.also { _radioButtonChecked = it }

private var _radioButtonUnchecked: ImageVector? = null

val Icons.Rounded.RadioButtonUnchecked: ImageVector
    get() = _radioButtonUnchecked ?: materialVector(
        name = "Rounded.RadioButtonUnchecked",
    ) {
        materialPath("M12,2 C6.48,2 2,6.48 2,12 s4.48,10 10,10 s10,-4.48 10,-10 S17.52,2 12,2 Z M12,20 c-4.42,0 -8,-3.58 -8,-8 s3.58,-8 8,-8 s8,3.58 8,8 s-3.58,8 -8,8 Z")
    }.also { _radioButtonUnchecked = it }

private var _recentActors: ImageVector? = null

val Icons.Rounded.RecentActors: ImageVector
    get() = _recentActors ?: materialVector(
        name = "Rounded.RecentActors",
    ) {
        materialPath("M21,6 v12 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 L23,6 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 Z M18,19 c0.55,0 1,-0.45 1,-1 L19,6 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v12 c0,0.55 0.45,1 1,1 Z M14,5 L2,5 c-0.55,0 -1,0.45 -1,1 v12 c0,0.55 0.45,1 1,1 h12 c0.55,0 1,-0.45 1,-1 L15,6 c0,-0.55 -0.45,-1 -1,-1 Z M8,7.75 c1.24,0 2.25,1.01 2.25,2.25 S9.24,12.25 8,12.25 S5.75,11.24 5.75,10 S6.76,7.75 8,7.75 Z M12.5,17 h-9 v-0.75 c0,-1.5 3,-2.25 4.5,-2.25 s4.5,0.75 4.5,2.25 L12.5,17 Z")
    }.also { _recentActors = it }

private var _reorder: ImageVector? = null

val Icons.Rounded.Reorder: ImageVector
    get() = _reorder ?: materialVector(
        name = "Rounded.Reorder",
    ) {
        materialPath("M4,15 h16 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,13 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z M4,19 h16 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,17 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z M4,11 h16 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,9 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z M3,6 c0,0.55 0.45,1 1,1 h16 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,5 c-0.55,0 -1,0.45 -1,1 Z")
    }.also { _reorder = it }

private var _restartAlt: ImageVector? = null

val Icons.Rounded.RestartAlt: ImageVector
    get() = _restartAlt ?: materialVector(
        name = "Rounded.RestartAlt",
    ) {
        materialPath("M12,5 V3.21 c0,-0.45 -0.54,-0.67 -0.85,-0.35 L8.35,5.65 c-0.2,0.2 -0.2,0.51 0,0.71 l2.79,2.79 C11.46,9.46 12,9.24 12,8.79 V7 c3.31,0 6,2.69 6,6 c0,2.72 -1.83,5.02 -4.31,5.75 C13.27,18.87 13,19.27 13,19.7 v0 c0,0.65 0.62,1.16 1.25,0.97 C17.57,19.7 20,16.64 20,13 C20,8.58 16.42,5 12,5 Z")
        materialPath("M6,13 c0,-1.34 0.44,-2.58 1.19,-3.59 c0.3,-0.4 0.26,-0.95 -0.09,-1.31 l0,0 C6.68,7.68 5.96,7.72 5.6,8.2 C4.6,9.54 4,11.2 4,13 c0,3.64 2.43,6.7 5.75,7.67 C10.38,20.86 11,20.35 11,19.7 v0 c0,-0.43 -0.27,-0.83 -0.69,-0.95 C7.83,18.02 6,15.72 6,13 Z")
    }.also { _restartAlt = it }

private var _screenRotation: ImageVector? = null

val Icons.Rounded.ScreenRotation: ImageVector
    get() = _screenRotation ?: materialVector(
        name = "Rounded.ScreenRotation",
    ) {
        materialPath("M10.23,1.75 c-0.59,-0.59 -1.54,-0.59 -2.12,0 L1.75,8.11 c-0.59,0.59 -0.59,1.54 0,2.12 l12.02,12.02 c0.59,0.59 1.54,0.59 2.12,0 l6.36,-6.36 c0.59,-0.59 0.59,-1.54 0,-2.12 L10.23,1.75 Z M14.12,20.48 L3.52,9.88 c-0.39,-0.39 -0.39,-1.02 0,-1.41 l4.95,-4.95 c0.39,-0.39 1.02,-0.39 1.41,0 l10.61,10.61 c0.39,0.39 0.39,1.02 0,1.41 l-4.95,4.95 c-0.39,0.38 -1.03,0.38 -1.42,-0.01 Z M17.61,1.4 C16.04,0.57 14.06,-0.03 11.81,0.02 c-0.18,0 -0.26,0.22 -0.14,0.35 l3.48,3.48 l1.33,-1.33 c3.09,1.46 5.34,4.37 5.89,7.86 c0.06,0.41 0.44,0.69 0.86,0.62 c0.41,-0.06 0.69,-0.45 0.62,-0.86 c-0.6,-3.8 -2.96,-7 -6.24,-8.74 Z M8.85,20.16 l-1.33,1.33 c-3.09,-1.46 -5.34,-4.37 -5.89,-7.86 c-0.06,-0.41 -0.44,-0.69 -0.86,-0.62 c-0.41,0.06 -0.69,0.45 -0.62,0.86 c0.6,3.81 2.96,7.01 6.24,8.75 c1.57,0.83 3.55,1.43 5.8,1.38 c0.18,0 0.26,-0.22 0.14,-0.35 l-3.48,-3.49 Z")
    }.also { _screenRotation = it }

private var _sdStorage: ImageVector? = null

val Icons.Rounded.SdStorage: ImageVector
    get() = _sdStorage ?: materialVector(
        name = "Rounded.SdStorage",
    ) {
        materialPath("M18,2 h-7.17 c-0.53,0 -1.04,0.21 -1.42,0.59 L4.6,7.42 c-0.37,0.37 -0.6,0.88 -0.6,1.4 L4,20 c0,1.1 0.9,2 2,2 h12 c1.1,0 2,-0.9 2,-2 L20,4 c0,-1.1 -0.9,-2 -2,-2 Z M11,8 c-0.55,0 -1,-0.45 -1,-1 L10,5 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 v2 c0,0.55 -0.45,1 -1,1 Z M14,8 c-0.55,0 -1,-0.45 -1,-1 L13,5 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 v2 c0,0.55 -0.45,1 -1,1 Z M17,8 c-0.55,0 -1,-0.45 -1,-1 L16,5 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 v2 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _sdStorage = it }

private var _shuffle: ImageVector? = null

val Icons.Rounded.Shuffle: ImageVector
    get() = _shuffle ?: materialVector(
        name = "Rounded.Shuffle",
    ) {
        materialPath("M10.59,9.17 L6.12,4.7 c-0.39,-0.39 -1.02,-0.39 -1.41,0 c-0.39,0.39 -0.39,1.02 0,1.41 l4.46,4.46 l1.42,-1.4 Z M15.35,4.85 l1.19,1.19 L4.7,17.88 c-0.39,0.39 -0.39,1.02 0,1.41 c0.39,0.39 1.02,0.39 1.41,0 L17.96,7.46 l1.19,1.19 c0.31,0.31 0.85,0.09 0.85,-0.36 L20,4.5 c0,-0.28 -0.22,-0.5 -0.5,-0.5 h-3.79 c-0.45,0 -0.67,0.54 -0.36,0.85 Z M14.83,13.41 l-1.41,1.41 l3.13,3.13 l-1.2,1.2 c-0.31,0.31 -0.09,0.85 0.36,0.85 h3.79 c0.28,0 0.5,-0.22 0.5,-0.5 v-3.79 c0,-0.45 -0.54,-0.67 -0.85,-0.35 l-1.19,1.19 l-3.13,-3.14 Z")
    }.also { _shuffle = it }

private var _signalCellularAlt: ImageVector? = null

val Icons.Rounded.SignalCellularAlt: ImageVector
    get() = _signalCellularAlt ?: materialVector(
        name = "Rounded.SignalCellularAlt",
    ) {
        materialPath("M18.5,4 c0.83,0 1.5,0.67 1.5,1.5 v13 c0,0.83 -0.67,1.5 -1.5,1.5 s-1.5,-0.67 -1.5,-1.5 v-13 c0,-0.83 0.67,-1.5 1.5,-1.5 Z M6.5,14 c0.83,0 1.5,0.67 1.5,1.5 v3 c0,0.83 -0.67,1.5 -1.5,1.5 S5,19.33 5,18.5 v-3 c0,-0.83 0.67,-1.5 1.5,-1.5 Z M12.5,9 c0.83,0 1.5,0.67 1.5,1.5 v8 c0,0.83 -0.67,1.5 -1.5,1.5 s-1.5,-0.67 -1.5,-1.5 v-8 c0,-0.83 0.67,-1.5 1.5,-1.5 Z")
    }.also { _signalCellularAlt = it }

private var _smartButton: ImageVector? = null

val Icons.Rounded.SmartButton: ImageVector
    get() = _smartButton ?: materialVector(
        name = "Rounded.SmartButton",
    ) {
        materialPath("M22,9 v6 c0,1.1 -0.9,2 -2,2 h-1 l0,-2 h1 V9 H4 v6 h6 v2 H4 c-1.1,0 -2,-0.9 -2,-2 V9 c0,-1.1 0.9,-2 2,-2 h16 C21.1,7 22,7.9 22,9 Z M14.04,17.99 c0.18,0.39 0.73,0.39 0.91,0 l0.63,-1.4 l1.4,-0.63 c0.39,-0.18 0.39,-0.73 0,-0.91 l-1.4,-0.63 l-0.63,-1.4 c-0.18,-0.39 -0.73,-0.39 -0.91,0 l-0.63,1.4 l-1.4,0.63 c-0.39,0.18 -0.39,0.73 0,0.91 l1.4,0.63 L14.04,17.99 Z M16.74,13.43 c0.1,0.22 0.42,0.22 0.52,0 l0.36,-0.8 l0.8,-0.36 c0.22,-0.1 0.22,-0.42 0,-0.52 l-0.8,-0.36 l-0.36,-0.8 c-0.1,-0.22 -0.42,-0.22 -0.52,0 l-0.36,0.8 l-0.8,0.36 c-0.22,0.1 -0.22,0.42 0,0.52 l0.8,0.36 L16.74,13.43 Z")
    }.also { _smartButton = it }

private var _smartphone: ImageVector? = null

val Icons.Rounded.Smartphone: ImageVector
    get() = _smartphone ?: materialVector(
        name = "Rounded.Smartphone",
    ) {
        materialPath("M17,1.01 L7,1 c-1.1,0 -2,0.9 -2,2 v18 c0,1.1 0.9,2 2,2 h10 c1.1,0 2,-0.9 2,-2 V3 c0,-1.1 -0.9,-1.99 -2,-1.99 Z M17,19 H7 V5 h10 v14 Z")
    }.also { _smartphone = it }

private var _sort: ImageVector? = null

val Icons.Rounded.Sort: ImageVector
    get() = _sort ?: materialVector(
        name = "Rounded.Sort",
    ) {
        materialPath("M4,18 h4 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,16 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z M3,7 c0,0.55 0.45,1 1,1 h16 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,6 c-0.55,0 -1,0.45 -1,1 Z M4,13 h10 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 L4,11 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 Z")
    }.also { _sort = it }

private var _speaker: ImageVector? = null

val Icons.Rounded.Speaker: ImageVector
    get() = _speaker ?: materialVector(
        name = "Rounded.Speaker",
    ) {
        materialPath("M17,2 L7,2 c-1.1,0 -2,0.9 -2,2 v16 c0,1.1 0.9,1.99 2,1.99 L17,22 c1.1,0 2,-0.9 2,-2 L19,4 c0,-1.1 -0.9,-2 -2,-2 Z M12,4 c1.1,0 2,0.9 2,2 s-0.9,2 -2,2 c-1.11,0 -2,-0.9 -2,-2 s0.89,-2 2,-2 Z M12,20 c-2.76,0 -5,-2.24 -5,-5 s2.24,-5 5,-5 s5,2.24 5,5 s-2.24,5 -5,5 Z M12,12 c-1.66,0 -3,1.34 -3,3 s1.34,3 3,3 s3,-1.34 3,-3 s-1.34,-3 -3,-3 Z")
    }.also { _speaker = it }

private var _speed: ImageVector? = null

val Icons.Rounded.Speed: ImageVector
    get() = _speed ?: materialVector(
        name = "Rounded.Speed",
    ) {
        materialPath("M19.46,10 a1,1 0 0,0 -0.07,1 a7.55,7.55 0 0,1 0.52,1.81 a8,8 0 0,1 -0.69,4.73 a1,1 0 0,1 -0.89,0.53 H5.68 a1,1 0 0,1 -0.89,-0.54 A8,8 0 0,1 13,6.06 a7.69,7.69 0 0,1 2.11,0.56 a1,1 0 0,0 1,-0.07 a1,1 0 0,0 -0.17,-1.76 A10,10 0 0,0 3.35,19 a2,2 0 0,0 1.72,1 h13.85 a2,2 0 0,0 1.74,-1 a10,10 0 0,0 0.55,-8.89 a1,1 0 0,0 -1.75,-0.11 Z")
        materialPath("M10.59,12.59 a2,2 0 0,0 2.83,2.83 l5.66,-8.49 Z")
    }.also { _speed = it }

private var _starBorder: ImageVector? = null

val Icons.Rounded.StarBorder: ImageVector
    get() = _starBorder ?: materialVector(
        name = "Rounded.StarBorder",
    ) {
        materialPath("M19.65,9.04 l-4.84,-0.42 l-1.89,-4.45 c-0.34,-0.81 -1.5,-0.81 -1.84,0 L9.19,8.63 l-4.83,0.41 c-0.88,0.07 -1.24,1.17 -0.57,1.75 l3.67,3.18 l-1.1,4.72 c-0.2,0.86 0.73,1.54 1.49,1.08 l4.15,-2.5 l4.15,2.51 c0.76,0.46 1.69,-0.22 1.49,-1.08 l-1.1,-4.73 l3.67,-3.18 c0.67,-0.58 0.32,-1.68 -0.56,-1.75 Z M12,15.4 l-3.76,2.27 l1,-4.28 l-3.32,-2.88 l4.38,-0.38 L12,6.1 l1.71,4.04 l4.38,0.38 l-3.32,2.88 l1,4.28 L12,15.4 Z")
    }.also { _starBorder = it }

private var _stopCircle: ImageVector? = null

val Icons.Rounded.StopCircle: ImageVector
    get() = _stopCircle ?: materialVector(
        name = "Rounded.StopCircle",
    ) {
        materialPath("M12,2 C6.48,2 2,6.48 2,12 c0,5.52 4.48,10 10,10 s10,-4.48 10,-10 C22,6.48 17.52,2 12,2 Z M15,16 H9 c-0.55,0 -1,-0.45 -1,-1 V9 c0,-0.55 0.45,-1 1,-1 h6 c0.55,0 1,0.45 1,1 v6 C16,15.55 15.55,16 15,16 Z")
    }.also { _stopCircle = it }

private var _storage: ImageVector? = null

val Icons.Rounded.Storage: ImageVector
    get() = _storage ?: materialVector(
        name = "Rounded.Storage",
    ) {
        materialPath("M4,20 h16 c1.1,0 2,-0.9 2,-2 s-0.9,-2 -2,-2 L4,16 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 Z M4,17 h2 v2 L4,19 v-2 Z M2,6 c0,1.1 0.9,2 2,2 h16 c1.1,0 2,-0.9 2,-2 s-0.9,-2 -2,-2 L4,4 c-1.1,0 -2,0.9 -2,2 Z M6,7 L4,7 L4,5 h2 v2 Z M4,14 h16 c1.1,0 2,-0.9 2,-2 s-0.9,-2 -2,-2 L4,10 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 Z M4,11 h2 v2 L4,13 v-2 Z")
    }.also { _storage = it }

private var _subtitles: ImageVector? = null

val Icons.Rounded.Subtitles: ImageVector
    get() = _subtitles ?: materialVector(
        name = "Rounded.Subtitles",
    ) {
        materialPath("M20,4 L4,4 c-1.1,0 -2,0.9 -2,2 v12 c0,1.1 0.9,2 2,2 h16 c1.1,0 2,-0.9 2,-2 L22,6 c0,-1.1 -0.9,-2 -2,-2 Z M5,12 h2 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 L5,14 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 Z M13,18 L5,18 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 h8 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 Z M19,18 h-2 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 h2 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 Z M19,14 h-8 c-0.55,0 -1,-0.45 -1,-1 s0.45,-1 1,-1 h8 c0.55,0 1,0.45 1,1 s-0.45,1 -1,1 Z")
    }.also { _subtitles = it }

private var _surroundSound: ImageVector? = null

val Icons.Rounded.SurroundSound: ImageVector
    get() = _surroundSound ?: materialVector(
        name = "Rounded.SurroundSound",
    ) {
        materialPath("M20,4 L4,4 c-1.1,0 -2,0.9 -2,2 v12 c0,1.1 0.9,2 2,2 h16 c1.1,0 2,-0.9 2,-2 L22,6 c0,-1.1 -0.9,-2 -2,-2 Z M7.11,16.89 c-0.43,0.43 -1.14,0.39 -1.51,-0.09 C4.53,15.39 4,13.69 4,12 s0.53,-3.38 1.59,-4.8 c0.37,-0.48 1.08,-0.53 1.51,-0.1 c0.35,0.35 0.39,0.9 0.1,1.29 C6.4,9.46 6,10.73 6,12 s0.4,2.53 1.2,3.6 c0.3,0.39 0.26,0.94 -0.09,1.29 Z M12,16 c-2.21,0 -4,-1.79 -4,-4 s1.79,-4 4,-4 s4,1.79 4,4 s-1.79,4 -4,4 Z M16.9,16.9 c-0.35,-0.35 -0.39,-0.9 -0.09,-1.29 C17.6,14.54 18,13.27 18,12 s-0.4,-2.53 -1.2,-3.6 c-0.3,-0.39 -0.26,-0.95 0.09,-1.3 c0.43,-0.43 1.14,-0.39 1.51,0.09 c1.07,1.41 1.6,3.1 1.6,4.8 c0,1.69 -0.53,3.38 -1.59,4.8 c-0.37,0.49 -1.08,0.54 -1.51,0.11 Z M12,10 c-1.1,0 -2,0.9 -2,2 s0.9,2 2,2 s2,-0.9 2,-2 s-0.9,-2 -2,-2 Z")
    }.also { _surroundSound = it }

private var _switchAccount: ImageVector? = null

val Icons.Rounded.SwitchAccount: ImageVector
    get() = _switchAccount ?: materialVector(
        name = "Rounded.SwitchAccount",
    ) {
        materialPath("M17,20 H4 V7 c0,-0.55 -0.45,-1 -1,-1 S2,6.45 2,7 v13 c0,1.1 0.9,2 2,2 h13 c0.55,0 1,-0.45 1,-1 S17.55,20 17,20 Z M20,2 H8 C6.9,2 6,2.9 6,4 v12 c0,1.1 0.9,2 2,2 h12 c1.1,0 2,-0.9 2,-2 V4 C22,2.9 21.1,2 20,2 Z M14,5 c1.66,0 3,1.34 3,3 c0,1.66 -1.34,3 -3,3 s-3,-1.34 -3,-3 C11,6.34 12.34,5 14,5 Z M7.76,16 c1.47,-1.83 3.71,-3 6.24,-3 s4.77,1.17 6.24,3 H7.76 Z")
    }.also { _switchAccount = it }

private var _timer: ImageVector? = null

val Icons.Rounded.Timer: ImageVector
    get() = _timer ?: materialVector(
        name = "Rounded.Timer",
    ) {
        materialPath("M10,3 h4 c0.55,0 1,-0.45 1,-1 c0,-0.55 -0.45,-1 -1,-1 h-4 C9.45,1 9,1.45 9,2 C9,2.55 9.45,3 10,3 Z")
        materialPath("M19.03,7.39 l0.75,-0.75 c0.38,-0.38 0.39,-1.01 0,-1.4 c0,0 -0.01,-0.01 -0.01,-0.01 c-0.39,-0.39 -1.01,-0.38 -1.4,0 l-0.75,0.75 C16.07,4.74 14.12,4 12,4 c-4.8,0 -8.88,3.96 -9,8.76 C2.87,17.84 6.94,22 12,22 c4.98,0 9,-4.03 9,-9 C21,10.88 20.26,8.93 19.03,7.39 Z M13,13 c0,0.55 -0.45,1 -1,1 s-1,-0.45 -1,-1 V9 c0,-0.55 0.45,-1 1,-1 s1,0.45 1,1 V13 Z")
    }.also { _timer = it }

private var _translate: ImageVector? = null

val Icons.Rounded.Translate: ImageVector
    get() = _translate ?: materialVector(
        name = "Rounded.Translate",
    ) {
        materialPath("M12.65,15.67 c0.14,-0.36 0.05,-0.77 -0.23,-1.05 l-2.09,-2.06 l0.03,-0.03 c1.74,-1.94 2.98,-4.17 3.71,-6.53 h1.94 c0.54,0 0.99,-0.45 0.99,-0.99 v-0.02 c0,-0.54 -0.45,-0.99 -0.99,-0.99 L10,4 L10,3 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v1 L1.99,4 c-0.54,0 -0.99,0.45 -0.99,0.99 c0,0.55 0.45,0.99 0.99,0.99 h10.18 C11.5,7.92 10.44,9.75 9,11.35 c-0.81,-0.89 -1.49,-1.86 -2.06,-2.88 c-0.16,-0.29 -0.45,-0.47 -0.78,-0.47 c-0.69,0 -1.13,0.75 -0.79,1.35 c0.63,1.13 1.4,2.21 2.3,3.21 L3.3,16.87 c-0.4,0.39 -0.4,1.03 0,1.42 c0.39,0.39 1.02,0.39 1.42,0 L9,14 l2.02,2.02 c0.51,0.51 1.38,0.32 1.63,-0.35 Z M17.5,10 c-0.6,0 -1.14,0.37 -1.35,0.94 l-3.67,9.8 c-0.24,0.61 0.22,1.26 0.87,1.26 c0.39,0 0.74,-0.24 0.88,-0.61 l0.89,-2.39 h4.75 l0.9,2.39 c0.14,0.36 0.49,0.61 0.88,0.61 c0.65,0 1.11,-0.65 0.88,-1.26 l-3.67,-9.8 c-0.22,-0.57 -0.76,-0.94 -1.36,-0.94 Z M15.88,17 l1.62,-4.33 L19.12,17 h-3.24 Z")
    }.also { _translate = it }

private var _trendingUp: ImageVector? = null

val Icons.Rounded.TrendingUp: ImageVector
    get() = _trendingUp ?: materialVector(
        name = "Rounded.TrendingUp",
    ) {
        materialPath("M16.85,6.85 l1.44,1.44 l-4.88,4.88 l-3.29,-3.29 c-0.39,-0.39 -1.02,-0.39 -1.41,0 l-6,6.01 c-0.39,0.39 -0.39,1.02 0,1.41 c0.39,0.39 1.02,0.39 1.41,0 L9.41,12 l3.29,3.29 c0.39,0.39 1.02,0.39 1.41,0 l5.59,-5.58 l1.44,1.44 c0.31,0.31 0.85,0.09 0.85,-0.35 V6.5 c0.01,-0.28 -0.21,-0.5 -0.49,-0.5 h-4.29 c-0.45,0 -0.67,0.54 -0.36,0.85 Z")
    }.also { _trendingUp = it }

private var _tune: ImageVector? = null

val Icons.Rounded.Tune: ImageVector
    get() = _tune ?: materialVector(
        name = "Rounded.Tune",
    ) {
        materialPath("M3,18 c0,0.55 0.45,1 1,1 h5 v-2 L4,17 c-0.55,0 -1,0.45 -1,1 Z M3,6 c0,0.55 0.45,1 1,1 h9 L13,5 L4,5 c-0.55,0 -1,0.45 -1,1 Z M13,20 v-1 h7 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 h-7 v-1 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v4 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 Z M7,10 v1 L4,11 c-0.55,0 -1,0.45 -1,1 s0.45,1 1,1 h3 v1 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-4 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 Z M21,12 c0,-0.55 -0.45,-1 -1,-1 h-9 v2 h9 c0.55,0 1,-0.45 1,-1 Z M16,9 c0.55,0 1,-0.45 1,-1 L17,7 h3 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 h-3 L17,4 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 v4 c0,0.55 0.45,1 1,1 Z")
    }.also { _tune = it }

private var _tv: ImageVector? = null

val Icons.Rounded.Tv: ImageVector
    get() = _tv ?: materialVector(
        name = "Rounded.Tv",
    ) {
        materialPath("M21,3 L3,3 c-1.1,0 -2,0.9 -2,2 v12 c0,1.1 0.9,2 2,2 h5 v1 c0,0.55 0.45,1 1,1 h6 c0.55,0 1,-0.45 1,-1 v-1 h5 c1.1,0 1.99,-0.9 1.99,-2 L23,5 c0,-1.1 -0.9,-2 -2,-2 Z M20,17 L4,17 c-0.55,0 -1,-0.45 -1,-1 L3,6 c0,-0.55 0.45,-1 1,-1 h16 c0.55,0 1,0.45 1,1 v10 c0,0.55 -0.45,1 -1,1 Z")
    }.also { _tv = it }

private var _upgrade: ImageVector? = null

val Icons.Rounded.Upgrade: ImageVector
    get() = _upgrade ?: materialVector(
        name = "Rounded.Upgrade",
    ) {
        materialPath("M16,19 L16,19 c0,0.55 -0.45,1 -1,1 H9 c-0.55,0 -1,-0.45 -1,-1 v0 c0,-0.55 0.45,-1 1,-1 h6 C15.55,18 16,18.45 16,19 Z M11,7.99 V15 c0,0.55 0.45,1 1,1 h0 c0.55,0 1,-0.45 1,-1 V7.99 h1.79 c0.45,0 0.67,-0.54 0.35,-0.85 l-2.79,-2.78 c-0.2,-0.19 -0.51,-0.19 -0.71,0 L8.86,7.14 C8.54,7.45 8.76,7.99 9.21,7.99 H11 Z")
    }.also { _upgrade = it }

private var _usb: ImageVector? = null

val Icons.Rounded.Usb: ImageVector
    get() = _usb ?: materialVector(
        name = "Rounded.Usb",
    ) {
        materialPath("M18,7 h-2 c-0.55,0 -1,0.45 -1,1 v2 c0,0.55 0.45,1 1,1 v2 h-3 V5 h1 c0.41,0 0.65,-0.47 0.4,-0.8 l-2,-2.67 c-0.2,-0.27 -0.6,-0.27 -0.8,0 l-2,2.67 c-0.25,0.33 -0.01,0.8 0.4,0.8 h1 v8 H8 v-2.07 c0.83,-0.44 1.38,-1.36 1.14,-2.43 c-0.17,-0.77 -0.77,-1.4 -1.52,-1.61 C6.15,6.48 4.8,7.59 4.8,9 c0,0.85 0.5,1.56 1.2,1.93 V13 c0,1.1 0.9,2 2,2 h3 v3.05 c-0.86,0.45 -1.39,1.42 -1.13,2.49 c0.18,0.75 0.79,1.38 1.54,1.58 c1.46,0.39 2.8,-0.7 2.8,-2.12 c0,-0.85 -0.49,-1.58 -1.2,-1.95 V15 h3 c1.1,0 2,-0.9 2,-2 v-2 c0.55,0 1,-0.45 1,-1 V8 C19,7.45 18.55,7 18,7 Z")
    }.also { _usb = it }

private var _verticalAlignTop: ImageVector? = null

val Icons.Rounded.VerticalAlignTop: ImageVector
    get() = _verticalAlignTop ?: materialVector(
        name = "Rounded.VerticalAlignTop",
    ) {
        materialPath("M9.21,11 H11 v9 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-9 h1.79 c0.45,0 0.67,-0.54 0.35,-0.85 l-2.79,-2.79 c-0.2,-0.2 -0.51,-0.2 -0.71,0 l-2.79,2.79 c-0.31,0.31 -0.09,0.85 0.36,0.85 Z M4,4 c0,0.55 0.45,1 1,1 h14 c0.55,0 1,-0.45 1,-1 s-0.45,-1 -1,-1 H5 c-0.55,0 -1,0.45 -1,1 Z")
    }.also { _verticalAlignTop = it }

private var _visibility: ImageVector? = null

val Icons.Rounded.Visibility: ImageVector
    get() = _visibility ?: materialVector(
        name = "Rounded.Visibility",
    ) {
        materialPath("M12,4 C7,4 2.73,7.11 1,11.5 C2.73,15.89 7,19 12,19 s9.27,-3.11 11,-7.5 C21.27,7.11 17,4 12,4 Z M12,16.5 c-2.76,0 -5,-2.24 -5,-5 s2.24,-5 5,-5 s5,2.24 5,5 s-2.24,5 -5,5 Z M12,8.5 c-1.66,0 -3,1.34 -3,3 s1.34,3 3,3 s3,-1.34 3,-3 s-1.34,-3 -3,-3 Z")
    }.also { _visibility = it }

private var _visibilityOff: ImageVector? = null

val Icons.Rounded.VisibilityOff: ImageVector
    get() = _visibilityOff ?: materialVector(
        name = "Rounded.VisibilityOff",
    ) {
        materialPath("M12,6.5 c2.76,0 5,2.24 5,5 c0,0.51 -0.1,1 -0.24,1.46 l3.06,3.06 c1.39,-1.23 2.49,-2.77 3.18,-4.53 C21.27,7.11 17,4 12,4 c-1.27,0 -2.49,0.2 -3.64,0.57 l2.17,2.17 c0.47,-0.14 0.96,-0.24 1.47,-0.24 Z M2.71,3.16 c-0.39,0.39 -0.39,1.02 0,1.41 l1.97,1.97 C3.06,7.83 1.77,9.53 1,11.5 C2.73,15.89 7,19 12,19 c1.52,0 2.97,-0.3 4.31,-0.82 l2.72,2.72 c0.39,0.39 1.02,0.39 1.41,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L4.13,3.16 c-0.39,-0.39 -1.03,-0.39 -1.42,0 Z M12,16.5 c-2.76,0 -5,-2.24 -5,-5 c0,-0.77 0.18,-1.5 0.49,-2.14 l1.57,1.57 c-0.03,0.18 -0.06,0.37 -0.06,0.57 c0,1.66 1.34,3 3,3 c0.2,0 0.38,-0.03 0.57,-0.07 L14.14,16 c-0.65,0.32 -1.37,0.5 -2.14,0.5 Z M14.97,11.17 c-0.15,-1.4 -1.25,-2.49 -2.64,-2.64 l2.64,2.64 Z")
    }.also { _visibilityOff = it }

private var _volumeOff: ImageVector? = null

val Icons.Rounded.VolumeOff: ImageVector
    get() = _volumeOff ?: materialVector(
        name = "Rounded.VolumeOff",
    ) {
        materialPath("M3.63,3.63 c-0.39,0.39 -0.39,1.02 0,1.41 L7.29,8.7 L7,9 L4,9 c-0.55,0 -1,0.45 -1,1 v4 c0,0.55 0.45,1 1,1 h3 l3.29,3.29 c0.63,0.63 1.71,0.18 1.71,-0.71 v-4.17 l4.18,4.18 c-0.49,0.37 -1.02,0.68 -1.6,0.91 c-0.36,0.15 -0.58,0.53 -0.58,0.92 c0,0.72 0.73,1.18 1.39,0.91 c0.8,-0.33 1.55,-0.77 2.22,-1.31 l1.34,1.34 c0.39,0.39 1.02,0.39 1.41,0 c0.39,-0.39 0.39,-1.02 0,-1.41 L5.05,3.63 c-0.39,-0.39 -1.02,-0.39 -1.42,0 Z M19,12 c0,0.82 -0.15,1.61 -0.41,2.34 l1.53,1.53 c0.56,-1.17 0.88,-2.48 0.88,-3.87 c0,-3.83 -2.4,-7.11 -5.78,-8.4 c-0.59,-0.23 -1.22,0.23 -1.22,0.86 v0.19 c0,0.38 0.25,0.71 0.61,0.85 C17.18,6.54 19,9.06 19,12 Z M10.29,5.71 l-0.17,0.17 L12,7.76 L12,6.41 c0,-0.89 -1.08,-1.33 -1.71,-0.7 Z M16.5,12 c0,-1.77 -1.02,-3.29 -2.5,-4.03 v1.79 l2.48,2.48 c0.01,-0.08 0.02,-0.16 0.02,-0.24 Z")
    }.also { _volumeOff = it }

private var _volumeUp: ImageVector? = null

val Icons.Rounded.VolumeUp: ImageVector
    get() = _volumeUp ?: materialVector(
        name = "Rounded.VolumeUp",
    ) {
        materialPath("M3,10 v4 c0,0.55 0.45,1 1,1 h3 l3.29,3.29 c0.63,0.63 1.71,0.18 1.71,-0.71 L12,6.41 c0,-0.89 -1.08,-1.34 -1.71,-0.71 L7,9 L4,9 c-0.55,0 -1,0.45 -1,1 Z M16.5,12 c0,-1.77 -1.02,-3.29 -2.5,-4.03 v8.05 c1.48,-0.73 2.5,-2.25 2.5,-4.02 Z M14,4.45 v0.2 c0,0.38 0.25,0.71 0.6,0.85 C17.18,6.53 19,9.06 19,12 s-1.82,5.47 -4.4,6.5 c-0.36,0.14 -0.6,0.47 -0.6,0.85 v0.2 c0,0.63 0.63,1.07 1.21,0.85 C18.6,19.11 21,15.84 21,12 s-2.4,-7.11 -5.79,-8.4 c-0.58,-0.23 -1.21,0.22 -1.21,0.85 Z")
    }.also { _volumeUp = it }

private var _warningAmber: ImageVector? = null

val Icons.Rounded.WarningAmber: ImageVector
    get() = _warningAmber ?: materialVector(
        name = "Rounded.WarningAmber",
    ) {
        materialPath("M12,5.99 L19.53,19 L4.47,19 L12,5.99 M2.74,18 c-0.77,1.33 0.19,3 1.73,3 h15.06 c1.54,0 2.5,-1.67 1.73,-3 L13.73,4.99 c-0.77,-1.33 -2.69,-1.33 -3.46,0 L2.74,18 Z M11,11 v2 c0,0.55 0.45,1 1,1 s1,-0.45 1,-1 v-2 c0,-0.55 -0.45,-1 -1,-1 s-1,0.45 -1,1 Z M11,16 h2 v2 h-2 Z")
    }.also { _warningAmber = it }

private var _watch: ImageVector? = null

val Icons.Rounded.Watch: ImageVector
    get() = _watch ?: materialVector(
        name = "Rounded.Watch",
    ) {
        materialPath("M20,12 c0,-2.54 -1.19,-4.81 -3.04,-6.27 l-0.68,-4.06 C16.12,0.71 15.28,0 14.31,0 H9.7 c-0.98,0 -1.82,0.71 -1.98,1.67 l-0.67,4.06 C5.19,7.19 4,9.45 4,12 s1.19,4.81 3.05,6.27 l0.67,4.06 c0.16,0.96 1,1.67 1.98,1.67 h4.61 c0.98,0 1.81,-0.71 1.97,-1.67 l0.68,-4.06 C18.81,16.81 20,14.54 20,12 Z M6,12 c0,-3.31 2.69,-6 6,-6 s6,2.69 6,6 s-2.69,6 -6,6 s-6,-2.69 -6,-6 Z")
    }.also { _watch = it }

private var _waves: ImageVector? = null

val Icons.Rounded.Waves: ImageVector
    get() = _waves ?: materialVector(
        name = "Rounded.Waves",
    ) {
        materialPath("M17,16.99 c-1.35,0 -2.2,0.42 -2.95,0.8 c-0.65,0.33 -1.18,0.6 -2.05,0.6 c-0.9,0 -1.4,-0.25 -2.05,-0.6 c-0.75,-0.38 -1.57,-0.8 -2.95,-0.8 s-2.2,0.42 -2.95,0.8 c-0.43,0.22 -0.81,0.41 -1.27,0.52 c-0.45,0.1 -0.78,0.46 -0.78,0.91 v0.1 c0,0.6 0.56,1.03 1.14,0.91 c0.74,-0.15 1.3,-0.43 1.81,-0.69 c0.65,-0.33 1.17,-0.6 2.05,-0.6 s1.4,0.25 2.05,0.6 c0.75,0.38 1.57,0.8 2.95,0.8 s2.2,-0.42 2.95,-0.8 c0.65,-0.33 1.18,-0.6 2.05,-0.6 c0.9,0 1.4,0.25 2.05,0.6 c0.52,0.26 1.08,0.55 1.83,0.7 c0.58,0.11 1.12,-0.33 1.12,-0.91 v-0.09 c0,-0.46 -0.34,-0.82 -0.79,-0.92 c-0.46,-0.1 -0.83,-0.29 -1.26,-0.52 c-0.75,-0.39 -1.6,-0.81 -2.95,-0.81 Z M17,12.54 c-1.35,0 -2.2,0.43 -2.95,0.8 c-0.65,0.32 -1.18,0.6 -2.05,0.6 c-0.9,0 -1.4,-0.25 -2.05,-0.6 c-0.75,-0.38 -1.57,-0.8 -2.95,-0.8 s-2.2,0.43 -2.95,0.8 c-0.43,0.21 -0.81,0.41 -1.28,0.52 c-0.44,0.1 -0.77,0.46 -0.77,0.91 v0.1 c0,0.59 0.54,1.03 1.12,0.91 c0.75,-0.15 1.31,-0.44 1.83,-0.69 c0.65,-0.35 1.15,-0.6 2.05,-0.6 s1.4,0.25 2.05,0.6 c0.75,0.38 1.57,0.8 2.95,0.8 s2.2,-0.43 2.95,-0.8 c0.65,-0.35 1.15,-0.6 2.05,-0.6 s1.4,0.25 2.05,0.6 c0.52,0.26 1.08,0.55 1.83,0.7 c0.58,0.11 1.12,-0.33 1.12,-0.92 v-0.09 c0,-0.46 -0.34,-0.82 -0.79,-0.92 c-0.46,-0.1 -0.83,-0.29 -1.26,-0.52 c-0.75,-0.38 -1.6,-0.8 -2.95,-0.8 Z M19.95,4.46 c-0.75,-0.38 -1.58,-0.8 -2.95,-0.8 s-2.2,0.42 -2.95,0.8 c-0.65,0.32 -1.18,0.6 -2.05,0.6 c-0.9,0 -1.4,-0.25 -2.05,-0.6 c-0.75,-0.37 -1.57,-0.8 -2.95,-0.8 s-2.2,0.42 -2.95,0.8 c-0.43,0.22 -0.81,0.41 -1.27,0.52 c-0.45,0.1 -0.78,0.46 -0.78,0.91 v0.07 c0,0.6 0.54,1.04 1.12,0.92 c0.75,-0.15 1.31,-0.44 1.83,-0.69 c0.65,-0.33 1.17,-0.6 2.05,-0.6 s1.4,0.25 2.05,0.6 c0.75,0.38 1.57,0.8 2.95,0.8 s2.2,-0.43 2.95,-0.8 c0.65,-0.32 1.18,-0.6 2.05,-0.6 c0.9,0 1.4,0.25 2.05,0.6 c0.52,0.26 1.08,0.55 1.83,0.7 c0.58,0.11 1.12,-0.33 1.12,-0.92 v-0.09 c0,-0.46 -0.34,-0.82 -0.79,-0.92 c-0.46,-0.1 -0.83,-0.28 -1.26,-0.5 Z M17,8.09 c-1.35,0 -2.2,0.43 -2.95,0.8 c-0.65,0.35 -1.15,0.6 -2.05,0.6 s-1.4,-0.25 -2.05,-0.6 c-0.75,-0.38 -1.57,-0.8 -2.95,-0.8 s-2.2,0.43 -2.95,0.8 c-0.43,0.23 -0.8,0.42 -1.26,0.52 c-0.45,0.1 -0.79,0.46 -0.79,0.92 v0.09 c0,0.59 0.54,1.03 1.12,0.91 c0.75,-0.15 1.31,-0.44 1.83,-0.69 c0.65,-0.32 1.18,-0.6 2.05,-0.6 s1.4,0.25 2.05,0.6 c0.75,0.38 1.57,0.8 2.95,0.8 s2.2,-0.43 2.95,-0.8 c0.65,-0.32 1.18,-0.6 2.05,-0.6 c0.9,0 1.4,0.25 2.05,0.6 c0.52,0.26 1.08,0.55 1.83,0.7 c0.58,0.11 1.12,-0.33 1.12,-0.91 v-0.09 c0,-0.46 -0.34,-0.82 -0.79,-0.92 c-0.46,-0.1 -0.83,-0.29 -1.26,-0.52 c-0.75,-0.39 -1.6,-0.81 -2.95,-0.81 Z")
    }.also { _waves = it }

private var _webAssetOff: ImageVector? = null

val Icons.Rounded.WebAssetOff: ImageVector
    get() = _webAssetOff ?: materialVector(
        name = "Rounded.WebAssetOff",
    ) {
        materialPath("M6.83,4 H20 c1.11,0 2,0.9 2,2 v12 c0,0.34 -0.09,0.66 -0.23,0.94 L20,17.17 V8 h-9.17 L6.83,4 Z M19.78,22.61 L17.17,20 H4 c-1.11,0 -2,-0.9 -2,-2 V6 c0,-0.34 0.08,-0.66 0.23,-0.94 L1.39,4.22 C1,3.83 1,3.2 1.39,2.81 l0,0 c0.39,-0.39 1.02,-0.39 1.41,0 l18.38,18.38 c0.39,0.39 0.39,1.02 0,1.41 l0,0 C20.8,23 20.17,23 19.78,22.61 Z M15.17,18 l-10,-10 H4 v10 H15.17 Z")
    }.also { _webAssetOff = it }

private var _wifi: ImageVector? = null

val Icons.Rounded.Wifi: ImageVector
    get() = _wifi ?: materialVector(
        name = "Rounded.Wifi",
    ) {
        materialPath("M2.06,10.06 c0.51,0.51 1.32,0.56 1.87,0.1 c4.67,-3.84 11.45,-3.84 16.13,-0.01 c0.56,0.46 1.38,0.42 1.89,-0.09 c0.59,-0.59 0.55,-1.57 -0.1,-2.1 c-5.71,-4.67 -13.97,-4.67 -19.69,0 c-0.65,0.52 -0.7,1.5 -0.1,2.1 Z M9.82,17.82 l1.47,1.47 c0.39,0.39 1.02,0.39 1.41,0 l1.47,-1.47 c0.47,-0.47 0.37,-1.28 -0.23,-1.59 c-1.22,-0.63 -2.68,-0.63 -3.91,0 c-0.57,0.31 -0.68,1.12 -0.21,1.59 Z M6.09,14.09 c0.49,0.49 1.26,0.54 1.83,0.13 c2.44,-1.73 5.72,-1.73 8.16,0 c0.57,0.4 1.34,0.36 1.83,-0.13 l0.01,-0.01 c0.6,-0.6 0.56,-1.62 -0.13,-2.11 c-3.44,-2.49 -8.13,-2.49 -11.58,0 c-0.69,0.5 -0.73,1.51 -0.12,2.12 Z")
    }.also { _wifi = it }
