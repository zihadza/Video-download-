package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import com.zihad.fileeditor.NativeEngine
import java.io.File

object ProToolsDialogs {

    fun showHexViewer(context: Context, filePath: String) {
        var offset = 0L
        val pageSize = 768L

        val tvHex = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(Color.parseColor("#A5D6FF"))
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(20, 20, 20, 20)
        }

        val hScroll = HorizontalScrollView(context).apply { addView(tvHex) }
        val vScroll = ScrollView(context).apply { addView(hScroll) }

        val dialog = AlertDialog.Builder(context)
            .setTitle("Hex View: ${File(filePath).name}")
            .setView(vScroll)
            .setPositiveButton("Next >", null)
            .setNeutralButton("< Prev", null)
            .setNegativeButton("Close", null)
            .create()

        fun loadPage() {
            dialog.setTitle("Hex (0x${offset.toString(16).uppercase()}) - ${File(filePath).name}")
            tvHex.text = NativeEngine.readHexText(filePath, offset, 48)
        }

        dialog.setOnShowListener {
            loadPage()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                offset += pageSize
                loadPage()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                offset = (offset - pageSize).coerceAtLeast(0L)
                loadPage()
            }
        }
        dialog.show()
    }
}
