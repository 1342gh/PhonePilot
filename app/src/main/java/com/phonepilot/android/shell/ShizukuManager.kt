package com.phonepilot.android.shell

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

object ShizukuManager {
    private const val REQUEST_CODE = 1001

    private val _state = MutableStateFlow(false)
    val state: StateFlow<Boolean> = _state.asStateFlow()

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        _state.value = result == PackageManager.PERMISSION_GRANTED
    }

    fun register(context: Context) {
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener)
        } catch (_: Exception) {
        }
        refresh()
    }

    fun refresh() {
        _state.value = isAvailable()
    }

    fun isBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Exception) {
        false
    }

    fun hasPermission(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) {
        false
    }

    fun isAvailable(): Boolean = isBinderAlive() && hasPermission()

    fun requestPermissionIfNeeded() {
        if (isBinderAlive() && !hasPermission()) {
            try {
                Shizuku.requestPermission(REQUEST_CODE)
            } catch (_: Exception) {
            }
        }
    }
}
