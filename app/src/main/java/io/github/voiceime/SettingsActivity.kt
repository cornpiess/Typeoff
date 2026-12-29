package io.github.voiceime

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import io.github.voiceime.model.ModelStore

class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            fitsSystemWindows = true
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            setTextColor(getColor(R.color.on_surface))
            setPadding(0, 48, 0, 32)
        })
        root.addView(TextView(this).apply {
            text = "联网权限只用于下载模型。你的语音和文字只在本机处理，不会上传。"
            setTextColor(getColor(R.color.on_surface_variant))
            setPadding(0, 0, 0, 32)
        })
        root.addView(button("1. 授予麦克风权限") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        })
        root.addView(button("2. 启用输入法") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        root.addView(button("3. 切换输入法") {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        })
        root.addView(button("导入润色模型（.litertlm）") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
            startActivityForResult(intent, REQUEST_MODEL)
        })
        setContentView(root)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode != REQUEST_MODEL || resultCode != RESULT_OK || uri == null) return
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (name?.endsWith(".litertlm") != true) {
            toast("只支持 .litertlm 格式")
            return
        }
        toast("正在导入…")
        val context = applicationContext
        Thread {
            val result = runCatching { ModelStore.importPolishModel(context, uri) }
            runOnUiThread {
                toast(if (result.isSuccess) "导入完成" else "导入失败：${result.exceptionOrNull()?.message}")
            }
        }.start()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun button(label: String, action: () -> Unit) = MaterialButton(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private companion object {
        const val REQUEST_MIC = 1
        const val REQUEST_MODEL = 2
    }
}
