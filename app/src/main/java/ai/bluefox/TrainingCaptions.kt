package ai.bluefox

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// Map normalized decoder output back to offsets in the displayed preset (including spaces).
internal fun trainingPrefix(phrase: String, hypothesis: String): Int {
    val heard = hypothesis.filter { it.isLetterOrDigit() }
    var cursor = 0
    var end = 0
    for ((i, c) in phrase.withIndex()) {
        if (!c.isLetterOrDigit()) continue
        if (cursor == heard.length || !c.equals(heard[cursor], ignoreCase = true)) break
        cursor++
        end = i + 1
    }
    return end
}

@Composable
internal fun TrainingCaptions(phrase: String, round: Int, offset: Int) {
    val position by animateFloatAsState(round.toFloat(), tween(280, easing = FastOutSlowInEasing), label = "take")
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Box(Modifier.fillMaxWidth().clipToBounds().clearAndSetSemantics { contentDescription = phrase }) {
        // All takes use the same measured line height, even when a longer preset wraps.
        Column(Modifier.fillMaxWidth().graphicsLayer { translationY = (1f - position) * size.height / 3f }) {
            repeat(3) { index ->
                val read by animateFloatAsState(when {
                    index < round -> phrase.length.toFloat()
                    index == round -> offset.coerceIn(0, phrase.length).toFloat()
                    else -> 0f
                }, tween(150, easing = LinearOutSlowInEasing), label = "read")
                var layout by remember(phrase) { mutableStateOf<TextLayoutResult?>(null) }
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).graphicsLayer {
                    val distance = abs(index - position).coerceIn(0f, 1f)
                    scaleX = 1f - .24f * distance
                    scaleY = scaleX
                    alpha = 1f - .7f * distance
                }, contentAlignment = Alignment.Center) {
                    Text(phrase, style = style, color = colors.onSurfaceVariant, onTextLayout = { layout = it })
                    Text(phrase, style = style, color = colors.primary, modifier = Modifier.drawWithContent {
                        val lines = layout ?: return@drawWithContent
                        val progress = read
                        for (line in 0 until lines.lineCount) {
                            if (progress <= lines.getLineStart(line)) break
                            val right = if (progress >= lines.getLineEnd(line, visibleEnd = true)) size.width else {
                                val glyph = lines.getBoundingBox(progress.toInt())
                                glyph.left + glyph.width * (progress % 1f)
                            }
                            clipRect(0f, lines.getLineTop(line), right, lines.getLineBottom(line)) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    })
                }
            }
        }
    }
}
