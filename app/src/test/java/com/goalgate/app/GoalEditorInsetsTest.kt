package com.goalgate.app

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import com.goalgate.app.data.Goal
import com.goalgate.app.data.GoalStep
import com.goalgate.app.ui.FullScreenHost
import com.goalgate.app.ui.GoalEditor
import com.goalgate.app.ui.theme.GoalGateTheme
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** "Delete goal", the last thing in the editor, must never sit under the navigation bar or the keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w330dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoalEditorInsetsTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun deleteGoalStaysAbove(type: Int, height: Int) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.enableEdgeToEdge()
                it.setContent {
                    GoalGateTheme {
                        FullScreenHost { GoalEditor(
                            initial = Goal(1, "Launch my blog", null, 0, 0),
                            initialSteps = List(6) { i -> GoalStep(goalId = 1, text = "Step $i", position = i) },
                            onSave = {}, onDelete = {}, onDismiss = {},
                        ) }
                    }
                }
            }
            rule.waitForIdle()
            // Only the main window is reliably told about the bars: the editor must not open its own.
            assertNull(ShadowDialog.getLatestDialog())
            lateinit var window: View
            scenario.onActivity {
                window = it.window.decorView
                val insets = WindowInsetsCompat.Builder().setInsets(type, Insets.of(0, 0, 0, height)).build()
                ViewCompat.dispatchApplyWindowInsets(window, insets)
            }
            rule.waitForIdle()
            val delete = rule.onNode(hasText("Delete goal"))
            delete.performScrollTo()
            rule.waitForIdle()
            val bottom = delete.fetchSemanticsNode().boundsInRoot.bottom
            assertTrue("bottom $bottom, window ${window.height}, covered $height", bottom <= window.height - height)
        }
    }

    @Test
    fun navigationBar() = deleteGoalStaysAbove(WindowInsetsCompat.Type.navigationBars(), 130)

    @Test
    fun keyboard() = deleteGoalStaysAbove(WindowInsetsCompat.Type.ime(), 500)
}
