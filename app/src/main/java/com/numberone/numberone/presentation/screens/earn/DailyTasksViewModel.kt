package com.numberone.numberone.presentation.screens.earn

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.wallet.EarnClaimRow
import com.numberone.numberone.data.remote.wallet.EarnTask
import com.numberone.numberone.data.remote.wallet.EarnTasksRemote
import com.numberone.numberone.data.remote.wallet.claimsInLast24h
import com.numberone.numberone.data.remote.wallet.earnErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class DailyTasksViewModel(
    private val remote: EarnTasksRemote = EarnTasksRemote()
) : ViewModel() {

    companion object {
        const val WAIT_SECONDS = 10
    }

    sealed interface Phase {
        data object Starting : Phase
        data class Waiting(val secondsLeft: Int) : Phase
        data object Ready : Phase
        data object Claiming : Phase
    }

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val tasks: List<EarnTask> = emptyList(),
        val doneTaskIds: Set<String> = emptySet(),
        val filter: String = EarnPlatforms.ALL,
        val claimedLast24h: Int = 0,
        val phases: Map<String, Phase> = emptyMap()
    ) {
        val visible: List<EarnTask>
            get() = tasks.filter { t ->
                t.id !in doneTaskIds && t.remaining > 0 &&
                    (filter == EarnPlatforms.ALL || t.platform == filter)
            }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** One-shot messages for the snackbar. */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    /** Emits the reward amount after a successful claim, so the caller can refresh the wallet. */
    private val _rewards = MutableSharedFlow<Double>(extraBufferCapacity = 8)
    val rewards: SharedFlow<Double> = _rewards.asSharedFlow()

    private val timers = mutableMapOf<String, Job>()

    init { refresh() }

    fun setFilter(key: String) = _state.update { it.copy(filter = key) }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val tasks = remote.listActiveTasks()
                val claims: List<EarnClaimRow> = remote.myClaims()
                _state.update {
                    it.copy(
                        loading = false,
                        tasks = tasks,
                        doneTaskIds = claims.filter { c -> c.claimedAt != null }.map { c -> c.taskId }.toSet(),
                        claimedLast24h = claimsInLast24h(claims)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = tr("تعذّر تحميل المهام")) }
            }
        }
    }

    /**
     * Starts the task on the server, opens its link, then runs a 10-second countdown.
     * The link is opened only after the server accepts the start.
     */
    fun onOpenTask(task: EarnTask, openUrl: (String) -> Unit) {
        if (_state.value.phases.containsKey(task.id)) return
        setPhase(task.id, Phase.Starting)
        viewModelScope.launch {
            try {
                remote.startTask(task.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                clearPhase(task.id)
                _notices.emit(earnErrorMessage(e))
                return@launch
            }
            openUrl(task.targetUrl)
            startCountdown(task.id)
        }
    }

    fun onClaim(task: EarnTask) {
        setPhase(task.id, Phase.Claiming)
        viewModelScope.launch {
            try {
                val reward = remote.claimTask(task.id)
                timers.remove(task.id)
                clearPhase(task.id)
                _state.update { it.copy(doneTaskIds = it.doneTaskIds + task.id) }
                _rewards.emit(reward)
                _notices.emit(tr("تمت إضافة المكافأة إلى رصيدك") + " " + "%.2f".format(reward) + " USDT")
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setPhase(task.id, Phase.Ready)
                _notices.emit(earnErrorMessage(e))
                val m = e.message.orEmpty()
                if ("already_claimed" in m || "task_full" in m || "task_inactive" in m) refresh()
            }
        }
    }

    private fun startCountdown(taskId: String) {
        timers[taskId]?.cancel()
        timers[taskId] = viewModelScope.launch {
            for (s in WAIT_SECONDS downTo 1) {
                setPhase(taskId, Phase.Waiting(s))
                delay(1000)
            }
            setPhase(taskId, Phase.Ready)
        }
    }

    private fun setPhase(taskId: String, phase: Phase) =
        _state.update { it.copy(phases = it.phases + (taskId to phase)) }

    private fun clearPhase(taskId: String) =
        _state.update { it.copy(phases = it.phases - taskId) }
}
