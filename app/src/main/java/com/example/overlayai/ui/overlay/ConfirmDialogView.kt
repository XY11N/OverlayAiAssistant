package com.example.overlayai.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import com.example.overlayai.R
import com.example.overlayai.ai.models.ActionRiskLevel
import com.example.overlayai.ai.models.PendingToolAction

@SuppressLint("ViewConstructor")
class ConfirmDialogView(
    context: Context,
    action: PendingToolAction,
    private val onDecision: (approved: Boolean) -> Unit
) : FrameLayout(context) {

    val layoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams(
        dpToPx(320),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.CENTER
    }

    init {
        LayoutInflater.from(context).inflate(R.layout.view_confirm_dialog, this, true)

        val badgeView = findViewById<TextView>(R.id.tv_risk_badge)
        val titleView = findViewById<TextView>(R.id.tv_confirm_title)
        val descView = findViewById<TextView>(R.id.tv_confirm_description)
        val cancelBtn = findViewById<Button>(R.id.btn_confirm_cancel)
        val approveBtn = findViewById<Button>(R.id.btn_confirm_approve)

        badgeView.text = action.riskLevel.label
        val badgeColor = when (action.riskLevel) {
            ActionRiskLevel.DANGEROUS -> Color.parseColor("#DC2626")
            ActionRiskLevel.NEEDS_CONFIRM -> Color.parseColor("#D97706")
            ActionRiskLevel.SAFE -> Color.parseColor("#059669")
        }
        badgeView.background = GradientDrawable().apply {
            setColor(badgeColor)
            cornerRadius = dpToPx(6).toFloat()
        }

        titleView.text = action.title
        descView.text = action.description

        if (action.riskLevel == ActionRiskLevel.DANGEROUS) {
            approveBtn.setBackgroundColor(Color.parseColor("#DC2626"))
            approveBtn.text = "Tetap Jalankan"
        }

        cancelBtn.setOnClickListener {
            onDecision(false)
        }

        approveBtn.setOnClickListener {
            onDecision(true)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
