package com.zihad.fileeditor.ui

import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.zihad.fileeditor.NativeEngine
import com.zihad.fileeditor.R

class VirtualEditorAdapter(
    private val onLineClick: (lineIndex: Long, currentText: String) -> Unit
) : RecyclerView.Adapter<VirtualEditorAdapter.LineVH>() {

    private var totalLines: Long = 0L
    var fontSizeSp: Float = 13.5f
    var wordWrap: Boolean = false
    var currentFileName: String = "file.txt"

    fun refreshLineCount() {
        totalLines = NativeEngine.nativeGetLineCount()
        notifyDataSetChanged()
    }

    class LineVH(view: View) : RecyclerView.ViewHolder(view) {
        val lineNumView: TextView = view.findViewById(R.id.tvLineNum)
        val codeView: TextView = view.findViewById(R.id.tvLineCode)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LineVH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_editor_line, parent, false)
        return LineVH(v)
    }

    override fun getItemCount(): Int {
        return totalLines.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    override fun onBindViewHolder(holder: LineVH, position: Int) {
        val lineIdx = position.toLong()
        holder.lineNumView.text = (lineIdx + 1).toString()
        holder.lineNumView.textSize = (fontSizeSp - 1.5f).coerceAtLeast(9.5f)
        holder.codeView.textSize = fontSizeSp

        if (wordWrap) {
            holder.codeView.maxLines = 50
            holder.codeView.ellipsize = null
        } else {
            holder.codeView.maxLines = 2
            holder.codeView.ellipsize = TextUtils.TruncateAt.END
        }

        val text = NativeEngine.getLineText(lineIdx)
        holder.codeView.text = if (text.isEmpty()) " " else SyntaxHighlighter.highlightToSpannable(text, currentFileName)
        holder.itemView.setOnClickListener { onLineClick(lineIdx, text) }
    }
}
