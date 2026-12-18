package com.mpedreira.nimwifi

import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import com.mpedreira.nimwifi.databinding.ActivitySurveyBinding

/**
 * The layers (dated measurements) of the open floor, under the floor selector: which one is on the plan,
 * *New layer* and *Delete*. The decisions are in [SurveyMeasurements] and [MeasurementStore]; this only draws.
 */
internal class SurveyLayerBar(
    private val activity: AppCompatActivity,
    private val binding: ActivitySurveyBinding,
    private val measurements: SurveyMeasurements,
    private val newLayer: () -> Unit,
    /** Redraws what depends on the layer in force after a deletion. */
    private val changed: () -> Unit,
    /** The layer on the plan ends here (where the next one starts; null = it is the latest): the plan draws the APs of that moment. */
    private val layerEnd: (Long?) -> Unit = {}
) {
    private var items: List<MeasurementMeta> = emptyList()
    private var activeId: String? = null

    init {
        binding.layerNewButton.setOnClickListener { newLayer() }
        binding.layerDeleteButton.setOnClickListener {
            val id = activeId ?: return@setOnClickListener
            // Deletes the layer shown: the one on the plan.
            measurements.deleteLayer(id) { refresh(); changed() }
        }
        binding.layerDropdown.setOnItemClickListener { _, _, position, _ ->
            val picked = items.getOrNull(position) ?: return@setOnItemClickListener
            if (picked.id != activeId) measurements.activate(picked.id)
            else show() // nothing to switch: put the text back
        }
    }

    /** Reads the layers again (a floor was opened, a layer was created, switched or deleted). */
    fun refresh() {
        measurements.layers { list, active ->
            items = list
            activeId = active
            show()
            val current = list.firstOrNull { it.id == active }
            if (current != null) layerEnd(ApHistoryOps.layerEnd(list.map { it.createdAt }, current.createdAt))
        }
    }

    private fun show() {
        val labels = items.map(measurements::layerLabel)
        binding.layerDropdown.setAdapter(ArrayAdapter(activity, android.R.layout.simple_list_item_1, labels))
        val current = items.firstOrNull { it.id == activeId }
        binding.layerDropdown.setText(current?.let(measurements::layerLabel).orEmpty(), false)
        binding.layerDeleteButton.isEnabled = items.size > 1
    }

    /** Disabled while something is being measured or a comparison is open. */
    fun setEnabled(enabled: Boolean) {
        binding.layerDropdownLayout.isEnabled = enabled
        binding.layerNewButton.isEnabled = enabled
        binding.layerDeleteButton.isEnabled = enabled && items.size > 1
    }
}
