package com.mpedreira.nimwifi

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.BundleCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import coil.load
import com.mpedreira.nimwifi.databinding.ActivitySelectFileBinding

/**
 * The page before the system file picker: it says what to look for (which file, in which format,
 * where) so that nobody opens the picker not knowing what is expected. Then the picker opens; the
 * chosen file is shown (name and, for images, a preview) and only "Continue" returns it, so a wrong
 * pick can be changed first. Returns the file as the result's data; cancelling returns nothing.
 */
class SelectFileActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySelectFileBinding
    private lateinit var choice: FileChoice
    private var selected: Uri? = null

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        // A new project reads its plan again while its form is open: keep the permission.
        if (choice.persistGrant) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        selected = uri
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        choice = FileChoice.of(intent.getStringExtra(EXTRA_CHOICE))
        selected = savedInstanceState?.let { BundleCompat.getParcelable(it, STATE_SELECTED, Uri::class.java) }
        binding = ActivitySelectFileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.selectFileRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.selectFileToolbar.setNavigationOnClickListener { finish() }
        binding.selectFileToolbar.setTitle(titleRes(choice))
        binding.selectFileHeading.setText(headingRes(choice))
        addTips(resources.getStringArray(tipsRes(choice)))
        binding.selectFileSecondaryButton.setOnClickListener { openPicker() }
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        selected?.let { outState.putParcelable(STATE_SELECTED, it) }
        super.onSaveInstanceState(outState)
    }

    private fun openPicker() = picker.launch(choice.mimeTypes)

    /** Before a choice: one button that opens the picker. After it: the file, "Continue" and "Choose another". */
    private fun render() {
        val uri = selected
        val primary = binding.selectFilePrimaryButton
        if (uri == null) {
            binding.selectedFileCard.visibility = View.GONE
            binding.selectFileSecondaryButton.visibility = View.GONE
            primary.setText(if (choice.isImage) R.string.select_file_choose_image else R.string.select_file_choose_file)
            primary.setOnClickListener { openPicker() }
        } else {
            binding.selectedFileCard.visibility = View.VISIBLE
            binding.selectedFileName.text = displayName(uri)
            binding.selectedFilePreview.visibility = if (choice.isImage) View.VISIBLE else View.GONE
            if (choice.isImage) binding.selectedFilePreview.load(uri)
            binding.selectFileSecondaryButton.visibility = View.VISIBLE
            binding.selectFileSecondaryButton.setText(if (choice.isImage) R.string.select_file_choose_another_image else R.string.select_file_choose_another)
            primary.setText(R.string.select_file_continue)
            primary.setOnClickListener {
                setResult(Activity.RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                finish()
            }
        }
    }

    /** One row per thing to look for: a small square marker and the text. */
    private fun addTips(tips: Array<String>) {
        val density = resources.displayMetrics.density
        tips.forEachIndexed { index, text ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { if (index > 0) topMargin = (12 * density).toInt() }
            }
            row.addView(View(this).apply {
                setBackgroundColor(getColor(R.color.nw_content))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams((6 * density).toInt(), (6 * density).toInt())
                    .apply { topMargin = (9 * density).toInt(); marginEnd = (14 * density).toInt() }
            })
            row.addView(TextView(this).apply {
                this.text = text
                setTextAppearance(R.style.TextAppearance_NimWifi_BodyLarge)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            binding.selectFileTips.addView(row)
        }
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index)?.let { return it }
            }
        }
        return uri.lastPathSegment ?: getString(R.string.default_floor_plan_name)
    }

    private fun titleRes(choice: FileChoice) = when (choice) {
        FileChoice.FLOOR_PLAN -> R.string.select_floor_plan_title
        FileChoice.ADD_FLOOR_PLAN -> R.string.select_file_title_add_floor
        FileChoice.PROJECT_FILE -> R.string.btn_open_esx
    }

    private fun headingRes(choice: FileChoice) = when (choice) {
        FileChoice.FLOOR_PLAN -> R.string.select_file_heading_floor_plan
        FileChoice.ADD_FLOOR_PLAN -> R.string.select_file_heading_add_floor
        FileChoice.PROJECT_FILE -> R.string.select_file_heading_project
    }

    private fun tipsRes(choice: FileChoice) = when (choice) {
        FileChoice.FLOOR_PLAN -> R.array.select_floor_plan_tips
        FileChoice.ADD_FLOOR_PLAN -> R.array.select_add_floor_tips
        FileChoice.PROJECT_FILE -> R.array.select_project_file_tips
    }

    companion object {
        private const val EXTRA_CHOICE = "file_choice"
        private const val STATE_SELECTED = "selected_file"

        fun intent(context: Context, choice: FileChoice): Intent =
            Intent(context, SelectFileActivity::class.java).putExtra(EXTRA_CHOICE, choice.name)
    }
}
