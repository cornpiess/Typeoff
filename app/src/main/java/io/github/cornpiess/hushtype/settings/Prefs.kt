package io.github.cornpiess.hushtype.settings

import android.app.ActivityManager
import android.content.Context

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val memory = ActivityManager.MemoryInfo().also {
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
    }

    /** 标称 8GB 的手机实际约 7.4GiB；更小内存默认不开启整理。 */
    val recommendsPolish = memory.totalMem >= 7L * 1024 * 1024 * 1024

    var polishEnabled: Boolean
        get() = store.getBoolean("polish", recommendsPolish)
        set(value) = store.edit().putBoolean("polish", value).apply()
}
