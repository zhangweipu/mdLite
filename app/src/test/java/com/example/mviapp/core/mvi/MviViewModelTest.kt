package com.example.mviapp.core.mvi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MviViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private sealed interface TestIntent : MviIntent {
        data object Increment : TestIntent
        data object Crash : TestIntent
    }

    private data class TestState(val count: Int = 0) : MviState

    private sealed interface TestEffect : MviEffect

    private class TestViewModel(dispatchOnConstruct: Boolean = false) :
        MviViewModel<TestIntent, TestState, TestEffect>(TestState()) {

        init {
            if (dispatchOnConstruct) dispatch(TestIntent.Increment)
        }

        override suspend fun handleIntent(intent: TestIntent) {
            when (intent) {
                TestIntent.Increment -> updateState { it.copy(count = it.count + 1) }
                TestIntent.Crash -> error("boom")
            }
        }
    }

    @Test
    fun `an intent that throws does not stop later intents`() = runTest {
        val viewModel = TestViewModel()

        viewModel.dispatch(TestIntent.Crash)
        viewModel.dispatch(TestIntent.Increment)

        assertEquals(1, viewModel.uiState.value.count)
    }

    @Test
    fun `intent dispatched during construction is delivered`() = runTest {
        val viewModel = TestViewModel(dispatchOnConstruct = true)

        assertEquals(1, viewModel.uiState.value.count)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
