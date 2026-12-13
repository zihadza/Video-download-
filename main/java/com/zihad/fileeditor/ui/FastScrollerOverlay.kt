package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class EditorOverlayPack(
    val container: FrameLayout,
    val stickyScopeTv: TextView,
    val thumbView: View,
    val bubbleTv: TextView
)

object FastScrollerOverlay {

    fun wrapWithOverlay(targetView: View): EditorOverlayPack {
        val ctx = targetView.context
        val density = ctx.resources.displayMetrics.density
        val parent = targetView.parent as ViewGroup
        val idx = parent.indexOfChild(targetView)
        val lp = targetView.layoutParams
        val origId = targetView.id

        parent.removeView(targetView)
        val frame = FrameLayout(ctx).apply { id = origId; layoutParams = lp; visibility = targetView.visibility }
        targetView.id = View.NO_ID
        targetView.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        frame.addView(targetView)

        val stickyTv = TextView(ctx).apply {
            textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#79C0FF"))
            setBackgroundColor(Color.parseColor("#E6161B22"))
            setPadding((12 * density).toInt(), (4 * density).toInt(), (12 * density).toInt(), (4 * density).toInt())
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        val thumb = View(ctx).apply {
            background = GradientDrawable().apply { setColor(Color.parseColor("#AA58A6FF")); cornerRadius = 6f * density }
            layoutParams = FrameLayout.LayoutParams((10 * density).toInt(), (46 * density).toInt(), Gravity.END or Gravity.TOP).apply { marginEnd = (4 * density).toInt() }
            alpha = 0.45f
        }
        val bubble = TextView(ctx).apply {
            textSize = 11.5f; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E61F6FEB")); cornerRadius = 8f * density }
            setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply { marginEnd = (22 * density).toInt() }
        }
        frame.addView(stickyTv); frame.addView(thumb); frame.addView(bubble)
        parent.addView(frame, idx)
        return EditorOverlayPack(frame, stickyTv, thumb, bubble)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bindToScrollView(
        pack: EditorOverlayPack,
        sv: ScrollView,
        getWindowStartLine: () -> Long,
        getWindowLineCount: () -> Long,
        getStickyScope: (Int) -> String
    ) {
        val h = Handler(Looper.getMainLooper())
        val hideBubble = Runnable { pack.bubbleTv.animate().alpha(0f).setDuration(180L).withEndAction { pack.bubbleTv.visibility = View.GONE }.start(); pack.thumbView.alpha = 0.45f }
        var lastSticky = ""
        val scopeTask = Runnable {
            val scope = if (sv.scrollY > 40) getStickyScope(sv.scrollY) else ""
            if (scope != lastSticky) {
                lastSticky = scope
                if (scope.isNotEmpty()) { pack.stickyScopeTv.text = scope; pack.stickyScopeTv.visibility = View.VISIBLE }
                else pack.stickyScopeTv.visibility = View.GONE
            }
        }

        sv.viewTreeObserver.addOnScrollChangedListener {
            val child = sv.getChildAt(0) ?: return@addOnScrollChangedListener
            val maxScroll = (child.height - sv.height).coerceAtLeast(1)
            val ratio = (sv.scrollY.toFloat() / maxScroll).coerceIn(0f, 1f)
            val travel = (pack.container.height - pack.thumbView.height).coerceAtLeast(1)
            pack.thumbView.translationY = ratio * travel
            h.removeCallbacks(scopeTask)
            h.postDelayed(scopeTask, 120L)
        }

        pack.thumbView.setOnTouchListener { _, ev ->
            val child = sv.getChildAt(0) ?: return@setOnTouchListener false
            val maxScroll = (child.height - sv.height).coerceAtLeast(1)
            val travel = (pack.container.height - pack.thumbView.height).coerceAtLeast(1)
            when (ev.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    h.removeCallbacks(hideBubble); pack.thumbView.alpha = 1f
                    val y = (pack.thumbView.translationY + ev.y - pack.thumbView.height / 2f).coerceIn(0f, travel.toFloat())
                    val ratio = y / travel; pack.thumbView.translationY = y
                    sv.scrollTo(0, (ratio * maxScroll).toInt())
                    val ln = getWindowStartLine() + 1L + (ratio * getWindowLineCount()).toLong()
                    pack.bubbleTv.text = "Ln $ln"; pack.bubbleTv.alpha = 1f; pack.bubbleTv.visibility = View.VISIBLE; pack.bubbleTv.translationY = y
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { h.postDelayed(hideBubble, 700L); true }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bindToRecyclerView(pack: EditorOverlayPack, rv: RecyclerView) {
        val h = Handler(Looper.getMainLooper())
        val hideBubble = Runnable { pack.bubbleTv.animate().alpha(0f).setDuration(180L).withEndAction { pack.bubbleTv.visibility = View.GONE }.start(); pack.thumbView.alpha = 0.45f }

        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val total = (rv.adapter?.itemCount ?: 1).coerceAtLeast(1)
                val pos = (rv.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
                val travel = (pack.container.height - pack.thumbView.height).coerceAtLeast(1)
                pack.thumbView.translationY = (pos.toFloat() / total).coerceIn(0f, 1f) * travel
            }
        })

        pack.thumbView.setOnTouchListener { _, ev ->
            val total = (rv.adapter?.itemCount ?: 1).coerceAtLeast(1)
            val travel = (pack.container.height - pack.thumbView.height).coerceAtLeast(1)
            when (ev.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    h.removeCallbacks(hideBubble); pack.thumbView.alpha = 1f
                    val y = (pack.thumbView.translationY + ev.y - pack.thumbView.height / 2f).coerceIn(0f, travel.toFloat())
                    val ratio = y / travel; pack.thumbView.translationY = y
                    val targetLine = (ratio * (total - 1)).toInt().coerceIn(0, total - 1)
                    (rv.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(targetLine, 0)
                    pack.bubbleTv.text = "Ln ${targetLine + 1} / $total"; pack.bubbleTv.alpha = 1f; pack.bubbleTv.visibility = View.VISIBLE; pack.bubbleTv.translationY = y
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { h.postDelayed(hideBubble, 700L); true }
                else -> false
            }
        }
    }
}
