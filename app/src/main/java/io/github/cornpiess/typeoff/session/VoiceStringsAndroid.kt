package io.github.cornpiess.typeoff.session

import android.content.Context
import io.github.cornpiess.typeoff.R

fun Context.voiceStrings() = VoiceStrings(
    idle = getString(R.string.voice_idle),
    recording = getString(R.string.voice_recording),
    releaseCancel = getString(R.string.voice_release_cancel),
    starting = getString(R.string.voice_starting),
    recordFailed = getString(R.string.voice_record_failed),
    recognizing = getString(R.string.voice_recognizing),
    organizing = getString(R.string.voice_organizing),
    aiExited = getString(R.string.voice_ai_exited),
    cursorMoved = getString(R.string.voice_cursor_moved),
    nothing = getString(R.string.voice_nothing),
    fieldChanged = getString(R.string.voice_field_changed),
    timeout = getString(R.string.voice_timeout),
)
