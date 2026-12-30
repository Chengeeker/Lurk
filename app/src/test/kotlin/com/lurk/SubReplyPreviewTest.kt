package com.lurk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubReplyPreviewTest {
    @get:Rule val compose = createComposeRule()

    private fun layout(label: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test fun likeAndMenuStayCloseWithSeparateTouchTargets() {
        val count = mutableIntStateOf(0)
        val digits = mutableIntStateOf(1)
        var likes = 0
        var menus = 0
        compose.setContent {
            MaterialTheme {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CommentFloorActions(count.intValue > 0, count.intValue, rememberLikeNumberWidth(digits.intValue), { likes++ }, { menus++ })
                }
            }
        }
        val heart = compose.onNodeWithContentDescription("点赞", useUnmergedTree = true)
        val dots = compose.onNodeWithContentDescription("更多操作", useUnmergedTree = true)
        val menuX = dots.getUnclippedBoundsInRoot().left.value
        fun checkAlignment(n: Int, heartX: Float) {
            compose.runOnIdle { count.intValue = n }
            val likeTarget = compose.onNodeWithContentDescription("点赞").assertHasClickAction().getUnclippedBoundsInRoot()
            val moreTarget = compose.onNodeWithContentDescription("更多操作").assertHasClickAction().getUnclippedBoundsInRoot()
            for (target in listOf(likeTarget, moreTarget)) {
                assertTrue(target.right.value - target.left.value >= 47.5f)
                assertTrue(target.bottom.value - target.top.value >= 47.5f)
            }
            assertTrue(likeTarget.right.value <= moreTarget.left.value + .5f)
            assertEquals(menuX, dots.getUnclippedBoundsInRoot().left.value, .5f)
            val icon = heart.getUnclippedBoundsInRoot()
            assertEquals(heartX, icon.left.value, .5f)
            if (n == 0) {
                compose.onNodeWithText("0", useUnmergedTree = true).assertDoesNotExist()
            } else {
                val number = compose.onNodeWithText("$n", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertEquals(4f, number.left.value - icon.right.value, 1f)
                assertTrue(number.right.value < menuX)
                assertFalse("Count $n must fit the shared column", layout("$n").hasVisualOverflow)
            }
        }
        for (values in listOf(listOf(0, 4, 2, 1), listOf(0, 9, 10), listOf(0, 4, 99, 12345))) {
            val posts = values.map { JSONObject().put("agree", JSONObject().put("agree_num", it)) }
            compose.runOnIdle { digits.intValue = commentLikeDigits(posts) }
            val heartX = heart.getUnclippedBoundsInRoot().left.value
            if (digits.intValue == 1) assertTrue("Single digit spacing", menuX - heartX in 45f..56f)
            values.forEach { checkAlignment(it, heartX) }
        }
        heart.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, likes); assertEquals(0, menus) }
        dots.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, likes); assertEquals(1, menus) }
    }

    @Test fun countColumnAllowsOnePendingLikeAtADigitBoundary() {
        val post = JSONObject("""{"agree":{"agree_num":"99","has_agree":"0"}}""")
        assertEquals(3, commentLikeDigits(listOf(post)))
        post.getJSONObject("agree").put("has_agree", "1")
        assertEquals(2, commentLikeDigits(listOf(post)))
    }

    @Test fun floorRendersStructuredEmojiBeforeOpeningReplies() {
        val post = JSONObject("""{
            "id":"20","floor":2,"author":{"name_show":"层主"},
            "sub_post_list":{"sub_post_number":1,"sub_post_list":[
                {"id":"21","author":{"name_show":"吧友"},"content":[
                    {"type":0,"text":"试试。"},{"type":2,"text":"image_emoticon25","c":"滑稽"}
                ]}
            ]}
        }""")
        var opened = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalState provides viewModel<LurkState>()) {
                    CommentFloor("1", post, "1", mutableMapOf(), Semaphore(1), { opened = true }, {}, {})
                }
            }
        }
        // The fallback string alone also matches the old plain Text. Check the actual inline layout.
        val result = layout("吧友: 试试。滑稽")
        assertEquals(1, result.placeholderRects.filterNotNull().size)
        assertEquals(2, result.layoutInput.maxLines)
        compose.onNodeWithText("共 1 条回复", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("查看回复", useUnmergedTree = true).assertDoesNotExist()
        assertFalse(opened)
        compose.onNodeWithContentDescription("滑稽", useUnmergedTree = true)
            .performTouchInput { click(center) }
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun totalReplyCountControlsTheFooterEvenWhenPreviewsAreIncomplete() {
        val multiple = JSONObject("""{
            "id":"30","floor":3,"sub_post_list":{"sub_post_number":2,"sub_post_list":[
                {"id":"31","author":{"name_show":"甲"},"content":"第一条"}
            ]}
        }""")
        val missing = JSONObject("""{"id":"40","floor":4,"sub_post_number":1}""")
        var opened = ""
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalState provides viewModel<LurkState>()) {
                    Column {
                        for (post in listOf(multiple, missing)) {
                            CommentFloor("1", post, "1", mutableMapOf(), Semaphore(1), { opened = post.s("id") }, {}, {})
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("共 1 条回复", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("共 2 条回复 >", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals("30", opened) }
        compose.onNodeWithText("查看回复", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals("40", opened) }
    }

    @Test fun adjacentShortcodesAndHtmlEmojiMatchExpandedText() {
        val content = expandHtmlImages(listOf(Segment("#(滑稽)#(哈哈)<img src='image_emoticon25.png'>🙂")))
        compose.setContent {
            MaterialTheme {
                Column {
                    SubReplyPreview("甲", content)
                    RichText(content)
                }
            }
        }
        val text = "#(滑稽)#(哈哈)[滑稽]🙂"
        for (label in listOf("甲: $text", text)) {
            assertEquals(3, layout(label).placeholderRects.filterNotNull().size)
        }
    }

    @Test fun linkKeepsAllLinesAndTapsBelongToTheReplySheet() {
        val url = "https://example.com/reply"
        var opened = false
        compose.setContent {
            MaterialTheme {
                Surface(onClick = { opened = true }) {
                    SubReplyPreview("乙", listOf(Segment("@甲\n第二行\n"), Segment(url, link = url)))
                }
            }
        }
        val text = "乙: @甲\n第二行\n$url"
        val result = layout(text)
        assertTrue(result.lineCount >= 3)
        assertTrue(result.layoutInput.text.getLinkAnnotations(0, text.length).isEmpty())
        compose.onNodeWithText(text, useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertTrue(opened) }
    }
}
