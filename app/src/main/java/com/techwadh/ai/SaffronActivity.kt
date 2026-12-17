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
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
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
    protected val prefs by lazy { getSharedPreferences("local", MODE_PRIVATE) }
    protected val font
        get() = prefs.getInt("font", Saffron.body.toInt()).toFloat()

    protected val motion
        get() =
            prefs.getBoolean("motion", true) &&
                android.animation.ValueAnimator.areAnimatorsEnabled()

    protected fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    protected fun shape(color: Int, radius: Int = Saffron.radius, stroke: Boolean = false) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke) setStroke(dp(1), Saffron.border)
        }

    protected fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    protected fun row() =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

    protected fun label(s: String, size: Float = font, color: Int = ink) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(), 1.05f)
        }

    protected fun action(s: String, filled: Boolean = false, run: () -> Unit) =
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

    protected fun gap(parent: LinearLayout, n: Int = Saffron.space) {
        parent.addView(
            View(this),
            LinearLayout.LayoutParams(
                if (parent.orientation == LinearLayout.HORIZONTAL) dp(n) else 1,
                if (parent.orientation == LinearLayout.VERTICAL) dp(n) else 1,
            ),
        )
    }

    protected fun addAction(parent: LinearLayout, s: String, run: () -> Unit) {
        parent.addView(action(s, run = run))
        gap(parent, 6)
    }

    protected fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    protected fun icon(res: Int, name: String, click: () -> Unit) =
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

    protected fun open(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank())
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                .onFailure { toast("No browser available") }
    }

    protected fun sheet(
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

    protected fun copy(s: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(
            ClipData.newPlainText("Techwadh AI", s)
        )
        toast("Copied")
    }

    protected val markdown by lazy {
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

    protected fun renderMarkdown(parent: LinearLayout, text: String, sources: JSONArray?) {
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
            val block =
                col().apply {
                    background = shape(Saffron.secondary, 14, true)
                    setPadding(dp(9), dp(8), dp(9), dp(8))
                }
            val bar = row()
            bar.addView(
                label(m.groupValues[1].ifBlank { "Code" }, 12f, muted),
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            addAction(bar, "Copy code") { copy(code) }
            block.addView(bar)
            val span = SpannableString(code)
            val words =
                Regex(
                    "\\b(fun|class|val|var|def|import|return|if|else|for|while|public|private|const|let|function|true|false|null|new|print|package|echo|export)\\b"
                )
            for (w in words.findAll(code)) span.setSpan(
                ForegroundColorSpan(accent),
                w.range.first,
                w.range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            val view =
                label("", 14f).apply {
                    typeface = Typeface.MONOSPACE
                    this.text = span
                    setHorizontallyScrolling(true)
                }
            block.addView(HorizontalScrollView(this).apply { addView(view) })
            parent.addView(block)
            gap(parent, 7)
            at = m.range.last + 1
        }
        prose(text.substring(at))
    }
}
