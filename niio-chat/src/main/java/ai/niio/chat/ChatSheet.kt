package ai.niio.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The chat on a panel that comes up from the bottom of the screen, over the
 * app. The customer drags it by the bar at its top edge (or by the chat's
 * heading): up to the whole screen, down to the small size and away.
 *
 * Between those two sizes the panel gets shorter, so the message box stays in
 * view; further down it slides off the screen as it is.
 */
@SuppressLint("ViewConstructor")
internal class ChatSheet(
    context: Context,
    private var look: ChatWindow,
    private val defaultBackground: Int,
) : ViewGroup(context) {
    /** Where the page goes. */
    val content = FrameLayout(context)

    /** The customer dragged the chat away, or tapped the app above it. */
    var onDismiss: () -> Unit = {}

    /** The chat reaches (or leaves) the very top of the screen, under the status bar. */
    var onCoversTop: (Boolean) -> Unit = {}

    private val density = resources.displayMetrics.density
    private val card = LinearLayout(context)
    private val pill = View(context)
    private val bar = FrameLayout(context)
    private val waiting = ProgressBar(context)

    private var stops = SheetStops(0f, null, 0f)

    /** The panel's top edge, from the top of the screen. */
    private var edge = 0f

    /** Where it rests or is on its way to; null before it has opened. */
    private var stop: SheetStop? = null
    private var opening = false
    private var closing = false
    private var whenGone: () -> Unit = {}
    private var animator: ValueAnimator? = null
    private var coversTop: Boolean? = null

    /** The customer has sized it: the portal's opening size is not for this one any more. */
    private var sized = false

    /** Made full for the keyboard, and small again after it. */
    private var raised = false
    private var keyboard = false
    private var insetTop = 0

    init {
        card.orientation = LinearLayout.VERTICAL
        card.isClickable = true // What nothing in it takes doesn't fall through to the app.
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = corner()
                // Longer than the panel: its bottom corners stay square.
                outline.setRoundRect(0, 0, view.width, view.height + radius.toInt(), radius)
            }
        }
        card.clipToOutline = true
        bar.addView(pill, FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER))
        card.addView(bar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(BAR_DP)))
        card.addView(content, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        content.addView(waiting, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        waiting.visibility = GONE
        addView(card)
        dress()
    }

    private fun dp(value: Int) = (value * density).toInt()

    // -- how it looks ----------------------------------------------------------

    /** The portal's settings, once the page has read them. */
    fun update(next: ChatWindow) {
        if (next == look) return
        val moves = next.copy(background = null) != look.copy(background = null)
        look = next
        dress()
        if (!moves) return
        stops = stopsFor(stops.height)
        val stop = stop ?: return
        if (stop == SheetStop.CLOSED || dragging) return
        if (raised || keyboard) return
        val now = if (sized && !(stop == SheetStop.SMALL && stops.small == null)) stop else openingStop()
        go(now)
    }

    /** What the panel is painted with. */
    val paint: Int get() = look.background ?: defaultBackground

    /** Whether that is a light colour, for what the system draws on it. */
    val isLight: Boolean get() = Color.luminance(paint) > 0.5f

    private fun dress() {
        card.setBackgroundColor(paint)
        bar.visibility = if (look.dragBar) VISIBLE else GONE
        pill.background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(if (isLight) 0x40000000 else 0x66FFFFFF)
        }
    }

    /** A spinner while there is no page yet, if that takes a moment. */
    fun waiting(on: Boolean) {
        removeCallbacks(showWaiting)
        if (on) postDelayed(showWaiting, WAITING_AFTER_MS) else waiting.visibility = GONE
    }

    private val showWaiting = Runnable {
        waiting.visibility = VISIBLE
        waiting.bringToFront()
    }

    private fun corner(): Float = CORNER_DP * density * (edge / (CORNER_DP * density)).coerceIn(0f, 1f)

    // -- where it is -----------------------------------------------------------

    private fun stopsFor(height: Float) =
        SheetStops(height, look.smallHeight.takeIf { look.dragBar }, LEAST_SMALL_DP * density)

    private fun openingStop() =
        if (look.opensSmall && stops.small != null) SheetStop.SMALL else SheetStop.FULL

    /** Comes up from the bottom, or is there at once ([animate] false: a screen Android restores). */
    fun open(animate: Boolean) {
        opening = animate
        // Where the screen turns out too short for the small size, onMeasure says full.
        if (!animate) stop = if (look.opensSmall) SheetStop.SMALL else SheetStop.FULL
        requestLayout()
    }

    /** Slides away, then calls [then]. */
    fun close(then: () -> Unit) {
        closing = true
        whenGone = then
        hideKeyboard()
        go(SheetStop.CLOSED, then)
    }

    /** Asked for again while it was closing. */
    fun stay() {
        closing = false
        go(openingStop())
    }

    private fun go(to: SheetStop, then: () -> Unit = {}) {
        stop = to
        animator?.cancel()
        val target = stops.top(to)
        if (edge == target) return then()
        animator = ValueAnimator.ofFloat(edge, target).apply {
            duration = MOVE_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { moveTo(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) then()
                }
            })
            start()
        }
    }

    private fun moveTo(next: Float) {
        edge = next.coerceIn(0f, stops.height)
        place()
        // Only between the two sizes does its height change.
        if (cardHeight() != card.height) requestLayout()
    }

    /** Everything that goes by where the top edge is. */
    private fun place() {
        card.translationY = edge
        card.invalidateOutline()
        val padding = max(0, insetTop - edge.toInt())
        if (card.paddingTop != padding) {
            card.setPadding(card.paddingLeft, padding, card.paddingRight, card.paddingBottom)
        }
        val rest = stops.small ?: 0f
        val shown = if (stops.height > rest) ((stops.height - edge) / (stops.height - rest)).coerceIn(0f, 1f) else 0f
        setBackgroundColor(Color.argb((DIM * shown).toInt(), 0, 0, 0))
        val covers = edge < max(1, insetTop) / 2f
        if (covers != coversTop) {
            coversTop = covers
            // Not in the middle of measuring.
            post { onCoversTop(coversTop == true) }
        }
    }

    /** From the top edge to the bottom of the screen, and no shorter than the small size. */
    private fun cardHeight() = max(0f, stops.height - min(edge, stops.small ?: 0f)).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        if (height.toFloat() != stops.height) {
            // The first time, or the phone was turned.
            animator?.cancel()
            stops = stopsFor(height.toFloat())
            edge = stops.top(stop ?: SheetStop.CLOSED)
            if (stop == SheetStop.SMALL && stops.small == null) stop = SheetStop.FULL
            if (closing) post { whenGone() }
            place()
        }
        card.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(cardHeight(), MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        card.layout(0, 0, card.measuredWidth, card.measuredHeight)
        if (opening && stops.height > 0) {
            opening = false
            stop = SheetStop.CLOSED
            postOnAnimation { if (stop == SheetStop.CLOSED && !closing) go(openingStop()) }
        }
    }

    // -- the system's bars and the keyboard --------------------------------------

    /** Kept clear of the status bar (as far as the panel reaches it), navigation bar and keyboard. */
    fun setInsets(left: Int, above: Int, right: Int, below: Int, keyboard: Boolean) {
        insetTop = above
        card.setPadding(left, card.paddingTop, right, below)
        place()
        if (keyboard == this.keyboard) return
        this.keyboard = keyboard
        if (keyboard && stop == SheetStop.SMALL && !dragging) {
            raised = true
            go(SheetStop.FULL)
        } else if (!keyboard && raised) {
            raised = false
            if (stop == SheetStop.FULL && !dragging && stops.small != null) go(SheetStop.SMALL)
        }
    }

    private fun hideKeyboard() {
        raised = false
        if (!keyboard) return
        val input = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        input?.hideSoftInputFromWindow(windowToken, 0)
    }

    // -- dragging ----------------------------------------------------------------

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var pointer = 0
    private var downX = 0f
    private var downY = 0f
    private var edgeAtDown = 0f

    /** This touch began on the bar or the chat's heading. */
    private var onHandle = false

    /** This touch began on the app, above the panel. */
    private var above = false
    private var dragging = false
    private var tracker: VelocityTracker? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointer = event.getPointerId(0)
                downX = event.x
                downY = event.y
                edgeAtDown = edge
                dragging = false
                above = event.y < edge
                val handle = card.paddingTop + (BAR_DP + HEADING_DP) * density
                onHandle = look.dragBar && stop != SheetStop.CLOSED && !above && event.y < edge + handle
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
                track(event)
            }
            MotionEvent.ACTION_MOVE -> {
                track(event)
                startDragging(event)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return dragging || above
    }

    /** The page may claim its touches, but not one on the bar or the heading. */
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (!onHandle) super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                track(event)
                startDragging(event)
                follow(event)
            }
            MotionEvent.ACTION_UP -> {
                track(event)
                // A slow phone may not have reported the last of the way.
                startDragging(event)
                follow(event)
                val still = abs(event.x - downX) < slop && abs(event.y - downY) < slop
                if (dragging) letGo() else if (above && still) onDismiss()
                release()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) letGo()
                release()
            }
        }
        return true
    }

    private fun startDragging(event: MotionEvent) {
        if (dragging || !onHandle || event.getPointerId(0) != pointer) return
        val x = abs(event.x - downX)
        val y = abs(event.y - downY)
        if (y < slop || y < x) return
        animator?.cancel()
        hideKeyboard()
        dragging = true
        sized = true
        // Without the bit it took to tell, so it doesn't jump. Only that bit: on a
        // slow phone the first move can already be a long way from the touch.
        edgeAtDown = edge
        downY += if (event.y > downY) slop else -slop
    }

    /** The panel's top edge goes where the finger is. */
    private fun follow(event: MotionEvent) {
        if (dragging && event.getPointerId(0) == pointer) moveTo(edgeAtDown + event.y - downY)
    }

    private fun letGo() {
        dragging = false
        val velocity = tracker?.run {
            computeCurrentVelocity(1000)
            yVelocity
        } ?: 0f
        val to = stops.afterDrag(edge, velocity, FLICK_DP * density)
        if (to == SheetStop.CLOSED) onDismiss() else go(to)
    }

    private fun track(event: MotionEvent) {
        tracker?.addMovement(event)
    }

    private fun release() {
        dragging = false
        tracker?.recycle()
        tracker = null
    }

    private companion object {
        const val BAR_DP = 20

        /** The chat's own heading, right under the bar (niio-frontend, src/app/widget/page.jsx). */
        const val HEADING_DP = 48
        const val CORNER_DP = 16
        const val LEAST_SMALL_DP = 320
        const val FLICK_DP = 700
        const val DIM = 110f
        const val MOVE_MS = 260L
        const val WAITING_AFTER_MS = 400L
    }
}
