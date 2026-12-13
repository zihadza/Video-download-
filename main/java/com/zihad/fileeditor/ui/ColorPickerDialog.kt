package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

object ColorPickerDialog {

    fun show(context: Context, onColorPicked: (String) -> Unit) {
        var r = 88
        var g = 166
        var b = 255

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }

        val preview = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 110)
            setBackgroundColor(Color.rgb(r, g, b))
        }

        val tvHex = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
            setTextColor(Color.WHITE)
            text = String.format("#%02X%02X%02X", r, g, b)
        }

        fun updatePreview() {
            preview.setBackgroundColor(Color.rgb(r, g, b))
            tvHex.text = String.format("#%02X%02X%02X", r, g, b)
        }

        fun makeSlider(label: String, initVal: Int, onChange: (Int) -> Unit): LinearLayout {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
            }
            val tv = TextView(context).apply {
                text = "$label: $initVal"
                width = 140
                setTextColor(Color.LTGRAY)
            }
            val sb = SeekBar(context).apply {
                max = 255
                progress = initVal
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        tv.text = "$label: $p"
                        onChange(p)
                        updatePreview()
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            row.addView(tv)
            row.addView(sb)
            return row
        }

        root.addView(preview)
        root.addView(tvHex)
        root.addView(makeSlider("R", r) { r = it })
        root.addView(makeSlider("G", g) { g = it })
        root.addView(makeSlider("B", b) { b = it })

        AlertDialog.Builder(context)
            .setTitle("Visual Color Picker")
            .setView(root)
            .setPositiveButton("Insert Hex") { _, _ ->
                onColorPicked(tvHex.text.toString())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
