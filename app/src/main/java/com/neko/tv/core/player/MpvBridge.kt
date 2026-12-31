package com.neko.tv.core.player

import android.content.Context
import android.view.Surface

/**
 * Thin abstraction over the third-party libmpv binding.
 *
 * Only [MpvLibBridge] touches `dev.jdtech.mpv.MPVLib`; JVM tests substitute a fake bridge and
 * never load native libraries. Methods that the binding reports as void return an Int status
 * in this abstraction (0 = call accepted, non-zero = failure) so the engine can check results.
 */
interface MpvBridge {
    fun init(): Int
    fun destroy()
    fun setOptionString(name: String, value: String): Int

    /** Runtime option update via mpv's `options/<name>` property (e.g. http-header-fields). */
    fun setRuntimeOptionString(name: String, value: String): Int
    fun attachSurface(surface: Surface)
    fun detachSurface()
    fun command(vararg args: String): Int
    fun getPropertyInt(name: String): Int?
    fun getPropertyDouble(name: String): Double?
    fun getPropertyBoolean(name: String): Boolean?
    fun getPropertyString(name: String): String?
    fun setPropertyInt(name: String, value: Int): Int
    fun setPropertyDouble(name: String, value: Double): Int
    fun setPropertyString(name: String, value: String): Int
    fun observeProperty(name: String, format: Int): Int
    fun addObserver(observer: EventObserver)
    fun removeObserver(observer: EventObserver)
    fun addLogObserver(observer: LogObserver) {}
    fun removeLogObserver(observer: LogObserver) {}

    interface EventObserver {
        fun event(eventId: Int) = Unit
        fun eventProperty(name: String) = Unit
        fun eventProperty(name: String, value: Long) = Unit
        fun eventProperty(name: String, value: Double) = Unit
        fun eventProperty(name: String, value: Boolean) = Unit
        fun eventProperty(name: String, value: String) = Unit
    }

    interface LogObserver {
        fun logMessage(prefix: String, level: Int, text: String)
    }

    fun interface Factory {
        fun create(context: Context): MpvBridge
    }
}
