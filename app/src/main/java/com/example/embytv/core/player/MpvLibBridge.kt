package com.example.embytv.core.player

import android.content.Context
import android.view.Surface
import dev.jdtech.mpv.MPVLib

/** Production [MpvBridge] backed by `dev.jdtech.mpv:libmpv`. */
object MpvLibBridge : MpvBridge.Factory {

    override fun create(context: Context): MpvBridge = Impl(checkNotNull(MPVLib.create(context)))

    private class Impl(private val lib: MPVLib) : MpvBridge {
        private val adapters = mutableMapOf<MpvBridge.EventObserver, MPVLib.EventObserver>()

        override fun init() = lib.init()
        override fun destroy() = lib.destroy()
        override fun setOptionString(name: String, value: String): Int =
            lib.setOptionString(name, value)

        override fun attachSurface(surface: Surface) = lib.attachSurface(surface)
        override fun detachSurface() = lib.detachSurface()
        override fun command(vararg args: String) = lib.command(args.toList().toTypedArray())
        override fun getPropertyInt(name: String): Int? = lib.getPropertyInt(name)
        override fun getPropertyDouble(name: String): Double? = lib.getPropertyDouble(name)
        override fun getPropertyBoolean(name: String): Boolean? = lib.getPropertyBoolean(name)
        override fun getPropertyString(name: String): String? = lib.getPropertyString(name)
        override fun setPropertyInt(name: String, value: Int) = lib.setPropertyInt(name, value)
        override fun setPropertyDouble(name: String, value: Double) =
            lib.setPropertyDouble(name, value)

        override fun setPropertyString(name: String, value: String) =
            lib.setPropertyString(name, value)

        override fun observeProperty(name: String, format: Int) = lib.observeProperty(name, format)

        override fun addObserver(observer: MpvBridge.EventObserver) {
            val adapter = object : MPVLib.EventObserver {
                override fun event(eventId: Int) = observer.event(eventId)
                override fun eventProperty(property: String) = observer.eventProperty(property)
                override fun eventProperty(property: String, value: Long) =
                    observer.eventProperty(property, value)

                override fun eventProperty(property: String, value: Double) =
                    observer.eventProperty(property, value)

                override fun eventProperty(property: String, value: Boolean) =
                    observer.eventProperty(property, value)

                override fun eventProperty(property: String, value: String) =
                    observer.eventProperty(property, value)
            }
            adapters[observer] = adapter
            lib.addObserver(adapter)
        }

        override fun removeObserver(observer: MpvBridge.EventObserver) {
            adapters.remove(observer)?.let(lib::removeObserver)
        }
    }
}
