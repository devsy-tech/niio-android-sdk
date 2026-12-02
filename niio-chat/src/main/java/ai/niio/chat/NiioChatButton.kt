package ai.niio.chat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A floating "chat with us" button that opens the chat. Round with just the
 * icon, or a pill when given text:
 *
 * ```xml
 * <ai.niio.chat.NiioChatButton
 *     android:layout_width="wrap_content"
 *     android:layout_height="wrap_content"
 *     android:layout_gravity="bottom|end"
 *     android:layout_margin="20dp"
 *     app:niio_text="Chat with us"
 *     app:niio_color="#0F766E" />
 * ```
 *
 * Before [NiioChat.configure] a tap calls [onNotConfigured] (if set) instead.
 */
class NiioChatButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val icon = ImageView(context)
    private val label = TextView(context)

    /** Runs when tapped before the chat is configured (e.g. to sign the customer in). */
    var onNotConfigured: (() -> Unit)? = null

    var text: CharSequence?
        get() = label.text
        set(value) {
            label.text = value
            label.visibility = if (value.isNullOrEmpty()) GONE else VISIBLE
            val side = dp(if (value.isNullOrEmpty()) 16 else 20)
            setPadding(side, 0, side, 0)
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumWidth = dp(56)
        minimumHeight = dp(56)
        isClickable = true
        isFocusable = true
        elevation = dp(6).toFloat()

        val a = context.obtainStyledAttributes(attrs, R.styleable.NiioChatButton, defStyleAttr, 0)
        val color = a.getColor(R.styleable.NiioChatButton_niio_color, DEFAULT_COLOR)
        val content = a.getColor(R.styleable.NiioChatButton_niio_contentColor, Color.WHITE)
        val text = a.getString(R.styleable.NiioChatButton_niio_text)
        a.recycle()

        background = RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(28).toFloat()
            },
            null,
        )

        icon.setImageResource(R.drawable.niio_ic_chat)
        icon.imageTintList = ColorStateList.valueOf(content)
        icon.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(icon, LayoutParams(dp(24), dp(24)))

        label.setTextColor(content)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        label.typeface = Typeface.DEFAULT_BOLD
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(10)
        })
        this.text = text
        contentDescription = text ?: context.getString(R.string.niio_open_chat)

        setOnClickListener {
            when {
                NiioChat.isConfigured -> NiioChat.open(context)
                onNotConfigured != null -> onNotConfigured?.invoke()
                else -> Log.w("NiioChat", "NiioChatButton tapped before NiioChat.configure(...)")
            }
        }
    }

    private fun dp(value: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val DEFAULT_COLOR = 0xFF18181B.toInt()
    }
}
