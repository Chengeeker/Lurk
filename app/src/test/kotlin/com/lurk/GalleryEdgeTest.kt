package com.lurk

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryEdgeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun galleryStopsAtTheEdgesAndStillTurnsPagesInward() {
        val media = List(3) { Media("android.resource://android/drawable/ic_menu_gallery") }
        var pageCount by mutableStateOf(1)
        var initialPage by mutableStateOf(0)
        var closed = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("gallery")) {
                    key(pageCount, initialPage) {
                        GalleryContent(media.take(pageCount), initialPage, false, {}) { closed = true }
                    }
                }
            }
        }
        val gallery = compose.onNodeWithTag("gallery")

        fun checkEdge(page: Int, direction: Float) {
            val image = compose.onNodeWithContentDescription("图片 ${page + 1}", useUnmergedTree = true)
            val restingBounds = image.fetchSemanticsNode().boundsInRoot
            gallery.performTouchInput {
                down(center)
                moveTo(center + Offset(width * .15f * direction, 0f))
            }
            assertEquals(restingBounds, image.fetchSemanticsNode().boundsInRoot)
            gallery.performTouchInput { moveTo(center + Offset(width * .30f * direction, 0f)) }
            assertEquals(restingBounds, image.fetchSemanticsNode().boundsInRoot)
            gallery.performTouchInput { up() }
            compose.onNodeWithText("${page + 1} / $pageCount").assertExists()
            assertEquals(restingBounds, image.fetchSemanticsNode().boundsInRoot)
            compose.runOnIdle { assertFalse(closed) }
        }

        checkEdge(0, -1f)
        checkEdge(0, 1f)
        compose.runOnIdle { pageCount = 3 }
        checkEdge(0, 1f)
        gallery.performTouchInput { swipe(centerRight - Offset(20f, 0f), centerLeft + Offset(20f, 0f)) }
        compose.onNodeWithText("2 / 3").assertExists()
        compose.runOnIdle { initialPage = 2 }
        checkEdge(2, -1f)
    }
}
