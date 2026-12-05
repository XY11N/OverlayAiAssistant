package com.example.overlayai.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.overlayai.R

@SuppressLint("ViewConstructor")
class ChatPanelView(
    context: Context,
    private val onSendMessage: (userText: String, includeScreen: Boolean) -> Unit,
    private val onReadScreenClick: () -> Unit,
    private val onCloseClick: () -> Unit
) : FrameLayout(context) {

    // Tanpa FLAG_NOT_FOCUSABLE agar EditText bisa memunculkan keyboard (IME)
    val layoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams(
        dpToPx(340),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.CENTER
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    private val scrollView: ScrollView
    private val messagesContainer: LinearLayout
    private val inputEditText: EditText
    private val sendButton: ImageButton
    private val readScreenButton: Button
    private val closeButton: ImageButton
    private val statusTextView: TextView

    private var activeStreamingTextView: TextView? = null
    private var isBusy = false

    init {
        LayoutInflater.from(context).inflate(R.layout.view_chat_panel, this, true)

        scrollView = findViewById(R.id.chat_scroll_view)
        messagesContainer = findViewById(R.id.chat_messages_container)
        inputEditText = findViewById(R.id.et_chat_input)
        sendButton = findViewById(R.id.btn_send_chat)
        readScreenButton = findViewById(R.id.btn_read_screen)
        closeButton = findViewById(R.id.btn_close_chat)
        statusTextView = findViewById(R.id.tv_chat_status)

        sendButton.setOnClickListener {
            if (isBusy) return@setOnClickListener
            val text = inputEditText.text.toString().trim()
            if (text.isNotEmpty()) {
                inputEditText.setText("")
                onSendMessage(text, false)
            }
        }

        readScreenButton.setOnClickListener {
            if (isBusy) return@setOnClickListener
            onReadScreenClick()
        }

        closeButton.setOnClickListener {
            onCloseClick()
        }

        appendSystemMessage("Halo! Ketik perintah atau tekan \"Baca Layar\" untuk menganalisis layar saat ini.")
    }

    fun setLoadingState(loading: Boolean, statusLabel: String = "") {
        isBusy = loading
        sendButton.isEnabled = !loading
        readScreenButton.isEnabled = !loading
        sendButton.alpha = if (loading) 0.45f else 1.0f
        readScreenButton.alpha = if (loading) 0.45f else 1.0f

        if (statusLabel.isNotBlank()) {
            statusTextView.visibility = View.VISIBLE
            statusTextView.text = statusLabel
        } else {
            statusTextView.visibility = View.GONE
        }
    }

    fun appendUserMessage(text: String) {
        activeStreamingTextView = null
        val bubble = createMessageBubble(
            text = text,
            bgColor = Color.parseColor("#2563EB"),
            textColor = Color.WHITE,
            alignRight = true
        )
        messagesContainer.addView(bubble)
        scrollToBottom()
    }

    fun startAiStreamingMessage() {
        val tv = createMessageBubble(
            text = "...",
            bgColor = Color.parseColor("#1E293B"),
            textColor = Color.parseColor("#F8FAFC"),
            alignRight = false
        )
        activeStreamingTextView = tv
        messagesContainer.addView(tv)
        scrollToBottom()
    }

    fun appendAiToken(token: String) {
        val tv = activeStreamingTextView ?: run {
            startAiStreamingMessage()
            activeStreamingTextView!!
        }
        if (tv.text.toString() == "...") {
            tv.text = token
        } else {
            tv.append(token)
        }
        scrollToBottom()
    }

    fun finishAiStreamingMessage() {
        activeStreamingTextView = null
        scrollToBottom()
    }

    fun appendSystemMessage(text: String) {
        activeStreamingTextView = null
        val tv = createMessageBubble(
            text = text,
            bgColor = Color.parseColor("#334155"),
            textColor = Color.parseColor("#CBD5E1"),
            alignRight = false
        ).apply {
            setTypeface(null, Typeface.ITALIC)
            textSize = 12f
        }
        messagesContainer.addView(tv)
        scrollToBottom()
    }

    fun appendErrorMessage(errorText: String) {
        activeStreamingTextView = null
        val tv = createMessageBubble(
            text = "⚠ $errorText",
            bgColor = Color.parseColor("#7F1D1D"),
            textColor = Color.parseColor("#FECACA"),
            alignRight = false
        )
        messagesContainer.addView(tv)
        scrollToBottom()
    }

    private fun createMessageBubble(
        text: String,
        bgColor: Int,
        textColor: Int,
        alignRight: Boolean
    ): TextView {
        val shape = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dpToPx(12).toFloat()
        }

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = if (alignRight) Gravity.END else Gravity.START
            topMargin = dpToPx(4)
            bottomMargin = dpToPx(4)
            if (alignRight) {
                marginStart = dpToPx(36)
            } else {
                marginEnd = dpToPx(24)
            }
        }

        return TextView(context).apply {
            layoutParams = params
            background = shape
            setTextColor(textColor)
            textSize = 13.5f
            setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
            this.text = text
        }
    }

    private fun scrollToBottom() {
        scrollView.post {
            scrollView.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
