package app.codeeditor

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

private fun View.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

/** Names a control for screen readers. On Android 8 and later a long press shows [tip] too. */
internal fun View.describe(label: String?, tip: String? = label) {
    if (label != null) contentDescription = label
    if (Build.VERSION.SDK_INT >= 26) tooltipText = tip
}

/** Dark icons in the system bars for light themes, light icons for dark ones. */
@Suppress("DEPRECATION")
internal fun Activity.systemBarIcons(dark: Boolean) {
    if (Build.VERSION.SDK_INT >= 30) {
        val both = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.decorView.windowInsetsController?.setSystemBarsAppearance(if (dark) both else 0, both)
    } else {
        val both = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        val v = window.decorView
        v.systemUiVisibility = if (dark) v.systemUiVisibility or both else v.systemUiVisibility and both.inv()
    }
}

/** A circle of one size in the middle of any bounds, [dy] lower where an icon sits below the middle. */
private class Disc(private val radius: Float, private val dy: Float, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    override fun draw(c: Canvas) = c.drawCircle(bounds.exactCenterX(), bounds.exactCenterY() + dy, radius, paint)
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Touch highlight for an icon button: a true circle around the icon, however large the button is. [fill] marks it as on. */
internal fun View.discRipple(accent: Int, size: Int = 40, fill: Int? = null) {
    val r = dp(size) / 2f; val dy = (paddingTop - paddingBottom) / 2f
    background = RippleDrawable(ColorStateList.valueOf((accent and 0xFFFFFF) or 0x33000000), fill?.let { Disc(r, dy, it) }, Disc(r, dy, Color.WHITE))
}

internal fun dialogTheme(pal: Palette) = if (pal.dark) android.R.style.Theme_Material_Dialog_Alert
    else android.R.style.Theme_Material_Light_Dialog_Alert

internal fun AlertDialog.Builder.showStyled(pal: Palette) { show().style(pal) }

/** Gives a shown dialog the colors and corners of the editor theme. */
internal fun AlertDialog.style(pal: Palette) {
    val root = window?.decorView ?: return
    window?.setBackgroundDrawable(InsetDrawable(GradientDrawable().apply {
        setColor(pal.surface); cornerRadius = root.dp(24).toFloat(); setStroke(root.dp(1), pal.divider)
    }, root.dp(20)))
    findViewById<TextView>(android.R.id.message)?.setTextColor(pal.text)
    findViewById<TextView>(context.resources.getIdentifier("alertTitle", "id", "android"))?.setTextColor(pal.text)
    for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE)) getButton(which)?.apply {
        setTextColor(if (which == AlertDialog.BUTTON_POSITIVE) pal.accent else pal.sub); isAllCaps = false; textSize = 15f
    }
    fun tint(v: View) {
        if (v is EditText) {
            v.setTextColor(pal.text); v.setHintTextColor(pal.sub); v.backgroundTintList = ColorStateList.valueOf(pal.accent)
        } else if (v is ViewGroup) for (i in 0 until v.childCount) tint(v.getChildAt(i))
    }
    tint(root)
}

/** One menu row. [checked] is null for a plain action. A null entry in the list draws a divider. */
internal class MenuAction(val icon: Glyph, val label: String, val checked: Boolean? = null, val run: () -> Unit)

internal fun showActionMenu(anchor: View, pal: Palette, items: List<MenuAction?>) {
    val ctx = anchor.context
    fun dp(v: Int) = anchor.dp(v)
    val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
    val window = PopupWindow(ctx)
    for (item in items) {
        if (item == null) {
            col.addView(View(ctx).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(0, dp(6), 0, dp(6)) })
            continue
        }
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(16), 0); minimumHeight = dp(48); isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf((pal.accent and 0xFFFFFF) or 0x33000000), null, ColorDrawable(Color.WHITE))
            if (item.checked != null) contentDescription = "${item.label}, ${if (item.checked) "on" else "off"}"
            setOnClickListener { window.dismiss(); item.run() }
        }
        row.addView(ImageView(ctx).apply { setImageDrawable(PathIcon(item.icon, dp(22), pal.sub)) }, LinearLayout.LayoutParams(dp(22), dp(22)))
        row.addView(TextView(ctx).apply { text = item.label; textSize = 15f; setTextColor(pal.text); setPadding(dp(14), dp(8), dp(8), dp(8)) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (item.checked == true) row.addView(ImageView(ctx).apply { setImageDrawable(PathIcon(Icons.CHECK, dp(20), pal.accent)) },
            LinearLayout.LayoutParams(dp(20), dp(20)))
        col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    window.apply {
        contentView = ScrollView(ctx).apply { addView(col); isVerticalScrollBarEnabled = false; clipToOutline = true
            background = GradientDrawable().apply { setColor(pal.surface); cornerRadius = dp(18).toFloat(); setStroke(dp(1), pal.divider) } }
        width = dp(248); height = ViewGroup.LayoutParams.WRAP_CONTENT
        isFocusable = true; isOutsideTouchable = true; elevation = dp(12).toFloat()
        setBackgroundDrawable(GradientDrawable().apply { setColor(pal.surface); cornerRadius = dp(18).toFloat() })
        showAsDropDown(anchor, dp(-8), dp(-4), Gravity.END)
    }
}
