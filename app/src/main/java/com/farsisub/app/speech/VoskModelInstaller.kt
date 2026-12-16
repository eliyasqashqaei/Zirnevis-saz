package com.farsisub.app.speech

import android.content.Context
import java.io.File

/**
 * Backward-compatible helper for the bundled English Vosk model.
 * New code should use [SpeechModelManager] and [SpeechModels] directly.
 */
object VoskModelInstaller {
    fun modelDir(context: Context): File =
        SpeechModelManager.modelDir(context, SpeechModels.byId(SpeechModels.DEFAULT_ID))

    fun isReady(context: Context): Boolean =
        SpeechModelManager.isInstalled(context, SpeechModels.byId(SpeechModels.DEFAULT_ID))

    @Synchronized
    fun ensureInstalled(context: Context): File =
        SpeechModelManager.ensureInstalled(context, SpeechModels.DEFAULT_ID)
}
