package io.github.cornpiess.typeoff.settings

import android.app.ActivityManager
import android.content.Context
import io.github.cornpiess.typeoff.ai.Preset
import java.util.Locale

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

    var preset: Preset
        get() = Preset.entries.firstOrNull { it.name == store.getString("preset", null) } ?: Preset.LIGHT
        set(value) = store.edit().putString("preset", value.name).apply()

    var customPrompt: String
        get() = store.getString("prompt", "").orEmpty()
        set(value) = store.edit().putString("prompt", value).apply()

    /** 中文环境默认带拼音键盘，其他语言默认关闭。 */
    var chineseKeyboard: Boolean
        get() = store.getBoolean("chinese", Locale.getDefault().language == "zh")
        set(value) = store.edit().putBoolean("chinese", value).apply()

    /** 上次用的键盘。 */
    var keyboardMode: String
        get() = store.getString("mode", "VOICE").orEmpty()
        set(value) = store.edit().putString("mode", value).apply()
}
