package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarPresentation
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.StreamPolicy
import io.github.elumalaioorsevagan.talkingavatar.render.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Hybrid presentation policy:
 * - expanded and visible → connect the stream; keep showing the on-device avatar until it's Live
 * - collapsed or not visible → show on-device at once; disconnect after the keep-alive delay
 *   (covers rotation and short app switches, because cloud start-up is slow)
 * - connect timeout or failure → stay on-device, report once, no retry until the next expansion
 */
internal class HybridStreamController(
    private val scope: CoroutineScope,
    private val policy: StreamPolicy,
    private val session: AvatarStreamSession,
    private val onError: (AvatarError) -> Unit,
) {
    private val _presentation = MutableStateFlow(AvatarPresentation.OnDevice)
    val presentation: StateFlow<AvatarPresentation> = _presentation.asStateFlow()

    private var wantStream = false
    private var gaveUp = false
    private var keepAliveJob: Job? = null
    private var timeoutJob: Job? = null
    private var reportedFailure = false

    init {
        scope.launch { session.state.collect(::onStreamState) }
    }

    fun update(expanded: Boolean, visible: Boolean) {
        val want = expanded && visible
        if (want == wantStream) return
        wantStream = want
        if (want) {
            keepAliveJob?.cancel()
            gaveUp = false
            reportedFailure = false
            if (session.state.value is StreamState.Live) {
                _presentation.value = AvatarPresentation.Stream
            } else if (policy.prewarmOnExpand) {
                connect()
            }
        } else {
            _presentation.value = AvatarPresentation.OnDevice
            timeoutJob?.cancel()
            keepAliveJob?.cancel()
            keepAliveJob = scope.launch {
                delay(policy.keepAliveAfterCollapseMs)
                session.disconnect()
            }
        }
    }

    private fun connect() {
        when (session.state.value) {
            is StreamState.Connecting, StreamState.Live -> Unit
            else -> session.connect()
        }
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(policy.connectTimeoutMs)
            if (session.state.value !is StreamState.Live) {
                gaveUp = true
                session.disconnect()
                report(AvatarError.NetworkError("Avatar stream not live after ${policy.connectTimeoutMs} ms; staying on-device"))
            }
        }
    }

    private fun onStreamState(state: StreamState) {
        when (state) {
            StreamState.Live -> {
                timeoutJob?.cancel()
                if (wantStream && !gaveUp) _presentation.value = AvatarPresentation.Stream
            }
            is StreamState.Failed -> {
                timeoutJob?.cancel()
                _presentation.value = AvatarPresentation.OnDevice
                if (wantStream) report(state.error)
            }
            StreamState.Closed, StreamState.Idle, is StreamState.Connecting ->
                _presentation.value = AvatarPresentation.OnDevice
        }
    }

    private fun report(error: AvatarError) {
        if (reportedFailure) return
        reportedFailure = true
        onError(error)
    }
}
