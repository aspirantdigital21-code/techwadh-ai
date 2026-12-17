package com.techwadh.ai

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View

object Saffron {
    val bg = Color.parseColor("#FFF7ED")
    val secondary = Color.parseColor("#FFF0DB")
    val surface = Color.parseColor("#FFFCF7")
    val primary = Color.parseColor("#C46A24")
    val accent = Color.parseColor("#9E470D")
    val panel = Color.parseColor("#FFE4C2")
    val ink = Color.parseColor("#30251D")
    val muted = Color.parseColor("#796654")
    val border = Color.parseColor("#EAD5BC")
    val error = Color.parseColor("#BA3B32")
    val success = Color.parseColor("#39845A")
    const val title = 30f
    const val body = 16f
    const val caption = 13f
    const val space = 8
    const val radius = 18
    const val elevation = 4
    const val target = 48
    const val icon = 22
    const val enter = 260L
    const val quick = 150L
    const val disabled = .42f

    fun ripple(base: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(0x229E470D), base, null)
}

fun View.arrive(enabled: Boolean) {
    if (!enabled || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
    alpha = 0f
    translationY = resources.displayMetrics.density * 10
    animate()
        .alpha(1f)
        .translationY(0f)
        .setDuration(Saffron.enter)
        .setInterpolator(android.view.animation.DecelerateInterpolator())
        .start()
}
