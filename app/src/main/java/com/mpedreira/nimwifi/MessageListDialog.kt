package com.mpedreira.nimwifi

import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * A dialog with a title, an explanatory message and a list of choices.
 *
 * `AlertDialog.Builder.setMessage` and `setItems` cannot be combined: when a message is set, Android
 * draws the message and **hides the list** (the dialog then shows only its buttons). A test
 * (`DialogMessageWithItemsTest`) keeps that pattern out of the sources; use this when a list needs text above it.
 */
internal object MessageListDialog {
    /**
     * Shows [labels] under [message] (nothing is drawn for a null or blank message). [onPick] gets the index
     * of the chosen one after the dialog is dismissed; [onCancel] runs on Cancel and on tapping outside / Back.
     */
    fun show(
        activity: AppCompatActivity,
        title: CharSequence,
        message: CharSequence?,
        labels: List<String>,
        onPick: (Int) -> Unit,
        onCancel: () -> Unit = {}
    ): AlertDialog {
        val builder = MaterialAlertDialogBuilder(activity)
        val context = builder.context
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (!message.isNullOrBlank()) column.addView(TextView(context).apply {
            text = message
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(dp(24), dp(4), dp(24), dp(12))
        })
        val list = ListView(context).apply { adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, labels) }
        column.addView(list)
        val dialog = builder
            .setTitle(title)
            .setView(column)
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            onPick(position)
        }
        dialog.show()
        return dialog
    }
}
