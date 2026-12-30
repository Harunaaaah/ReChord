package com.music.bitchord.extension

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import android.os.Process
import android.view.LayoutInflater
import dalvik.system.DexClassLoader
import java.io.File

/** An extension's classes. ReChord's own come first, so both sides mean the same `Song`. */
internal class ExtensionClassLoader(apk: File, parent: ClassLoader) :
    DexClassLoader(apk.path, null, nativeLibraries(apk), parent) {

    /** Whether [className] is code of this extension that has run. */
    fun owns(className: String): Boolean = findLoadedClass(className)?.classLoader === this

    private companion object {
        /** Read straight from the file, where a current build puts them uncompressed. */
        fun nativeLibraries(apk: File): String {
            val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
            return abis.joinToString(File.pathSeparator) { "${apk.path}!/lib/$it" }
        }
    }
}

/** [base] with an extension's resources and classes in place of ReChord's. */
internal class ExtensionContext(
    base: Context,
    private val resources: Resources,
    private val loader: ClassLoader,
) : ContextWrapper(base) {
    private val ownTheme by lazy {
        resources.newTheme().apply { applyStyle(android.R.style.Theme_DeviceDefault, true) }
    }
    private val inflater by lazy { LayoutInflater.from(baseContext).cloneInContext(this) }

    override fun getResources(): Resources = resources
    override fun getAssets(): AssetManager = resources.assets
    override fun getClassLoader(): ClassLoader = loader
    override fun getTheme(): Resources.Theme = ownTheme
    override fun getSystemService(name: String): Any? =
        if (name == LAYOUT_INFLATER_SERVICE) inflater else super.getSystemService(name)
}

internal fun Application.resourcesOf(apk: File, packageName: String): Resources {
    val info = ApplicationInfo(applicationInfo).also {
        it.packageName = packageName
        it.sourceDir = apk.path
        it.publicSourceDir = apk.path
        it.splitSourceDirs = null
        it.splitPublicSourceDirs = null
    }
    return packageManager.getResourcesForApplication(info)
}
