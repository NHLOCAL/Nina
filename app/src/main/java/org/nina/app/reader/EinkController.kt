package org.nina.app.reader

import android.view.View

/** Android remains usable without an Onyx framework. Hardware behavior needs a BOOX test. */
class EinkController(private val view: View) {
    private val onyx = runCatching { Class.forName("com.onyx.android.sdk.api.device.epd.EpdController") }.getOrNull()
    private val modeClass = runCatching { Class.forName("com.onyx.android.sdk.api.device.epd.UpdateMode") }.getOrNull()
    private var turns = 0
    val onyxAvailable: Boolean get() = onyx != null
    val supportedModes: List<String> get() = if (onyx == null) emptyList() else modeClass?.enumConstants.orEmpty()
        .map { (it as Enum<*>).name }.filter { it in listOf("GU", "REGAL", "GC") }

    fun setMode(name: String): Boolean = runCatching {
        val controller = onyx ?: return@runCatching false
        val modeType = modeClass ?: return@runCatching false
        val mode = modeType.enumConstants?.firstOrNull { (it as Enum<*>).name == name } ?: return@runCatching false
        controller.getMethod("setViewDefaultUpdateMode", View::class.java, modeType).invoke(null, view, mode)
        true
    }.getOrDefault(false)

    fun pageTurn(refreshEvery: Int) {
        turns++
        if (refreshEvery > 0 && turns % refreshEvery == 0) fullRefresh() else view.invalidate()
    }

    fun fullRefresh(): Boolean {
        val invoked = onyx?.let { controller ->
            runCatching {
                val mode = modeClass ?: return@runCatching false
                val full = mode.enumConstants?.firstOrNull { (it as Enum<*>).name == "GC" }
                    ?: return@runCatching false
                controller.getMethod("invalidate", View::class.java, mode).invoke(null, view, full)
                true
            }.getOrDefault(false)
        } ?: false
        if (!invoked) view.invalidate()
        return invoked
    }
}
