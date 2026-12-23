package io.selfupdate.core.internal

import io.selfupdate.core.InternalSelfUpdateApi
import io.selfupdate.core.UpdateState
import io.selfupdate.core.UpdateState.Type
import io.selfupdate.core.UpdateState.Type.CANCELLED
import io.selfupdate.core.UpdateState.Type.CHECKING
import io.selfupdate.core.UpdateState.Type.COMPLETED
import io.selfupdate.core.UpdateState.Type.DOWNLOADING
import io.selfupdate.core.UpdateState.Type.DOWNLOAD_QUEUED
import io.selfupdate.core.UpdateState.Type.FAILED
import io.selfupdate.core.UpdateState.Type.IDLE
import io.selfupdate.core.UpdateState.Type.INSTALLING
import io.selfupdate.core.UpdateState.Type.READY_TO_INSTALL
import io.selfupdate.core.UpdateState.Type.UPDATE_AVAILABLE
import io.selfupdate.core.UpdateState.Type.UP_TO_DATE
import io.selfupdate.core.UpdateState.Type.VERIFYING
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Thread-safe holder that only accepts transitions that make sense. */
@InternalSelfUpdateApi
public class UpdateStateMachine {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)

    public val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    /** Moves to [next] and returns `true`, or returns `false` if that is not allowed. */
    public fun transitionTo(next: UpdateState): Boolean {
        while (true) {
            val current = mutableState.value
            if (next.type !in allowed.getValue(current.type)) return false
            if (mutableState.compareAndSet(current, next)) return true
        }
    }

    /** Returns to [UpdateState.Idle] unconditionally, for re-initialization. */
    public fun reset() {
        mutableState.value = UpdateState.Idle
    }

    private companion object {
        val allowed: Map<Type, Set<Type>> = mapOf(
            // From IDLE anything persisted by a previous process can be restored.
            IDLE to Type.entries.toSet() - INSTALLING - CANCELLED,
            CHECKING to setOf(IDLE, UP_TO_DATE, UPDATE_AVAILABLE, READY_TO_INSTALL, FAILED),
            UP_TO_DATE to setOf(IDLE, CHECKING),
            UPDATE_AVAILABLE to setOf(IDLE, CHECKING, DOWNLOAD_QUEUED, READY_TO_INSTALL),
            DOWNLOAD_QUEUED to setOf(DOWNLOADING, VERIFYING, FAILED, CANCELLED),
            DOWNLOADING to setOf(DOWNLOADING, DOWNLOAD_QUEUED, VERIFYING, FAILED, CANCELLED),
            VERIFYING to setOf(READY_TO_INSTALL, FAILED, CANCELLED),
            READY_TO_INSTALL to setOf(IDLE, CHECKING, DOWNLOAD_QUEUED, INSTALLING, FAILED),
            INSTALLING to setOf(INSTALLING, READY_TO_INSTALL, COMPLETED, FAILED, CANCELLED),
            COMPLETED to setOf(IDLE, CHECKING),
            FAILED to setOf(IDLE, CHECKING, DOWNLOAD_QUEUED, READY_TO_INSTALL, INSTALLING),
            CANCELLED to setOf(IDLE, CHECKING, DOWNLOAD_QUEUED, READY_TO_INSTALL, INSTALLING),
        )
    }
}
