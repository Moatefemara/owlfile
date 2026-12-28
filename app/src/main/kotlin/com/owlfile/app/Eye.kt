package com.owlfile.app

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View

/** The mark, alive: the brow blinks, the steel turns, and the pupil follows the finger. */
class Eye(ctx: Context) : View(ctx) {
    private val W = 417.03f; private val H = 402f; private val CX = 208.5f; private val CY = 201f
    private fun layer(r: Int) = BitmapFactory.decodeResource(resources, r, BitmapFactory.Options().apply { inScaled = false })
    private val back = layer(R.drawable.eye_back); private val steel = layer(R.drawable.eye_steel); private val rim = layer(R.drawable.eye_rim); private val pupil = layer(R.drawable.eye_pupil); private val pocket = layer(R.drawable.eye_pocket); private val brow = layer(R.drawable.eye_brow)
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val r = RectF(0f, 0f, W, H); private val under = Path()
    /** 0 is wide open, 1 is shut. */
    var lid = 0f; set(v) { field = v; invalidate() }
    var turn = 0f; set(v) { field = v; invalidate() }
    private var lx = 0f; private var ly = 0f; private var tx = 0f; private var ty = 0f
    var lively = true; var follows = true
    private var on = false; private var opened = 0f
    init { layoutDirection = LAYOUT_DIRECTION_LTR; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) { val a = MeasureSpec.getSize(w); val b = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) (a * H / W).toInt() else MeasureSpec.getSize(h); val k = minOf(a / W, b / H); setMeasuredDimension((W * k).toInt(), (H * k).toInt()) }
    fun look(x: Float, y: Float) { tx = x.coerceIn(-1f, 1f); ty = y.coerceIn(-1f, 1f); step() }
    fun lookAt(rawX: Float, rawY: Float) { val l = IntArray(2); getLocationOnScreen(l); val dx = rawX - l[0] - width / 2f; val dy = rawY - l[1] - height / 2f; val d = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f); val k = minOf(1f, d / context.dp(160)); look(dx / d * k, dy / d * k) }
    private val step = Runnable { step() }
    private fun step() { removeCallbacks(step); if (Ease.still) { lx = tx; ly = ty; invalidate(); return }; lx += (tx - lx) * .22f; ly += (ty - ly) * .22f; invalidate(); if (Math.abs(tx - lx) + Math.abs(ty - ly) > .01f) postOnAnimation(step) }
    fun blink(end: () -> Unit = {}) { if (Ease.still) { end(); return }; Ease.run(95, lid, 1f, Ease.both, { Ease.run(190, 1f, 0f, Ease.out, end) { lid = it } }) { lid = it } }
    /** Opens from shut, with the steel turning into place. */
    fun wake(ms: Long = 720, end: () -> Unit = {}) { Ease.run(ms, 0f, 1f, Ease.out, end) { lid = 1 - it; turn = (1 - it) * -100f } }
    fun spin() { Ease.run(900, 0f, 360f / 20 * 5, Ease.both, { turn = 0f }) { turn = it } }
    private val idle = object : Runnable { override fun run() { if (!on) return; val k = (Math.random() * 10).toInt(); when { k < 5 -> blink(); k < 8 && follows -> { look((Math.random() * 1.6 - .8).toFloat(), (Math.random() * 1.0 - .4).toFloat()); postDelayed({ if (on) look(0f, 0f) }, 1300) }; else -> spin() }; postDelayed(this, 3200 + (Math.random() * 4200).toLong()) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); on = true; if (lively && !Ease.still) postDelayed(idle, 2600) }
    override fun onDetachedFromWindow() { on = false; removeCallbacks(idle); super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); removeCallbacks(idle); if (v == VISIBLE && on && lively && !Ease.still) postDelayed(idle, 2600) }
    override fun onTouchEvent(e: MotionEvent): Boolean { if (follows) when (e.actionMasked) { MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> lookAt(e.rawX, e.rawY); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> postDelayed({ look(0f, 0f) }, 500) }; return super.onTouchEvent(e) }

    override fun onDraw(c: Canvas) {
        val k = width / W; c.save(); c.scale(k, k)
        // The brow comes down along its own slope until it rests on the pocket.
        val d = lid * 206f; val yl = 74.5f + d; val yr = 136f + d
        under.rewind(); under.moveTo(0f, 58f + d); under.lineTo(W, 120f + d); under.lineTo(W, H); under.lineTo(0f, H); under.close()
        c.save(); c.clipPath(under); c.drawBitmap(back, null, r, p)
        c.save(); c.rotate(turn, CX, CY); c.drawBitmap(steel, null, r, p); c.restore(); c.drawBitmap(rim, null, r, p)
        c.save(); c.translate(lx * 30f, ly * 24f); c.drawBitmap(pupil, null, r, p); c.restore(); c.restore()
        c.save(); c.translate(0f, d); c.drawBitmap(brow, null, r, p); c.restore(); c.drawBitmap(pocket, null, r, p); c.restore()
    }
}
