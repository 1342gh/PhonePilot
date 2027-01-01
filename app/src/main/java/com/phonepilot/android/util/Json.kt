package com.phonepilot.android.util

import kotlinx.serialization.json.Json

object Json {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        isLenient = false
    }
}
