package com.example.embytv.core.player

import android.content.Context
import android.view.Surface

/**
 * Thin abstraction over the third-party libmpv binding.
 *
 * Only [MpvLibBridge] touches `dev.jdtech.mpv.MPVLib`; JVM tests substitute a fake bridge and
 * never load native libraries.
 */
interface MpvBridge {
    fun init()
    fun destroy()
    fun setOptionString(name: String, value: String): Int
    fun attachSurface(surface: Surface)
    fun detachSurface()
    fun command(vararg args: String)
    fun getPropertyInt(name: String): Int?
    fun getPropertyDouble(name: String): Double?
    fun getPropertyBoolean(name: String): Boolean?
    fun getPropertyString(name: String): String?
    fun setPropertyInt(name: String, value: Int)
    fun setPropertyDouble(name: String, value: Double) {}
    fun setPropertyString(name: String, value: String) {}
    fun observeProperty(name: String, format: Int)
    fun addObserver(observer: EventObserver)
    fun removeObserver(observer: EventObserver)

    interface EventObserver {
        fun event(eventId: Int) = Unit
        fun eventProperty(name: String) = Unit
        fun eventProperty(name: String, value: Long) = Unit
        fun eventProperty(name: String, value: Double) = Unit
        fun eventProperty(name: String, value: Boolean) = Unit
        fun eventProperty(name: String, value: String) = Unit
    }

    fun interface Factory {
        fun create(context: Context): MpvBridge
    }
}
