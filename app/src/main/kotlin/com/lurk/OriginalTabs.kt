package com.lurk

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.lerp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.ceil
import kotlin.math.floor

val LocalPageActive = staticCompositionLocalOf { true }

@Composable
fun OriginalTabs(
    selected: Int,
    count: Int,
    onSelected: (Int) -> Unit,
    pager: PagerState? = null,
    content: @Composable (Int) -> Unit,
) {
    val state = pager ?: rememberPagerState(initialPage = selected) { count }
    val callback by rememberUpdatedState(onSelected)
    LaunchedEffect(selected) {
        if (!state.isScrollInProgress && state.currentPage != selected) {
            state.animateScrollToPage(selected, animationSpec = tween(260, easing = CubicBezierEasing(.25f, .1f, .25f, 1f)))
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.currentPage }.distinctUntilChanged().collect { callback(it) }
    }
    HorizontalPager(state, Modifier.fillMaxSize()) { page ->
        CompositionLocalProvider(LocalPageActive provides (page == state.currentPage)) { content(page) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OriginalTabBar(
    selected: Int,
    labels: List<String>,
    onSelect: (Int) -> Unit,
    selectedStyle: TextStyle = MaterialTheme.typography.titleSmall,
    unselectedStyle: TextStyle = selectedStyle,
    pager: PagerState? = null,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val textWidths = labels.map { label ->
        with(density) { measurer.measure(label, selectedStyle).size.width.toDp() }.coerceAtLeast(24.dp)
    }
    val activeIndex = (pager?.currentPage ?: selected).coerceIn(0, (labels.size - 1).coerceAtLeast(0))
    TabRow(
        activeIndex,
        containerColor = Color.Transparent,
        contentColor = colors.primary,
        divider = {},
        indicator = { tabs ->
            if (pager != null && tabs.isNotEmpty()) {
                val pos = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, tabs.lastIndex.toFloat())
                val leftIdx = floor(pos).toInt()
                val rightIdx = ceil(pos).toInt().coerceAtMost(tabs.lastIndex)
                val frac = pos - leftIdx
                val indicatorLeft = lerp(tabs[leftIdx].left, tabs[rightIdx].left, frac)
                val indicatorWidth = lerp(tabs[leftIdx].width, tabs[rightIdx].width, frac)
                val barWidth = lerp(textWidths[leftIdx], textWidths[rightIdx], frac)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .wrapContentSize(Alignment.BottomStart)
                        .offset(x = indicatorLeft)
                        .width(indicatorWidth)
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .width(barWidth)
                        .height(3.dp)
                        .background(colors.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                )
            } else if (tabs.isNotEmpty()) {
                Box(
                    Modifier
                        .tabIndicatorOffset(tabs[activeIndex])
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .width(textWidths[activeIndex])
                        .height(3.dp)
                        .background(colors.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                )
            }
        },
    ) {
        labels.forEachIndexed { index, label ->
            val isSelected = index == activeIndex
            Tab(
                isSelected,
                tapFeedback { onSelect(index) },
                selectedContentColor = colors.primary,
                unselectedContentColor = colors.onSurfaceVariant,
                text = { Text(label, style = if (isSelected) selectedStyle else unselectedStyle) },
            )
        }
    }
}
