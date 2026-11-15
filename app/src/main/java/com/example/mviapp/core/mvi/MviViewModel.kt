package com.example.mviapp.core.mvi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * MVI ViewModel 基类
 *
 * 泛型参数:
 * @param I  Intent 类型
 * @param S  State 类型
 * @param E  Effect 类型
 *
 * 核心职责:
 * 1. 暴露不可变的 [uiState]（StateFlow）供 Compose 观察渲染
 * 2. 暴露不可变的 [uiEffect]（SharedFlow）供 Compose 消费一次性事件
 * 3. 提供 [dispatch] 方法接收 Intent，并路由到 [handleIntent] 处理
 *
 * 子类只需实现 [handleIntent]，在其中根据 Intent 更新 State 或发射 Effect。
 *
 * 使用示例:
 *   @HiltViewModel
 *   class HomeViewModel @Inject constructor() : MviViewModel<HomeIntent, HomeState, HomeEffect>(
 *       initialState = HomeState()
 *   ) {
 *       override suspend fun handleIntent(intent: HomeIntent) {
 *           when (intent) {
 *               is HomeIntent.LoadData -> loadData()
 *               is HomeIntent.Increment -> updateState { it.copy(count = it.count + 1) }
 *           }
 *       }
 *   }
 */
abstract class MviViewModel<I : MviIntent, S : MviState, E : MviEffect>(
    initialState: S
) : ViewModel() {

    // ==================== State ====================
    private val _uiState = MutableStateFlow(initialState)
    val uiState: StateFlow<S> = _uiState.asStateFlow()

    // ==================== Effect ====================
    // SharedFlow 允许多订阅者，且不会因为某个订阅者被挂起而独占事件；
    // 消费端不应在 collect 中直接调用挂起函数（如 showSnackbar），否则会阻塞后续事件。
    private val _uiEffect = MutableSharedFlow<E>(extraBufferCapacity = 16)
    val uiEffect: SharedFlow<E> = _uiEffect.asSharedFlow()

    // ==================== Intent 入口 ====================
    // UNLIMITED Channel 保证子类 init { dispatch(Load) } 早于订阅协程启动时事件也不会丢，
    // 并且天然串行处理，避免多个加载任务并发覆盖状态。
    private val intentChannel = Channel<I>(Channel.UNLIMITED)

    init {
        // 逐个 Intent 做异常隔离：单次处理失败不会让整个收集协程永久失效。
        viewModelScope.launch {
            for (intent in intentChannel) {
                runCatching { handleIntent(intent) }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        onIntentError(error, intent)
                    }
            }
        }
    }

    /**
     * 单个 Intent 处理失败时的回调。默认不处理，子类可覆盖以记录日志或发射错误 Effect。
     * 注意：此处不要调用 android.util.Log 等 Android 框架方法，否则 JVM 单测会失败。
     */
    protected open fun onIntentError(error: Throwable, intent: I) { }

    /**
     * 从 UI 层派发 Intent，驱动状态变化。
     * 应在 Composable 中通过调用此方法响应用户操作。
     */
    fun dispatch(intent: I) {
        intentChannel.trySend(intent)
    }

    /**
     * 子类实现：处理具体的 Intent，更新 State 或发射 Effect。
     */
    protected abstract suspend fun handleIntent(intent: I)

    // ==================== State 操作工具 ====================

    /**
     * 更新当前 State。使用 `update` 保证原子性。
     */
    protected fun updateState(reducer: (S) -> S) {
        _uiState.update(reducer)
    }

    /**
     * 获取当前 State 的快照值。
     */
    protected val currentState: S
        get() = _uiState.value

    // ==================== Effect 操作工具 ====================

    /**
     * 发射一次性 Effect（如 Toast、导航等）。非挂起，可在任意位置调用。
     */
    protected fun emitEffect(effect: E) {
        if (!_uiEffect.tryEmit(effect)) {
            viewModelScope.launch { _uiEffect.emit(effect) }
        }
    }
}
