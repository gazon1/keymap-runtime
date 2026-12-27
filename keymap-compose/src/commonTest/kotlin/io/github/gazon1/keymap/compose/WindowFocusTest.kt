package io.github.gazon1.keymap.compose

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class WindowFocusTest {
    @Test
    fun `should report an unknown focus state in a composition without a window`() = runTest {
        val focus = mutableListOf<Boolean?>()

        compose { focus += currentWindowFocus() }

        focus shouldBe listOf(null)
    }

    @Test
    fun `should report the focus state of the window of the composition`() = runTest {
        val focus = mutableListOf<Boolean?>()

        compose {
            CompositionLocalProvider(LocalWindowInfo provides FocusedWindowInfo) {
                focus += currentWindowFocus()
            }
        }

        focus shouldBe listOf(true)
    }
}

/**
 * Composes the content in a composition that has no window at all.
 */
private fun TestScope.compose(content: @Composable () -> Unit) {
    val recomposer = Recomposer(backgroundScope.coroutineContext)
    val composition = Composition(EmptyApplier(), recomposer)
    composition.setContent(content)
    composition.dispose()
    recomposer.close()
}

/**
 * Window information of a window that has the focus.
 */
private object FocusedWindowInfo : WindowInfo {
    override val isWindowFocused: Boolean = true
}

/**
 * Applier of a composition that renders no nodes.
 */
private class EmptyApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit

    override fun insertBottomUp(index: Int, instance: Unit) = Unit

    override fun move(from: Int, to: Int, count: Int) = Unit

    override fun remove(index: Int, count: Int) = Unit

    override fun onClear() = Unit
}
