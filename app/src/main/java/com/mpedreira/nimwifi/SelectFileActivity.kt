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
import androidx.lifecycle.lifecycleScope
import coil.load
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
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

    /** The PNG made from a PDF or DXF (a file of the app's cache), what is shown and returned instead of [selected]; null for an image. */
    private var converted: Uri? = null
    private var convertedNote: String? = null
    private var working = false

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        // A new project reads its plan again while its form is open: keep the permission.
        if (choice.persistGrant) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        selected = uri
        converted = null
        convertedNote = null
        prepare(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        choice = FileChoice.of(intent.getStringExtra(EXTRA_CHOICE))
        selected = savedInstanceState?.let { BundleCompat.getParcelable(it, STATE_SELECTED, Uri::class.java) }
        converted = savedInstanceState?.let { BundleCompat.getParcelable(it, STATE_CONVERTED, Uri::class.java) }
        convertedNote = savedInstanceState?.getString(STATE_NOTE)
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
        converted?.let { outState.putParcelable(STATE_CONVERTED, it) }
        convertedNote?.let { outState.putString(STATE_NOTE, it) }
        super.onSaveInstanceState(outState)
    }

    private fun openPicker() = picker.launch(choice.mimeTypes)

    /**
     * A PDF or a DXF is turned into an image right when it is chosen (so the preview shows what will be used and a refusal comes before the
     * form); an image goes on as it is. A PDF with several pages asks which one. AutoCAD's .dwg is refused with how to get a file this reads.
     */
    private fun prepare(uri: Uri) {
        if (!choice.isImage) return render()
        working = true
        render()
        lifecycleScope.launch {
            try {
                val source = withContext(Dispatchers.IO) { FloorPlanImport.open(this@SelectFileActivity, uri) }
                if (FloorPlanImport.needsConversion(source)) {
                    val pages = source.pages ?: 1
                    val page = if (pages > 1) askPage(pages) else 0
                    if (page == null) { selected = null; return@launch }
                    val result = withContext(Dispatchers.Default) { FloorPlanImport.convert(this@SelectFileActivity, source, page) }
                    converted = androidx.core.content.FileProvider.getUriForFile(this@SelectFileActivity, "$packageName.provider", result.png)
                    convertedNote = describe(result, page, pages)
                }
            } catch (e: FloorPlanImportException) {
                selected = null
                showRefusal(e.reason)
            } catch (e: Exception) {
                selected = null
                showRefusal(FloorPlanImportException.Reason.EMPTY)
            } finally {
                working = false
                render()
            }
        }
    }

    private suspend fun askPage(pages: Int): Int? = suspendCancellableCoroutine { continuation ->
        val labels = Array(minOf(pages, MAX_PAGE_CHOICES)) { getString(R.string.floor_plan_page_item, it + 1) }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.floor_plan_page_title)
            .setItems(labels) { _, which -> if (continuation.isActive) continuation.resume(which) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> if (continuation.isActive) continuation.resume(null) }
            .setOnCancelListener { if (continuation.isActive) continuation.resume(null) }
            .show()
        continuation.invokeOnCancellation { dialog.dismiss() }
    }

    private fun describe(result: ConvertedFloorPlan, page: Int, pages: Int): String = when (result.format) {
        FloorPlanFormat.PDF -> if (pages > 1) getString(R.string.floor_plan_converted_pdf, page + 1, pages) else getString(R.string.floor_plan_converted_pdf_one)
        else -> listOfNotNull(
            result.dxfUnit?.let { getString(R.string.floor_plan_converted_dxf_unit, it) } ?: getString(R.string.floor_plan_converted_dxf),
            getString(R.string.floor_plan_skipped).takeIf { result.skipped.isNotEmpty() },
            getString(R.string.floor_plan_truncated).takeIf { result.truncated }
        ).joinToString(" ")
    }

    private fun showRefusal(reason: FloorPlanImportException.Reason) {
        val message = when (reason) {
            FloorPlanImportException.Reason.DWG -> R.string.floor_plan_dwg_unsupported
            FloorPlanImportException.Reason.DXF_BINARY -> R.string.floor_plan_dxf_binary
            FloorPlanImportException.Reason.PDF_UNREADABLE -> R.string.floor_plan_pdf_unreadable
            FloorPlanImportException.Reason.DXF_UNREADABLE -> R.string.floor_plan_dxf_unreadable
            FloorPlanImportException.Reason.TOO_LARGE -> R.string.floor_plan_too_large
            FloorPlanImportException.Reason.EMPTY -> R.string.floor_plan_empty
        }
        MaterialAlertDialogBuilder(this).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }

    /** Before a choice: one button that opens the picker. After it: the file, "Continue" and "Choose another". */
    private fun render() {
        val uri = selected
        val primary = binding.selectFilePrimaryButton
        if (working) {
            primary.isEnabled = false
            primary.setText(R.string.select_file_converting)
            return
        }
        primary.isEnabled = true
        if (uri == null) {
            binding.selectedFileCard.visibility = View.GONE
            binding.selectFileSecondaryButton.visibility = View.GONE
            primary.setText(if (choice.isImage) R.string.select_file_choose_image else R.string.select_file_choose_file)
            primary.setOnClickListener { openPicker() }
        } else {
            binding.selectedFileCard.visibility = View.VISIBLE
            binding.selectedFileName.text = displayName(uri) + (convertedNote?.let { "\n$it" } ?: "")
            binding.selectedFilePreview.visibility = if (choice.isImage) View.VISIBLE else View.GONE
            if (choice.isImage) binding.selectedFilePreview.load(converted ?: uri)
            binding.selectFileSecondaryButton.visibility = View.VISIBLE
            binding.selectFileSecondaryButton.setText(if (choice.isImage) R.string.select_file_choose_another_image else R.string.select_file_choose_another)
            primary.setText(R.string.select_file_continue)
            primary.setOnClickListener {
                setResult(Activity.RESULT_OK, Intent().setData(converted ?: uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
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
        private const val STATE_CONVERTED = "converted_file"
        private const val STATE_NOTE = "converted_note"
        private const val MAX_PAGE_CHOICES = 300

        fun intent(context: Context, choice: FileChoice): Intent =
            Intent(context, SelectFileActivity::class.java).putExtra(EXTRA_CHOICE, choice.name)
    }
}
