package com.owlfile.app

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.*
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** Black, grey and lead grey, on a dark ground or a light one. State is told by brightness, shape and words, never by a colour of its own. */
object K {
    const val CLEAR = 0; const val SPLASH = 0xFF0E0F10.toInt()
    var dark = true; private set
    var BG = 0; private set
    var CARD = 0; private set
    var RAISED = 0; private set
    var LINE = 0; private set
    /** Lines and marks that should stay quiet. */
    var DIM = 0; private set
    var SOFT = 0; private set
    var TEXT = 0; private set
    /** The strongest surface, and what is written on it. */
    var MAIN = 0; private set
    var ON = 0; private set
    var WASH = 0; private set
    var PICK = 0; private set
    fun set(c: Context) {
        dark = when (Opt.theme) { 1, 3 -> true; 2 -> false; else -> c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_NO }
        fun h(v: Long) = v.toInt()
        if (dark) { BG = h(0xFF121315); CARD = h(0xFF1B1D20); RAISED = h(0xFF26292D); LINE = h(0xFF33373C); DIM = h(0xFF6B717A); SOFT = h(0xFF9DA3AB); TEXT = h(0xFFF6F7F8); MAIN = h(0xFFE9EBEE); ON = h(0xFF0E0F11); WASH = 0x22FFFFFF; PICK = h(0xFF2D3136) }
        if (Opt.theme == 3) { BG = h(0xFF000000); CARD = h(0xFF111214); RAISED = h(0xFF1E2023); LINE = h(0xFF292C30); PICK = h(0xFF25282C) }
        if (!dark) { BG = h(0xFFEEF0F2); CARD = h(0xFFFFFFFF); RAISED = h(0xFFE1E4E7); LINE = h(0xFFD0D4D9); DIM = h(0xFF848B94); SOFT = h(0xFF565C65); TEXT = h(0xFF14161A); MAIN = h(0xFF1F2226); ON = h(0xFFF6F7F8); WASH = 0x18000000; PICK = h(0xFFD6DADF) }
    }
}
fun mix(a: Int, b: Int, t: Float): Int { val k = t.coerceIn(0f, 1f); fun m(s: Int) = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * k + .5f).toInt()
            return Color.argb(m(24), m(16), m(8), m(0)) }
fun fade(c: Int, a: Float) = c and 0xFFFFFF or ((Color.alpha(c) * a.coerceIn(0f, 1f) + .5f).toInt() shl 24)
fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Everything moves with the same hand: quick to answer, soft to land. */
object Ease {
    val out = PathInterpolator(.2f, .8f, .2f, 1f); val both = PathInterpolator(.4f, 0f, .2f, 1f); val spring = PathInterpolator(.3f, 1.45f, .5f, 1f)
    val still get() = !Opt.motion || !ValueAnimator.areAnimatorsEnabled()
    fun run(ms: Long, from: Float = 0f, to: Float = 1f, by: android.animation.TimeInterpolator = out, end: () -> Unit = {}, f: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply { duration = if (still) 0 else ms; interpolator = by; addUpdateListener { f(it.animatedValue as Float) }; addListener(object : android.animation.AnimatorListenerAdapter() { private var cut = false; override fun onAnimationCancel(a: android.animation.Animator) { cut = true }; override fun onAnimationEnd(a: android.animation.Animator) { if (!cut) end() } }); start() }
}

private val faces = HashMap<Int, Typeface>()
fun Context.face(weight: Int): Typeface = faces.getOrPut(weight) { runCatching { resources.getFont(when (weight) { 600 -> R.font.plex_semibold; 500 -> R.font.plex_medium; else -> R.font.plex_regular }) }.getOrDefault(if (weight == 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT) }
fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()
fun Context.sp(v: Number): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v.toFloat(), resources.displayMetrics)

fun round(color: Int, r: Float, line: Int = 0, w: Int = 0) = GradientDrawable().apply { setColor(color); cornerRadius = r; if (w > 0) setStroke(w, line) }
fun Context.press(color: Int, r: Number, line: Int = 0): Drawable { val rad = dp(r).toFloat(); return RippleDrawable(ColorStateList.valueOf(K.WASH), round(color, rad, line, if (line != 0) dp(1) else 0), round(Color.WHITE, rad)) }

fun Context.text(s: CharSequence, size: Number = 15, color: Int = K.TEXT, weight: Int = 400, max: Int = 0): TextView = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat()); setTextColor(color); typeface = face(weight); includeFontPadding = false
    setLineSpacing(0f, 1.25f); textDirection = if (App.arabic) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    if (max > 0) { maxLines = max; ellipsize = TextUtils.TruncateAt.END }
}
/** Paths, addresses and numbers read left to right even inside an Arabic page. */
fun <T : TextView> T.ltr(): T = apply { textDirection = View.TEXT_DIRECTION_LTR }
/** A file's own name goes the way its first letter goes. */
fun <T : TextView> T.free(): T = apply { textDirection = View.TEXT_DIRECTION_FIRST_STRONG }
/** Keeps a name in one piece inside a sentence of the other direction. */
fun iso(s: String) = "\u2068$s\u2069"

fun Context.icon(res: Int, size: Number = 22, color: Int = K.TEXT): ImageView = ImageView(this).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color); layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
/** Arrows point the way the language reads. They are drawn for Latin. */
fun ImageView.mirrored() = apply { scaleX = if (App.arabic) -1f else 1f }

fun Context.col(vararg v: View, gap: Number = 0): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEachIndexed { i, x -> put(x, top = if (i == 0) 0 else gap) } }
fun Context.row(vararg v: View, gap: Number = 0): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; v.forEachIndexed { i, x -> addView(x, ((x.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(-2, -2)).apply { if (i > 0) marginStart = dp(gap) }) } }
fun <T : View> T.grow(): T = apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
fun <T : View> T.pad(h: Number, v: Number = h): T = apply { setPadding(context.dp(h), context.dp(v), context.dp(h), context.dp(v)) }
fun LinearLayout.put(v: View, top: Number = 0, bottom: Number = 0, side: Number = 0): LinearLayout = apply {
    val w = v.layoutParams
    addView(v, LinearLayout.LayoutParams(w?.width?.takeIf { it > 0 || it == -2 } ?: -1, w?.height ?: -2, (w as? LinearLayout.LayoutParams)?.weight ?: 0f).apply { topMargin = context.dp(top); bottomMargin = context.dp(bottom); marginStart = context.dp(side); marginEnd = context.dp(side); gravity = (w as? LinearLayout.LayoutParams)?.gravity ?: -1 })
}
fun <T : View> T.tap(label: String? = null, f: () -> Unit): T = apply { isClickable = true; isFocusable = true; if (label != null) contentDescription = label; setOnClickListener { f() } }
/** Gives a little under the finger. */
fun <T : View> T.springy(): T = apply { stateListAnimator = null; setOnTouchListener { v, e -> if (!Ease.still) when (e.actionMasked) { MotionEvent.ACTION_DOWN -> v.animate().scaleX(.965f).scaleY(.965f).setDuration(110).setInterpolator(Ease.out); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Ease.spring) }; false } }
fun View.buzz(strong: Boolean = false) { performHapticFeedback(if (strong && Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK) }

fun Context.card(vararg v: View, gap: Number = 10): LinearLayout = col(*v, gap = gap).apply { background = round(K.CARD, dp(20).toFloat()); pad(16, 15) }
fun Context.button(label: String, primary: Boolean = true, res: Int = 0, f: () -> Unit): LinearLayout {
    val fg = if (primary) K.ON else K.TEXT; val tv = text(label, 15, fg, 600, 2).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER; minimumHeight = dp(50); pad(16, 9); background = press(if (primary) K.MAIN else K.RAISED, 15)
        if (res != 0) addView(icon(res, 19, fg), LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(9) })
        addView(tv); tap(label, f); accessibilityDelegate = asButton; springy()
    }
}
private val asButton = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = Button::class.java.name } }
fun View.enabledLook(on: Boolean) { isEnabled = on; isClickable = on; alpha = if (on) 1f else .4f }
fun Context.iconButton(res: Int, label: String, color: Int = K.TEXT, size: Number = 46, f: () -> Unit): ImageView = icon(res, size, color).apply { pad((size.toFloat() - 22) / 2); background = RippleDrawable(ColorStateList.valueOf(K.WASH), null, round(Color.WHITE, dp(24).toFloat())); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES; tooltipText = label; tap(label, f) }
fun Context.chip(s: String, on: Boolean = false, res: Int = 0, f: (() -> Unit)? = null): LinearLayout = LinearLayout(this).apply {
    gravity = Gravity.CENTER; pad(13, 8); minimumHeight = dp(38); val fg = if (on) K.ON else K.TEXT; background = press(if (on) K.MAIN else K.RAISED, 20)
    if (res != 0) addView(icon(res, 17, fg), LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(7) })
    addView(text(s, 13, fg, 500, 1)); if (f != null) { tap(s, f); springy() }; isSelected = on
}
fun Context.item(res: Int, title: String, sub: String? = null, end: View? = null, f: (() -> Unit)? = null): LinearLayout {
    val words = col(text(title, 15, K.TEXT, 500)); if (!sub.isNullOrEmpty()) words.put(text(sub, 13, K.SOFT), top = 3)
    val r = row(); if (res != 0) r.addView(icon(res, 22, K.TEXT))
    r.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = if (res != 0) dp(14) else 0; marginEnd = dp(10) })
    if (end != null) r.addView(end) else if (f != null) r.addView(icon(R.drawable.ic_chevron, 17, K.DIM).apply { scaleX = if (App.arabic) 1f else -1f })
    r.minimumHeight = dp(56); r.pad(16, 11)
    if (end is Toggle) { r.background = press(K.CLEAR, 16); r.isClickable = true; r.setOnClickListener { end.performClick() } } else if (f != null) { r.background = press(K.CLEAR, 16); r.tap(null, f) }
    return r
}
fun Context.group(vararg v: View): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(K.CARD, dp(20).toFloat()); clipToOutline = true; v.forEachIndexed { i, x -> if (i > 0) addView(View(context).apply { setBackgroundColor(K.LINE) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(52); marginEnd = dp(16) }); put(x) } }
fun Context.heading(s: String) = text(s, 13, K.SOFT, 500).pad(6, 0)
fun Context.note(s: CharSequence, res: Int = R.drawable.ic_info): LinearLayout = LinearLayout(this).apply { background = round(K.CLEAR, dp(15).toFloat(), K.LINE, dp(1)); pad(14, 12); addView(icon(res, 18, K.SOFT), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10); topMargin = dp(1) }); addView(text(s, 13, K.SOFT), LinearLayout.LayoutParams(0, -2, 1f)) }

class Toggle(ctx: Context, on: Boolean, label: String, val changed: (Boolean) -> Unit) : View(ctx) {
    var on = on; private set
    private var pos = if (on) 1f else 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true; isFocusable = true; contentDescription = label; setOnClickListener { set(!this.on); buzz(); changed(this.on) }; layoutParams = LinearLayout.LayoutParams(ctx.dp(50), ctx.dp(40)) }
    fun set(v: Boolean) { if (v == on) return; on = v; Ease.run(200, pos, if (v) 1f else 0f) { pos = it; invalidate() } }
    override fun onDraw(cv: Canvas) {
        val h = context.dp(28).toFloat(); val y = (height - h) / 2; val w = width.toFloat()
        p.style = Paint.Style.FILL; p.color = mix(K.RAISED, K.MAIN, pos); cv.drawRoundRect(0f, y, w, y + h, h / 2, h / 2, p)
        if (pos < 1) { p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(1.5).toFloat(); p.color = fade(K.DIM, 1 - pos); val i = p.strokeWidth / 2; cv.drawRoundRect(i, y + i, w - i, y + h - i, h / 2, h / 2, p); p.style = Paint.Style.FILL }
        val f = if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 - pos else pos; p.color = mix(K.SOFT, K.ON, pos); cv.drawCircle(h / 2 + f * (w - h), height / 2f, context.dp(9).toFloat(), p)
    }
    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); i.className = Switch::class.java.name; i.isCheckable = true; @Suppress("DEPRECATION") i.setChecked(on) }
}

class Field(ctx: Context, label: String, value: String = "", secret: Boolean = false, number: Boolean = false, hint: String = "", ltr: Boolean = false) : LinearLayout(ctx) {
    val edit = EditText(ctx); private val err = ctx.text("", 13, K.TEXT, 500).apply { visibility = View.GONE }
    var onChange: (() -> Unit)? = null; var onDone: (() -> Unit)? = null
    init {
        orientation = VERTICAL; if (label.isNotEmpty()) put(ctx.text(label, 13, K.SOFT, 500).apply { labelFor = View.generateViewId().also { edit.id = it } })
        edit.apply {
            setText(value); setTextColor(K.TEXT); setHintTextColor(K.DIM); this.hint = hint; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); background = null; pad(14, 11); isSingleLine = true; minHeight = ctx.dp(50)
            textDirection = if (secret || number || ltr) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            inputType = when { number -> InputType.TYPE_CLASS_NUMBER; secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
            typeface = ctx.face(500); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI; setOnEditorActionListener { _, _, _ -> onDone?.invoke(); onDone != null }
            addTextChangedListener(object : TextWatcher { override fun afterTextChanged(s: Editable) { error(null); onChange?.invoke() }; override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {} })
        }
        val box = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; background = round(K.BG, ctx.dp(14).toFloat(), K.DIM, ctx.dp(1)); addView(edit, LayoutParams(0, -2, 1f)) }
        if (secret) { var shown = false; val eye = ctx.iconButton(R.drawable.ic_eye, t("اظهر كلمة السر", "Show password"), K.SOFT) {}
            eye.setOnClickListener { shown = !shown; val at = edit.selectionEnd; edit.inputType = InputType.TYPE_CLASS_TEXT or if (shown) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD; edit.typeface = ctx.face(500); edit.setSelection(at); eye.setImageResource(if (shown) R.drawable.ic_eyeoff else R.drawable.ic_eye) }; box.addView(eye) }
        put(box, top = if (label.isEmpty()) 0 else 7); put(err, top = 7)
    }
    val value get() = edit.text.toString()
    fun error(s: String?) { err.text = s ?: ""; err.visibility = if (s == null) View.GONE else View.VISIBLE }
    fun focus(stem: Boolean = false) = apply { edit.post { edit.requestFocus(); if (stem) edit.setSelection(0, com.owlfile.core.splitName(value).first.length) else edit.setSelection(value.length); context.getSystemService(InputMethodManager::class.java).showSoftInput(edit, 0) } }
}

/** The sheet that every question and form comes up on. It can be flicked down to close. */
class Sheet(val act: Activity, title: String, sub: CharSequence? = null) {
    private val dialog = Dialog(act, android.R.style.Theme_Material_NoActionBar); val body = act.col(); private val wait = ProgressBar(act).apply { indeterminateTintList = ColorStateList.valueOf(K.TEXT); visibility = View.GONE }
    var locked = false; private var closed: (() -> Unit)? = null; private val panel: FrameLayout; private val root: FrameLayout; private val shade = ColorDrawable(0xFF000000.toInt()); private var leaving = false; val head = act.text(title, 19, K.TEXT, 600)
    init {
        val top = act.row(head.grow(), wait.apply { layoutParams = LinearLayout.LayoutParams(act.dp(24), act.dp(24)) }, act.iconButton(R.drawable.ic_close, t("اقفل", "Close"), K.SOFT) { if (!locked) dismiss() })
        val grip = View(act).apply { background = round(K.DIM, act.dp(2).toFloat()); layoutParams = LinearLayout.LayoutParams(act.dp(38), act.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL } }
        val inner = act.col(top); if (sub != null) inner.put(act.text(sub, 14, K.SOFT), top = 2); inner.put(body, top = 15); inner.setPadding(act.dp(20), act.dp(4), act.dp(20), act.dp(20))
        val sc = ScrollView(act).apply { addView(inner); isVerticalScrollBarEnabled = false }
        panel = object : FrameLayout(act) {
            private var y0 = 0f; private var x0 = 0f; private var pulling = false; private var v: VelocityTracker? = null
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) { y0 = e.rawY; x0 = e.rawX; pulling = false; v = VelocityTracker.obtain() }; v?.addMovement(e)
                if (e.actionMasked == MotionEvent.ACTION_MOVE && !pulling && !locked && e.rawY - y0 > act.dp(12) && e.rawY - y0 > Math.abs(e.rawX - x0) * 1.5f && !sc.canScrollVertically(-1)) { pulling = true; y0 = e.rawY; return true }
                return false
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val m = MotionEvent.obtain(e); m.setLocation(e.rawX, e.rawY); v?.addMovement(m); m.recycle()
                when (e.actionMasked) { MotionEvent.ACTION_MOVE -> if (pulling) { translationY = maxOf(0f, e.rawY - y0); shade.alpha = (150 * (1 - translationY / height)).toInt() }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (pulling) { v?.computeCurrentVelocity(1000); if (translationY > height * .3f || (v?.yVelocity ?: 0f) > act.dp(900)) dismiss() else Ease.run(220, translationY, 0f) { translationY = it; shade.alpha = (150 * (1 - it / height)).toInt() } }; pulling = false; v?.recycle(); v = null } }
                return true
            }
        }.apply { background = GradientDrawable().apply { setColor(K.CARD); val r = act.dp(26).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }; addView(act.col().apply { put(grip, top = 9); addView(sc, LinearLayout.LayoutParams(-1, -2, 1f)) }); isClickable = true }
        root = FrameLayout(act).apply { layoutDirection = if (App.arabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR; val wide = act.resources.configuration.screenWidthDp > 640; addView(panel, FrameLayout.LayoutParams(if (wide) act.dp(560) else -1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { topMargin = act.dp(48) }); setOnClickListener { if (!locked) dismiss() }; background = shade; shade.alpha = 0 }
        root.setOnApplyWindowInsetsListener { _, i -> val s = insets(i); panel.setPadding(s.left, 0, s.right, s.bottom); i }
        dialog.window!!.apply {
            setBackgroundDrawable(ColorDrawable(0)); setLayout(-1, -1); setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE); setWindowAnimations(0); clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            edge(this, !K.dark)
            if (act.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        dialog.setContentView(root); dialog.setCancelable(true); dialog.setOnKeyListener { _, k, e -> if (k == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) { if (!locked) dismiss(); true } else k == KeyEvent.KEYCODE_BACK }
        if (Build.VERSION.SDK_INT >= 33) dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(1000) { if (!locked) dismiss() }
        dialog.setOnDismissListener { closed?.invoke() }
    }
    fun put(v: View, top: Number = 14) = apply { body.put(v, top = if (body.childCount == 0) 0 else top) }
    fun show() = apply {
        if (act.isFinishing || act.isDestroyed) return@apply; dialog.show()
        panel.visibility = View.INVISIBLE; panel.post { panel.visibility = View.VISIBLE; Ease.run(290, 1f, 0f) { panel.translationY = panel.height * it; shade.alpha = (150 * (1 - it)).toInt() } }
    }
    fun dismiss() { if (leaving) return; leaving = true; val from = panel.translationY; act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0); val h = panel.height.toFloat(); if (h == 0f) { runCatching { dialog.dismiss() }; return }; Ease.run(190, from, h, Ease.both, { runCatching { dialog.dismiss() } }) { panel.translationY = it; shade.alpha = (150 * (1 - it / h)).toInt() } }
    fun busy(on: Boolean) { locked = on; wait.visibility = if (on) View.VISIBLE else View.GONE }
    fun onClose(f: () -> Unit) = apply { closed = f }
    val open get() = dialog.isShowing && !leaving
}
/** Draws under the system's own bars, which stay readable. */
fun edge(w: Window, lightBars: Boolean) {
    @Suppress("DEPRECATION")
    w.apply { addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS); statusBarColor = 0; navigationBarColor = 0 }
    if (Build.VERSION.SDK_INT >= 29) { w.isStatusBarContrastEnforced = false; w.isNavigationBarContrastEnforced = false }
    if (Build.VERSION.SDK_INT >= 30) { w.setDecorFitsSystemWindows(false); w.decorView.post { val b = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; w.insetsController?.setSystemBarsAppearance(if (lightBars) b else 0, b) } }
    else @Suppress("DEPRECATION") { w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or (if (lightBars) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0) }
}
/** What the bars, the camera hole and the keyboard cover. */
fun insets(i: WindowInsets): Rect = if (Build.VERSION.SDK_INT >= 30) { val a = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); Rect(a.left, a.top, a.right, a.bottom) } else @Suppress("DEPRECATION") { val r = Rect(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); if (Build.VERSION.SDK_INT >= 28) i.displayCutout?.let { c -> r.left = maxOf(r.left, c.safeInsetLeft); r.top = maxOf(r.top, c.safeInsetTop); r.right = maxOf(r.right, c.safeInsetRight) }; r }

fun Activity.ask(title: String, sub: CharSequence?, yes: String, no: String = t("رجوع", "Back"), res: Int = 0, f: () -> Unit): Sheet { val s = Sheet(this, title, sub); s.put(row(button(yes, true, res) { s.dismiss(); f() }.grow(), button(no, false) { s.dismiss() }.grow(), gap = 10)); return s.show() }
class Choice(val res: Int, val title: String, val sub: String? = null, val on: Boolean = false, val f: () -> Unit)
fun Activity.choose(title: String, sub: CharSequence? = null, l: List<Choice>): Sheet { val s = Sheet(this, title, sub); s.put(menu(l) { s.dismiss() }); return s.show() }
fun Context.menu(l: List<Choice>, before: () -> Unit = {}): LinearLayout = group(*l.map { c -> item(c.res, c.title, c.sub, if (c.on) icon(R.drawable.ic_check, 20) else Space(this)) { before(); c.f() }.apply { if (c.on) isSelected = true } }.toTypedArray()).apply { background = round(K.BG, dp(18).toFloat()) }
/** Rows of chips that wrap to the next line when they don't fit. */
class Wrap(ctx: Context, private val gap: Int = ctx.dp(8)) : ViewGroup(ctx) {
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws) - paddingLeft - paddingRight; var x = 0; var y = 0; var line = 0; for (i in 0 until childCount) { val c = getChildAt(i); if (c.visibility == GONE) continue; c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED); if (x > 0 && x + c.measuredWidth > w) { x = 0; y += line + gap; line = 0 }; x += c.measuredWidth + gap; line = maxOf(line, c.measuredHeight) }; setMeasuredDimension(MeasureSpec.getSize(ws), y + line + paddingTop + paddingBottom) }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { val w = r - l - paddingLeft - paddingRight; val rtl = layoutDirection == LAYOUT_DIRECTION_RTL; var x = 0; var y = paddingTop; var line = 0; for (i in 0 until childCount) { val c = getChildAt(i); if (c.visibility == GONE) continue; if (x > 0 && x + c.measuredWidth > w) { x = 0; y += line + gap; line = 0 }; val at = paddingLeft + if (rtl) w - x - c.measuredWidth else x; c.layout(at, y, at + c.measuredWidth, y + c.measuredHeight); x += c.measuredWidth + gap; line = maxOf(line, c.measuredHeight) } }
}
fun Context.toast(s: String) { onUi { Toast.makeText(App.me, s, Toast.LENGTH_LONG).show() } }

/** A row that slides sideways and stays at its beginning, on the right in Arabic, until a finger moves it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Slide(a: Context) : HorizontalScrollView(a) {
    private var moved = false
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = super.onInterceptTouchEvent(e).also { if (it) moved = true }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(c, l, t, r, b); val k = getChildAt(0) ?: return; if (!moved && layoutDirection == LAYOUT_DIRECTION_RTL) scrollTo(maxOf(0, k.width + paddingLeft + paddingRight - width), 0) }
}
