package com.xyron.photosync

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildScreen())
    }

    private fun buildScreen(): LinearLayout {
        val background = 0xFFF5F6FA.toInt()
        val ink = 0xFF17182B.toInt()
        val muted = 0xFF687086.toInt()
        val green = 0xFF16794A.toInt()

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(32))
            setBackgroundColor(background)

            addView(TextView(this@MainActivity).apply {
                text = "XYRON"
                textSize = 15f
                letterSpacing = 0.22f
                setTextColor(0xFF666B85.toInt())
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
            }, matchWidth())

            addView(TextView(this@MainActivity).apply {
                text = "PhotoSync"
                textSize = 32f
                setTextColor(ink)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(28))
            }, matchWidth())

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(30), dp(24), dp(28))
                setBackgroundColor(0xFFFFFFFF.toInt())
                elevation = dp(3).toFloat()
            }

            card.addView(TextView(this@MainActivity).apply {
                text = "✓"
                textSize = 34f
                setTextColor(green)
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
            }, matchWidth())

            card.addView(TextView(this@MainActivity).apply {
                text = "NO TRANSFER ACTIVE"
                textSize = 17f
                letterSpacing = 0.04f
                setTextColor(green)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, dp(12))
            }, matchWidth())

            card.addView(TextView(this@MainActivity).apply {
                text = "Nothing is being transferred."
                textSize = 18f
                setTextColor(ink)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
            }, matchWidth())

            card.addView(TextView(this@MainActivity).apply {
                text = "XYRON PhotoSync is currently a status-only app. It does not access your photos or videos, select files, or send data anywhere."
                textSize = 14f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1f)
                setPadding(0, dp(12), 0, 0)
            }, matchWidth())

            addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))

            addView(TextView(this@MainActivity).apply {
                text = "You can safely close this screen."
                textSize = 13f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setPadding(0, dp(24), 0, 0)
            }, matchWidth())
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}
