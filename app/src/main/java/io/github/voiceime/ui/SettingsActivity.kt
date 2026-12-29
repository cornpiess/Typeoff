package io.github.voiceime.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.voiceime.R
import io.github.voiceime.model.ModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { VoiceImeTheme { SettingsScreen() } }
    }
}

@Composable
private fun SettingsScreen() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        context.toast(if (granted) "已授予麦克风权限" else "未授予麦克风权限")
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                context.toast(withContext(Dispatchers.IO) { importModel(context, uri) })
                importing = false
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(
                "联网权限只用于下载模型。你的语音和文字只在本机处理，不会上传。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val wide = Modifier.fillMaxWidth()
            Button(onClick = { microphone.launch(Manifest.permission.RECORD_AUDIO) }, modifier = wide) {
                Text("1. 授予麦克风权限")
            }
            Button(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                modifier = wide,
            ) { Text("2. 启用输入法") }
            Button(
                onClick = { context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
                modifier = wide,
            ) { Text("3. 切换输入法") }
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = wide, enabled = !importing) {
                Text(if (importing) "正在导入…" else "导入润色模型（.litertlm）")
            }
        }
    }
}

private fun importModel(context: Context, uri: Uri): String {
    val result = runCatching {
        val name = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        require(name?.endsWith(".litertlm") == true) { "只支持 .litertlm 格式" }
        ModelStore.importPolishModel(context, uri)
    }
    return if (result.isSuccess) "导入完成" else "导入失败：${result.exceptionOrNull()?.message}"
}

private fun Context.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
