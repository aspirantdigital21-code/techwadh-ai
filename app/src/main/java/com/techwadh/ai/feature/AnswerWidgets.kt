package com.techwadh.ai

import android.text.InputType
import android.widget.*
import java.math.BigDecimal
import java.math.MathContext

internal fun SaffronActivity.calculator(block: LinearLayout, card: RichText.Card) {
    val fields =
        card.items.map { name ->
            EditText(this).apply {
                hint = name
                inputType =
                    InputType.TYPE_CLASS_NUMBER or
                        InputType.TYPE_NUMBER_FLAG_DECIMAL or
                        InputType.TYPE_NUMBER_FLAG_SIGNED
                filters = arrayOf(android.text.InputFilter.LengthFilter(20))
                block.addView(this)
            }
        }
    val result =
        label("Choose an operation", 14f, Saffron.accent).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    val operations = row()
    for (op in listOf("+", "−", "×", "÷")) {
        operations.addView(
            action(op) {
                result.text =
                    try {
                        val a = BigDecimal(fields.first().text.toString())
                        val b = BigDecimal(fields.last().text.toString())
                        val value =
                            when (op) {
                                "+" -> a + b
                                "−" -> a - b
                                "×" -> a * b
                                else -> a.divide(b, MathContext.DECIMAL64)
                            }
                        "$a $op $b = ${value.stripTrailingZeros().toPlainString()}"
                    } catch (e: NumberFormatException) {
                        "Enter both numbers."
                    } catch (e: ArithmeticException) {
                        "Cannot divide by zero."
                    }
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
    }
    block.addView(operations)
    block.addView(result)
}

internal fun SaffronActivity.chart(block: LinearLayout, card: RichText.Card) {
    val values = card.items.map { it.substringAfterLast('|').trim().toDouble() }
    val scale = values.max().coerceAtLeast(0.00000001)
    for ((i, item) in card.items.withIndex()) {
        block.addView(
            label(item.substringBeforeLast('|') + "  ·  " + item.substringAfterLast('|'), 14f)
        )
        val track = FrameLayout(this).apply { background = shape(Saffron.secondary, 6) }
        val fill = android.view.View(this).apply { background = shape(Saffron.primary, 6) }
        track.addView(fill, 0, dp(10))
        track.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            val w = ((r - l) * values[i] / scale).toInt()
            if (fill.layoutParams.width != w)
                fill.layoutParams = FrameLayout.LayoutParams(w, dp(10))
        }
        block.addView(track, -1, dp(10))
        gap(block)
    }
}
