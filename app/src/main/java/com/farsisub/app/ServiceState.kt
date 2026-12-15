package com.farsisub.app

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

enum class RunMode { NONE, LIVE, MIC }

enum class SubtitleStatus {
    IDLE,
    PREPARING,
    RECEIVING,
    RECOGNIZING,
    TRANSLATING,
    SHOWING,
    PERMISSION_ERROR,
    MODEL_ERROR,
    INTERNET_ERROR,
    ERROR
}

data class ServiceSnapshot(
    val running: Boolean = false,
    val mode: RunMode = RunMode.NONE,
    val status: SubtitleStatus = SubtitleStatus.IDLE,
    val detail: String = "آماده به کار",
    val english: String = "",
    val persian: String = "",
    val overlayVisible: Boolean = true
)

/**
 * In-process state shared by the foreground service and the UI.
 * The service posts updates; activities and fragments observe them.
 */
object ServiceState {
    private val _liveData = MutableLiveData(ServiceSnapshot())
    val liveData: LiveData<ServiceSnapshot> get() = _liveData

    fun current(): ServiceSnapshot = _liveData.value ?: ServiceSnapshot()

    fun set(snapshot: ServiceSnapshot) {
        _liveData.postValue(snapshot)
    }

    fun update(transform: (ServiceSnapshot) -> ServiceSnapshot) {
        _liveData.postValue(transform(current()))
    }
}
