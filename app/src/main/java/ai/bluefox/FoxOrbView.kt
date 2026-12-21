package ai.bluefox

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.roundToInt

internal class FoxOrbView(
    context: Context,
    private val params: WindowManager.LayoutParams,
    private val bounds: OrbBounds,
    private val moveWindow: (snap: Boolean) -> Unit
) : View(context) {
    private var docking: ValueAnimator? = null
    private var motion = true

    private fun dock() {
        val target = bounds.edge(bounds.nearerRight(params.x))
        if (!motion || !ValueAnimator.areAnimatorsEnabled() || params.x == target) {
            params.x = target
            moveWindow(true)
            return
        }
        docking = ValueAnimator.ofInt(params.x, target).apply {
            duration = (180 + kotlin.math.abs(target - params.x) / dp * .7f).toLong().coerceAtMost(320)
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener {
                params.x = it.animatedValue as Int
                moveWindow(it.animatedFraction >= 1f)
            }
        }
        docking?.start()
    }

    private val gesture = OrbGesture(ViewConfiguration.get(context).scaledTouchSlop)
    private val hold = Runnable { if (gesture.hold()) performLongClick() }
    private var downX = 0f
    private var downY = 0f
    private var originX = 0
    private var originY = 0
    private val fox = requireNotNull(context.getDrawable(R.drawable.bluefox))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = resources.displayMetrics.density
    private var ring = 0
    private var level = 0f
    private var pulse = 0f
    private val breath = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
    }

    fun render(s: ScreenState, app: Bluefox) {
        motion = s.motion
        val status = when {
            s.speaking -> R.string.orb_speaking
            s.paused -> R.string.orb_paused
            s.awake || s.recording -> R.string.orb_listening
            s.busy -> R.string.orb_processing
            s.error != null -> R.string.orb_failed
            else -> R.string.orb_idle
        }
        ring = when (status) {
            R.string.orb_speaking -> 0xff9262ff
            R.string.orb_listening -> 0xff13c8af
            R.string.orb_processing -> 0xffffb339
            R.string.orb_failed -> 0xffff665c
            R.string.orb_paused -> 0xff8395aa
            else -> 0xff459cff
        }.toInt()
        contentDescription = app.label(R.string.orb_hint)
        stateDescription = app.label(status)
        level = if (status == R.string.orb_listening && s.motion) s.level.coerceIn(0f, 1f) else 0f
        if (s.motion && ValueAnimator.areAnimatorsEnabled()) {
            if (!breath.isStarted) breath.start()
        } else {
            breath.cancel()
            pulse = 0f
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        paint.color = ring
        canvas.drawCircle(c, c, c - dp * (3 - pulse - level * 2), paint)
        paint.color = 0xffeaf5ff.toInt()
        canvas.drawCircle(c, c, c - dp * 5, paint)
        val pad = (dp * (9 - pulse - level)).roundToInt()
        fox.setBounds(pad, pad, width - pad, height - pad)
        fox.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                docking?.cancel()
                downX = event.rawX
                downY = event.rawY
                originX = params.x
                originY = params.y
                gesture.down()
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                gesture.move(dx, dy)
                if (gesture.phase == OrbGesture.Phase.DRAG) {
                    removeCallbacks(hold)
                    params.x = bounds.x(originX + dx.roundToInt())
                    params.y = bounds.y(originY + dy.roundToInt())
                    if (event.actionMasked == MotionEvent.ACTION_MOVE) moveWindow(false)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    removeCallbacks(hold)
                    when (gesture.finish()) {
                        OrbGesture.Phase.DRAG -> dock()
                        OrbGesture.Phase.PRESS -> {
                            if (event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) performLongClick()
                            else performClick()
                        }
                        else -> Unit
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                if (gesture.finish() == OrbGesture.Phase.DRAG) {
                    params.x = originX
                    params.y = originY
                    dock()
                }
            }
        }
        return true
    }

    override fun performClick() = super.performClick()

    fun release() {
        gesture.finish()
        removeCallbacks(hold)
        docking?.cancel()
        breath.cancel()
    }
}
