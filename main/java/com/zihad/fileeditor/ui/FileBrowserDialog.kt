package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.zihad.fileeditor.R
import java.io.File

object FileBrowserDialog {

    fun show(
        context: Context,
        startDir: File = Environment.getExternalStorageDirectory(),
        onFileSelected: (File) -> Unit
    ) {
        var currentDir = if (startDir.exists() && startDir.isDirectory) startDir else File("/sdcard")
        val listView = ListView(context)
        val dialog = AlertDialog.Builder(context)
            .setTitle(currentDir.absolutePath)
            .setView(listView)
            .setNegativeButton("Close", null)
            .create()

        fun refresh() {
            dialog.setTitle(currentDir.absolutePath)
            val entries = mutableListOf<File>()
            val isParentRow = mutableListOf<Boolean>()

            currentDir.parentFile?.let { parent ->
                entries.add(parent)
                isParentRow.add(true)
            }

            val children = currentDir.listFiles()?.sortedWith(
                compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }
            ) ?: emptyList()

            for (f in children) {
                entries.add(f)
                isParentRow.add(false)
            }

            listView.adapter = object : BaseAdapter() {
                override fun getCount(): Int = entries.size
                override fun getItem(pos: Int): Any = entries[pos]
                override fun getItemId(pos: Int): Long = pos.toLong()

                override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
                    val v = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                    val iv = v.findViewById<ImageView>(R.id.ivTreeIcon)
                    val tvName = v.findViewById<TextView>(R.id.tvNodeName)
                    val tvMeta = v.findViewById<TextView>(R.id.tvNodeMeta)

                    val f = entries[pos]
                    if (isParentRow[pos]) {
                        iv.setImageResource(R.drawable.ic_tree_folder_open)
                        tvName.text = ".. (Back)"
                        tvName.setTextColor(Color.parseColor("#8B949E"))
                        tvMeta.text = "Parent folder"
                    } else if (f.isDirectory) {
                        iv.setImageResource(R.drawable.ic_tree_folder_closed)
                        tvName.text = f.name
                        tvName.setTextColor(Color.parseColor("#E6EDF3"))
                        tvMeta.text = "Folder • ${ProjectTreeHelper.formatTime(f.lastModified())}"
                    } else {
                        iv.setImageResource(ProjectTreeHelper.iconForFile(f))
                        tvName.text = f.name
                        tvName.setTextColor(Color.parseColor("#E6EDF3"))
                        tvMeta.text = "${ProjectTreeHelper.formatSize(f.length())} • ${ProjectTreeHelper.formatTime(f.lastModified())}"
                    }
                    return v
                }
            }

            listView.setOnItemClickListener { _, _, pos, _ ->
                val target = entries[pos]
                if (target.isDirectory) {
                    currentDir = target
                    refresh()
                } else {
                    dialog.dismiss()
                    onFileSelected(target)
                }
            }
        }

        refresh()
        dialog.show()
    }
}
