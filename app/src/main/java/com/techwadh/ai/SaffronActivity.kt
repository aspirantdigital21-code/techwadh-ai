package com.techwadh.ai

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Spanned
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.view.*
import androidx.recyclerview.widget.*
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.techwadh.ai.Saffron.accent
import com.techwadh.ai.Saffron.ink
import com.techwadh.ai.Saffron.muted
import com.techwadh.ai.Saffron.surface
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import org.json.JSONArray

abstract class SaffronActivity : Activity() {
    internal val prefs by lazy { getSharedPreferences("local", MODE_PRIVATE) }
    internal val font
        get() = prefs.getInt("font", Saffron.body.toInt()).toFloat()

    internal val motion
        get() =
            prefs.getBoolean("motion", true) &&
                android.animation.ValueAnimator.areAnimatorsEnabled()

    internal fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    internal fun shape(color: Int, radius: Int = Saffron.radius, stroke: Boolean = false) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke) setStroke(dp(1), Saffron.border)
        }

    internal fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    internal fun row() =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

    internal fun label(s: String, size: Float = font, color: Int = ink) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(), 1.05f)
        }

    internal fun action(s: String, filled: Boolean = false, run: () -> Unit) =
        TextView(this).apply {
            text = s
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (filled) Color.WHITE else accent)
            background = Saffron.ripple(shape(if (filled) accent else surface, 18, true))
            setPadding(dp(13), dp(10), dp(13), dp(10))
            minHeight = dp(Saffron.target)
            setOnClickListener {
                if (prefs.getBoolean("haptic", true))
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                run()
            }
        }

    internal fun gap(parent: LinearLayout, n: Int = Saffron.space) {
        parent.addView(
            View(this),
            LinearLayout.LayoutParams(
                if (parent.orientation == LinearLayout.HORIZONTAL) dp(n) else 1,
                if (parent.orientation == LinearLayout.VERTICAL) dp(n) else 1,
            ),
        )
    }

    internal fun addAction(parent: LinearLayout, s: String, run: () -> Unit) {
        parent.addView(action(s, run = run))
        gap(parent, 6)
    }

    internal fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    internal fun icon(res: Int, name: String, click: () -> Unit) =
        ImageButton(this).apply {
            setImageResource(res)
            setColorFilter(ink)
            contentDescription = name
            tooltipText = name
            layoutParams = LinearLayout.LayoutParams(dp(Saffron.target), dp(Saffron.target))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp((Saffron.target - Saffron.icon) / 2))
            background = Saffron.ripple(shape(surface, 24))
            setOnClickListener {
                if (prefs.getBoolean("haptic", true))
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                click()
            }
        }

    internal fun open(url: String) {
        val uri = Uri.parse(url)
        if (Evidence.canonical(url) != null)
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                .onFailure { toast("No browser available") }
    }

    internal fun sheet(
        title: String,
        choices: List<String>,
        selected: String = "",
        pick: (String) -> Unit,
    ) {
        getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(window.decorView.windowToken, 0)
        val dialog = BottomSheetDialog(this)
        val content =
            col().apply {
                setPadding(dp(20))
                background = shape(surface, 24)
            }
        content.addView(label(title, 22f).apply { typeface = Typeface.SERIF })
        gap(content, 16)
        for (choice in choices) {
            content.addView(
                action(choice) {
                        dialog.dismiss()
                        pick(choice)
                    }
                    .apply {
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        if (
                            choice == selected ||
                                choice.startsWith("Nemotron 3 Ultra") &&
                                    title.endsWith("Nemotron 3 Ultra")
                        )
                            setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_check, 0)
                    }
            )
            gap(content)
        }
        dialog.setContentView(ScrollView(this).apply { addView(content) })
        dialog.setDismissWithAnimation(motion)
        if (!motion) dialog.window?.setWindowAnimations(0)
        dialog.show()
        dialog.behavior.state =
            com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
    }

    internal fun copy(s: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(
            ClipData.newPlainText("Techwadh AI", s).apply {
                description.extras =
                    android.os.PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
            }
        )
        toast("Copied")
    }

    internal val markdown by lazy {
        Markwon.builder(this)
            .usePlugin(TablePlugin.create(this))
            .usePlugin(
                object : io.noties.markwon.AbstractMarkwonPlugin() {
                    override fun configureConfiguration(
                        builder: io.noties.markwon.MarkwonConfiguration.Builder
                    ) {
                        builder.linkResolver { _, link -> open(link) }
                    }
                }
            )
            .build()
    }

    internal abstract fun saveCode(code: String, extension: String)

    internal inner class LiveAnswer(val box: LinearLayout) {
        private var consumed = 0
        private val current = col().also { box.addView(it) }
        private var fence = false
        private var scan = 0

        fun update(value: String, sources: JSONArray) {
            if (value.length < consumed) return
            while (scan < value.length) {
                val newline = value.indexOf('\n', scan)
                if (newline < 0) break
                val line = value.substring(scan, newline).trim()
                if (line.startsWith("```")) fence = !fence
                scan = newline + 1
                if (!fence && line.isEmpty()) {
                    val block = col()
                    renderMarkdown(block, value.substring(consumed, scan), sources)
                    box.addView(block, box.childCount - 1)
                    consumed = scan
                }
            }
            current.removeAllViews()
            val tail = value.substring(consumed)
            if (tail.isNotEmpty())
                renderMarkdown(current, tail + if (fence) "\n```" else "", sources)
        }
    }

    private fun card(parent: LinearLayout, card: RichText.Card) {
        val block =
            col().apply {
                background = shape(surface, 18, true)
                setPadding(dp(12))
            }
        block.addView(label(card.title, 18f))
        val feedback = label("", 14f, accent)
        if (card.type == "chart") chart(block, card)
        else if (card.type == "calculator") calculator(block, card)
        else
            for ((i, item) in card.items.withIndex()) when (card.type) {
                "flow",
                "comparison" -> {
                    if (i > 0 && card.type == "flow")
                        block.addView(
                            ImageView(this).apply { setImageResource(R.drawable.ic_down) },
                            -1,
                            dp(24),
                        )
                    block.addView(
                        label(item).apply {
                            background = shape(Saffron.secondary, 12)
                            setPadding(dp(12))
                        }
                    )
                    gap(block, 4)
                }
                "checklist" ->
                    block.addView(
                        CheckBox(this).apply {
                            text = item
                            minHeight = dp(48)
                            setTextColor(ink)
                        }
                    )
                "quiz" ->
                    block.addView(
                        action(item) {
                            feedback.text =
                                if (i == card.answer) "Matches the suggested answer"
                                else "Try another answer"
                        }
                    )
                else -> block.addView(label("${i+1}   $item").apply { setPadding(dp(8)) })
            }
        if (card.type == "quiz") block.addView(feedback)
        parent.addView(block)
    }

    internal fun renderMarkdown(parent: LinearLayout, text: String, sources: JSONArray?) {
        val fence = Regex("(?s)\u0060\u0060\u0060([^\\n]*)\\n(.*?)\u0060\u0060\u0060")
        var at = 0
        fun prose(s: String) {
            if (s.isNotBlank()) {
                val t = label("")
                t.setLinkTextColor(accent)
                markdown.setMarkdown(t, s)
                val spans = t.text as? android.text.Spannable
                if (spans != null && sources != null) {
                    for (hit in Regex("\\[([1-9][0-9]?)\\]").findAll(spans)) {
                        val url =
                            sources.optJSONObject(hit.groupValues[1].toInt() - 1)?.optString("url")
                                ?: continue
                        val from = hit.range.first
                        val to = hit.range.last + 1
                        if (
                            spans
                                .getSpans(from, to, android.text.style.ClickableSpan::class.java)
                                .isNotEmpty()
                        )
                            continue
                        spans.setSpan(
                            object : android.text.style.ClickableSpan() {
                                override fun onClick(widget: View) {
                                    open(url)
                                }
                            },
                            from,
                            to,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                parent.addView(t)
            }
        }
        for (m in fence.findAll(text)) {
            prose(text.substring(at, m.range.first))
            val code = m.groupValues[2]
            val lang = m.groupValues[1].trim().substringBefore(" ").take(30)
            val spec = if (lang == "techwadh") RichText.parse(code) else null
            if (spec != null) {
                card(parent, spec)
                at = m.range.last + 1
                continue
            }
            val block =
                col().apply {
                    background = shape(Saffron.secondary, 14, true)
                    setPadding(dp(9))
                }
            val bar = row()
            bar.addView(
                label(lang.ifBlank { "Code" }, 12f, muted),
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            bar.addView(action("Copy code") { copy(code) })
            var wrap = false
            var numbered = false
            var expanded = code.length <= 4000
            val area = col()
            fun draw() {
                area.removeAllViews()
                val value = if (expanded) code else code.take(4000) + "\n…"
                val display =
                    if (numbered)
                        value.lineSequence().mapIndexed { i, l -> "${i+1}  $l" }.joinToString("\n")
                    else value
                val view =
                    label("", 14f).apply {
                        typeface = Typeface.MONOSPACE
                        this.text = RichText.highlight(display, lang)
                        setHorizontallyScrolling(!wrap)
                    }
                if (wrap) area.addView(view)
                else area.addView(HorizontalScrollView(this).apply { addView(view) })
            }
            bar.addView(
                icon(R.drawable.ic_more, "Code options") {
                    val menu =
                        mutableListOf(
                            if (wrap) "Scroll horizontally" else "Wrap lines",
                            if (numbered) "Hide line numbers" else "Line numbers",
                            "Export code",
                        )
                    if (code.length > 4000) menu.add(if (expanded) "Collapse" else "Show all")
                    sheet("Code", menu) { choice ->
                        when (menu.indexOf(choice)) {
                            0 -> wrap = !wrap
                            1 -> numbered = !numbered
                            2 -> saveCode(code, lang)
                            else -> expanded = !expanded
                        }
                        draw()
                    }
                }
            )
            block.addView(bar)
            block.addView(area)
            draw()
            if (!expanded)
                block.addView(
                    action("Show all") {
                        expanded = true
                        draw()
                        block.removeViewAt(2)
                    }
                )
            parent.addView(block)
            gap(parent, 7)
            at = m.range.last + 1
        }
        prose(text.substring(at))
    }
}
