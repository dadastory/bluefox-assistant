package ai.bluefox

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.text.*
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A single bounded, current-turn caption surface for activity and overlay windows. */
internal class VoicePanel(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (density * value).toInt()
    private val mint = 0xff73e5d6.toInt()
    private val light = 0xfff1f7ff.toInt()
    private val muted = 0xffb3c8df.toInt()
    private val status = TextView(context).apply {
        setTextColor(mint); textSize = 14f; maxLines = 2
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val caption = TextView(context).apply {
        textSize = 20f; setLineSpacing(dp(4).toFloat(), 1f); minLines = 2
        maxLines = 4; setTextColor(light); setHorizontallyScrolling(false)
        movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
    }
    private val hint = TextView(context).apply { setTextColor(muted); textSize = 12f }
    private val wave = LevelTrace(context)
    private var lastLine: String? = null
    private var lastActive = false
    init {
        orientation = VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff163955.toInt(), 0xff0b172d.toInt())).apply {
            cornerRadius = dp(28).toFloat(); setStroke(dp(1), 0x486ba3cf)
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply { setImageResource(R.drawable.bluefox) }, dp(42), dp(42))
            addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        })
        addView(wave, LayoutParams.MATCH_PARENT, dp(44))
        addView(caption, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }
    fun render(state: ScreenState, title: String, line: String, footer: String = "") {
        if (status.text != title) status.text = title
        if (hint.text != footer) hint.text = footer
        hint.visibility = if (footer.isBlank()) GONE else VISIBLE
        wave.sample(if (state.awake && !state.paused) state.level else 0f, state.motion)
        val active = state.awake && state.partial.isNotBlank()
        if (lastLine == line && lastActive == active) return
        lastLine = line; lastActive = active
        caption.setTextColor(if (state.awake && !active) muted else light)
        caption.text = if (!active) line else SpannableString(line).apply {
            val start = line.offsetByCodePoints(line.length, -minOf(6, line.codePointCount(0, line.length)))
            setSpan(ForegroundColorSpan(mint), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        caption.post {
            val layout = caption.layout ?: return@post
            caption.scrollTo(0, (layout.height - caption.height + caption.compoundPaddingTop + caption.compoundPaddingBottom).coerceAtLeast(0))
        }
    }
}

private class LevelTrace(context: Context) : View(context) {
    private val levels = FloatArray(33)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var last = 0L
    fun sample(input: Float, motion: Boolean) {
        val now = android.os.SystemClock.uptimeMillis()
        if (!motion || !android.animation.ValueAnimator.areAnimatorsEnabled()) levels.fill(0f)
        else {
            if (now - last < 32) return
            last = now
            levels.copyInto(levels, 0, 1)
            levels[levels.lastIndex] = kotlin.math.sqrt(input.coerceIn(0f, 1f))
        }
        invalidate()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, 0xff669bfa.toInt(), 0xff73e5d6.toInt(), Shader.TileMode.CLAMP)
    }
    override fun onDraw(canvas: Canvas) {
        val pitch = width.toFloat() / levels.size
        paint.strokeWidth = pitch * .42f
        for ((i, level) in levels.withIndex()) {
            val x = (i + .5f) * pitch
            val half = height * (.015f + .34f * level)
            paint.alpha = (120 + level * 135).toInt()
            canvas.drawLine(x, height / 2f - half, x, height / 2f + half, paint)
        }
    }
}

@Composable
internal fun VoiceTurn(state: ScreenState, cancel: () -> Unit) {
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus() }
    val title = when {
        state.paused -> stringResource(R.string.turn_ui_pause)
        state.followUp -> stringResource(R.string.turn_ui_listening_again)
        else -> state.status.ifBlank { stringResource(R.string.ui_awake) }
    }
    val text = state.partial.ifBlank { stringResource(R.string.turn_ui_hint) }
    Dialog(onDismissRequest = cancel, properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                AndroidView(factory = { VoicePanel(it) }, modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    update = { it.render(state, title, text) })
                FilledTonalButton(onClick = cancel, modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        }
    }
}
