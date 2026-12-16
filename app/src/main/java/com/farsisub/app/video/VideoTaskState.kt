package com.farsisub.app.video

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

/** One synchronized subtitle cue. Times are milliseconds from the start of the video. */
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

enum class VideoStage { IDLE, PREPARING, TRANSCRIBING, TRANSLATING, SAVING, DONE, ERROR, CANCELLED }

data class VideoTaskState(
    val running: Boolean = false,
    val stage: VideoStage = VideoStage.IDLE,
    val progress: Int = 0,
    val title: String = "",
    val detail: String = "برای شروع، یک ویدیو از حافظهٔ گوشی انتخاب کنید.",
    val error: String = "",
    val videoUri: String = "",
    val videoName: String = "",
    val outputName: String = "",
    val outputPath: String = "",
    val outputUri: String = "",
    val srtContent: String = "",
    val cues: List<SubtitleCue> = emptyList(),
    val languageCode: String = "en"
)

/** Shared state between the video processing foreground service and the UI. */
object VideoState {
    private val _liveData = MutableLiveData(VideoTaskState())
    val liveData: LiveData<VideoTaskState> get() = _liveData

    fun current(): VideoTaskState = _liveData.value ?: VideoTaskState()

    fun set(state: VideoTaskState) {
        _liveData.postValue(state)
    }

    fun update(transform: (VideoTaskState) -> VideoTaskState) {
        _liveData.postValue(transform(current()))
    }
}
