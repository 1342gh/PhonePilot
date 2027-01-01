package com.phonepilot.android.service

import android.content.pm.ServiceInfo
import android.os.Build

/**
 * "specialUse" is an Android 14+ foreground-service type. Passing that unknown bit to
 * startForeground on Android 11-13 can be rejected; those releases use the legacy type-less call.
 */
internal fun specialUseForegroundType(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
    } else {
        0
    }
