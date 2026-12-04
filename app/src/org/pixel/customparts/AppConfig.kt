package org.pixel.customparts

import android.os.SystemProperties

object AppConfig {
    val ENABLE_THERMALS: Boolean
        get() = SystemProperties.getBoolean("persist.sys.pixelparts.thermal_available", false)

    /**
     * True when built for a google/ vendor tree (Pixel-only extras: saturation
     * and HBM UI, IMS addon). Set at build time via PRODUCT_SYSTEM_EXT_PROPERTIES.
     */
    val IS_GOOGLE_VENDOR: Boolean
        get() = SystemProperties.getBoolean("persist.sys.pixelparts.google_vendor", false)
}