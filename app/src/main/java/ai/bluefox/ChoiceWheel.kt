package ai.bluefox

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun ChoiceWheel(options: List<Pair<String, String>>, selected: String, enabled: Boolean,
                         select: (String) -> Unit) {
    if (options.isEmpty()) return
    val initial = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val scope = rememberCoroutineScope()
    val height = with(LocalDensity.current) { 60.sp.toDp().coerceAtLeast(60.dp) }
    val colors = MaterialTheme.colorScheme
    key(options.map { it.first }, selected) {
        val pager = rememberPagerState(initialPage = initial) { options.size }
        val settled = pager.settledPage
        LaunchedEffect(settled, enabled) {
            if (enabled && settled != initial) select(options[settled].first)
        }
        Box(Modifier.fillMaxWidth().height(height * 3).selectableGroup(), contentAlignment = Alignment.Center) {
            Surface(Modifier.fillMaxWidth().height(height), shape = RoundedCornerShape(20.dp),
                color = colors.primaryContainer.copy(alpha = .55f)) {}
            VerticalPager(state = pager, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = height), userScrollEnabled = enabled) { index ->
                val centered = pager.currentPage == index
                Box(Modifier.fillMaxSize().selectable(selected = settled == index, enabled = enabled,
                    role = Role.RadioButton, onClick = {
                        scope.launch { pager.animateScrollToPage(index, animationSpec = androidx.compose.animation.core.tween(240)) }
                    }), contentAlignment = Alignment.Center) {
                    Text(options[index].second, Modifier.graphicsLayer {
                        val distance = abs(index - pager.currentPage - pager.currentPageOffsetFraction).coerceAtMost(1f)
                        scaleX = 1f - .18f * distance
                        scaleY = scaleX
                        alpha = 1f - .32f * distance
                    }, color = if (centered) colors.primary else colors.onSurfaceVariant,
                        textAlign = TextAlign.Center, fontSize = 22.sp, lineHeight = 26.sp,
                        fontWeight = if (centered) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}
