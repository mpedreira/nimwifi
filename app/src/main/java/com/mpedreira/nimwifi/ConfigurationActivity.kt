package com.mpedreira.nimwifi

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.setPadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.mpedreira.nimwifi.databinding.ActivityConfigurationBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Imported configuration on the device: roaming probe, network tests, HTTP scripts and the names
 * of stored credentials (values are never shown). Import a JSON, HAR or configuration ZIP, export
 * the current configuration (without credentials), edit or remove items.
 */
class ConfigurationActivity : AppCompatActivity() {
    private lateinit var binding: ActivityConfigurationBinding
    private val store by lazy { WiproberConfigStore(applicationContext) }
    private val throughputStore by lazy { ThroughputSettingsStore(applicationContext) }
    /** Of the project it was opened from (its own values over the defaults), or the defaults themselves. */
    private val guideStore by lazy { SurveyGuideSettingsStore(applicationContext, intent.getStringExtra(EXTRA_PROJECT_ID)) }
    private val importer by lazy { ConfigurationImport(this) { render() } }

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importer.import(uri)
    }
    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) export(uri, shareable = false)
    }
    private val exportShareable = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) export(uri, shareable = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConfigurationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.configurationRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.configurationToolbar.setNavigationOnClickListener { finish() }
        render()
    }

    /** Mejora 16: every read and write of the profile runs off the main thread. */
    private fun render() {
        lifecycleScope.launch {
            val (imported, credentials, status) = withContext(Dispatchers.IO) {
                Triple(store.load(), store.credentialNames(), store.status())
            }
            show(imported, credentials, status)
        }
    }

    /** Runs a change of the profile off the main thread, shows its real error and redraws. */
    private fun mutate(change: () -> Unit) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(change) }
            result.onFailure { error ->
                Toast.makeText(this@ConfigurationActivity,
                    getString(R.string.config_change_failed, (error as? ConfigException)?.message ?: error.message ?: error.javaClass.simpleName),
                    Toast.LENGTH_LONG).show()
            }
            render()
        }
    }

    private fun show(imported: WiproberConfigStore.Imported, credentials: Set<String>, status: WiproberConfigStore.Status) {
        val content = binding.configurationContent
        content.removeAllViews()

        measurementSection(content)
        optimizationSection(content)
        rogueSection(content)
        performanceSection(content)

        content.addView(note(getString(R.string.config_screen_hint)))
        if (status.state == WiproberConfigStore.Status.CORRUPT) {
            content.addView(note(getString(R.string.config_corrupt, status.error.orEmpty())))
        }
        content.addView(buttons(
            getString(R.string.config_import) to { openFile.launch(arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")) },
            getString(R.string.config_export) to { exportFile.launch("wiprober-config.json") },
            getString(R.string.config_export_shareable) to { exportShareable.launch("nimwifi-config-summary.json") },
            getString(R.string.config_remove) to ::confirmRemoveAll
        ))

        // Roaming probe
        content.addView(header(getString(R.string.config_roaming)))
        val roaming = imported.roamingSettings
        content.addView(switchRow(getString(R.string.config_roaming_enabled), roaming.enabled) { on ->
            mutate { store.update { it.copy(roaming = it.roamingSettings.copy(enabled = on)) } }
        })
        content.addView(row(
            if (roaming.host.isEmpty()) getString(R.string.config_roaming_no_target)
            else if (roaming.isIcmp) getString(R.string.config_roaming_target_icmp, roaming.host, roaming.intervalMillis)
            else getString(R.string.config_roaming_target, roaming.host, roaming.port, roaming.intervalMillis),
            getString(R.string.config_edit) to ::editRoaming
        ))

        // Network tests
        content.addView(header(getString(R.string.config_tests_header, imported.tests.orEmpty().size)))
        imported.tests.orEmpty().forEach { test ->
            val target = test.url ?: listOfNotNull(test.host, test.port?.toString()).joinToString(":")
            content.addView(switchRow("${test.displayAlias} · ${test.type} · $target", test.enabled) { on ->
                mutate { store.update { it.copy(tests = it.tests.orEmpty().map { t -> if (t.name == test.name) t.copy(enabled = on) else t }) } }
            })
            content.addView(row(null,
                getString(R.string.config_edit) to { editTest(test) },
                getString(R.string.config_delete) to { confirmDelete(test.displayAlias) { mutate { store.update { it.copy(tests = it.tests.orEmpty().filterNot { t -> t.name == test.name }) } } } }
            ))
        }
        content.addView(buttons(getString(R.string.config_add_test) to { editTest(null) }))

        // Scripts
        content.addView(header(getString(R.string.config_scripts_header, imported.scripts.orEmpty().size)))
        imported.scripts.orEmpty().forEach { script ->
            val writes = script.steps.count { it.isWrite }
            content.addView(switchRow(
                getString(R.string.config_script_line, script.displayAlias, script.steps.size, writes), script.enabled
            ) { on ->
                mutate { store.update { it.copy(scripts = it.scripts.orEmpty().map { s -> if (s.name == script.name) s.copy(enabled = on) else s }) } }
            })
            content.addView(row(null,
                getString(R.string.config_view_steps) to { showSteps(script) },
                getString(R.string.config_delete) to { confirmDelete(script.displayAlias) { mutate { store.update { it.copy(scripts = it.scripts.orEmpty().filterNot { s -> s.name == script.name }) } } } }
            ))
        }
        if (imported.scripts.isNullOrEmpty()) content.addView(note(getString(R.string.config_scripts_empty)))

        // Credentials: names only
        val needed = imported.scripts.orEmpty().flatMap { it.credentialReferences() }.toSortedSet()
        content.addView(header(getString(R.string.config_credentials_header, credentials.size)))
        content.addView(note(getString(R.string.config_credentials_hint)))
        (credentials + needed).toSortedSet().forEach { name ->
            val state = getString(if (name in credentials) R.string.config_credential_set else R.string.config_credential_missing)
            content.addView(row("$name · $state",
                getString(R.string.config_set_value) to { editCredential(name) },
                *(if (name in credentials) arrayOf(getString(R.string.config_delete) to { confirmDelete(name) { mutate { store.removeCredential(name) } } }) else emptyArray())
            ))
        }
        content.addView(buttons(getString(R.string.config_add_credential) to { editCredential(null) }))
    }

    // --- Measurement settings and performance tests --------------------------------------------------

    /** The options for measuring: the project's own when opened from a project, else the defaults of every project. */
    private fun measurementSection(content: LinearLayout) {
        val projectScoped = guideStore.projectId != null
        val guide = guideStore.load()
        content.addView(header(getString(R.string.config_measurement_header)))
        content.addView(note(getString(if (projectScoped) R.string.config_measurement_project_hint else R.string.config_measurement_defaults_hint)))
        content.addView(switchRow(getString(R.string.guide_ask_before_start), guideStore.askBeforeStarting()) { guideStore.setAskBeforeStarting(it) })
        content.addView(switchRow(getString(R.string.guide_enabled), guide.enabled) { guideStore.save(guideStore.load().copy(enabled = it)) })
        content.addView(switchRow(getString(R.string.guide_suggest), guide.suggestPoint) { guideStore.save(guideStore.load().copy(suggestPoint = it)) })
        content.addView(switchRow(getString(R.string.action_points_by_verdict), guideStore.pointsByVerdict()) { guideStore.setPointsByVerdict(it) })
        content.addView(switchRow(getString(R.string.action_record_gps), guideStore.recordGps()) { on ->
            if (!on) return@switchRow guideStore.setRecordGps(false)
            // Turning the position on is always an explicit choice, after being told what it does.
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.record_gps_title)
                .setMessage(R.string.record_gps_message)
                .setPositiveButton(R.string.record_gps_turn_on) { _, _ -> guideStore.setRecordGps(true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> render() }
                .setOnCancelListener { render() }
                .show()
        })
        content.addView(switchRow(getString(R.string.config_measure_performance), guideStore.measureWithPerformance()) { guideStore.setMeasureWithPerformance(it) })
        content.addView(row(getString(R.string.config_guide_spacing, meters(guide.spacingMeters)), getString(R.string.config_edit) to { editMeters(R.string.guide_spacing_label, guide.spacingMeters) { guideStore.save(guideStore.load().copy(spacingMeters = it)) } }))
        content.addView(row(getString(R.string.config_guide_radius, meters(guide.coverageRadiusMeters)), getString(R.string.config_edit) to { editMeters(R.string.guide_radius_label, guide.coverageRadiusMeters) { guideStore.save(guideStore.load().copy(coverageRadiusMeters = it)) } }))
        content.addView(row(getString(R.string.config_guide_ssid, guide.ssidFilter.ifBlank { getString(R.string.config_guide_ssid_any) }), getString(R.string.config_edit) to { editGuideSsid(guide.ssidFilter) }))
        content.addView(row(getString(R.string.config_guide_profile, getString(profileName(guide.profile)), guide.signal.primaryDbm, guide.signal.secondaryDbm), getString(R.string.config_edit) to { editProfile(guide) }))
    }

    /** Wi-Fi optimization: what to prioritise (the three profiles), how the APs connect, and the backhaul limits. */
    private fun optimizationSection(content: LinearLayout) {
        val opt = guideStore.optimization()
        content.addView(header(getString(R.string.config_optimization_header)))
        content.addView(note(getString(R.string.config_optimization_hint)))
        // Profile: three choices, the description of the one in force and its weights drawn.
        content.addView(row(getString(R.string.config_opt_profile, getString(OptimizationText.profileName(opt.profile.id))),
            getString(R.string.config_edit) to { choose(getString(R.string.config_opt_profile_label), OptimizationProfile.entries.map { getString(OptimizationText.profileName(it.id)) }, opt.profile.ordinal) { guideStore.saveOptimization(opt.copy(profile = OptimizationProfile.entries[it])); render() } }))
        content.addView(note(getString(OptimizationText.profileDescription(opt.profile))))
        content.addView(BandWeightsBar(this, opt.profile.weights).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) } })
        content.addView(note(getString(R.string.config_opt_profile_note)))
        // Connection of the extra APs.
        content.addView(row(getString(R.string.config_opt_connection, getString(OptimizationText.connectionName(opt.connection))),
            getString(R.string.config_edit) to { choose(getString(R.string.config_opt_connection_label), ConnectionMode.entries.map { getString(OptimizationText.connectionName(it)) }, opt.connection.ordinal) { guideStore.saveOptimization(opt.copy(connection = ConnectionMode.entries[it])); render() } }))
        if (opt.connection == ConnectionMode.MIXED) content.addView(note(getString(R.string.config_opt_mixed_hint)))
        if (opt.connection == ConnectionMode.WIRED) content.addView(note(getString(R.string.opt_backhaul_wired)))
        if (opt.connection == ConnectionMode.UNKNOWN) content.addView(note(getString(R.string.opt_backhaul_unknown)))
        // Advanced: only when a wireless link is involved.
        if (opt.connection != ConnectionMode.WIRED) {
            val band = if (opt.backhaulBand.isEmpty()) getString(R.string.config_opt_backhaul_auto) else WifiBands.label(opt.backhaulBand)
            content.addView(row(getString(R.string.config_opt_backhaul_band, band),
                getString(R.string.config_edit) to {
                    val options = listOf("") + WifiBands.ORDER
                    choose(getString(R.string.config_opt_backhaul_band_label), options.map { if (it.isEmpty()) getString(R.string.config_opt_backhaul_auto) else WifiBands.label(it) }, options.indexOf(opt.backhaulBand).coerceAtLeast(0)) {
                        guideStore.saveOptimization(opt.copy(backhaulBand = options[it])); render()
                    }
                }))
            content.addView(note(getString(R.string.config_opt_backhaul_band_hint)))
            content.addView(row(getString(R.string.config_opt_backhaul_min, opt.backhaulMinDbm), getString(R.string.config_edit) to { editBackhaulMin(opt) }))
        }
    }

    private fun choose(title: String, labels: List<String>, checked: Int, picked: (Int) -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which -> dialog.dismiss(); picked(which) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun editBackhaulMin(opt: WifiOptimization) {
        val form = Form()
        val field = form.text(getString(R.string.config_opt_backhaul_min_label), opt.backhaulMinDbm.toString())
        form.show(getString(R.string.config_opt_backhaul_min_label)) {
            val dbm = field.value().toIntOrNull()?.let { if (it > 0) -it else it }
            if (dbm == null || dbm !in WifiOptimization.MIN_BACKHAUL_DBM..WifiOptimization.MAX_BACKHAUL_DBM) {
                throw ConfigException(getString(R.string.guide_custom_invalid, WifiOptimization.MIN_BACKHAUL_DBM, WifiOptimization.MAX_BACKHAUL_DBM))
            }
            guideStore.saveOptimization(opt.copy(backhaulMinDbm = dbm))
        }
    }

    /** Foreign (rogue) APs: show them, how weak a signal still counts, and whether radios with your network's name are told apart. */
    private fun rogueSection(content: LinearLayout) {
        content.addView(header(getString(R.string.config_rogue_header)))
        content.addView(note(getString(R.string.config_rogue_hint)))
        content.addView(switchRow(getString(R.string.config_rogue_show), guideStore.rogueEnabled()) { guideStore.setRogueEnabled(it) })
        content.addView(row(getString(R.string.config_rogue_min, guideStore.rogueMinDbm()), getString(R.string.config_edit) to { editRogueMin() }))
        content.addView(switchRow(getString(R.string.config_rogue_own), guideStore.rogueFlagOwnNetwork()) { guideStore.setRogueFlagOwnNetwork(it) })
    }

    private fun editRogueMin() {
        val form = Form()
        val field = form.text(getString(R.string.config_rogue_min_label), guideStore.rogueMinDbm().toString())
        form.show(getString(R.string.config_rogue_min_label)) {
            val dbm = field.value().toIntOrNull()?.let { if (it > 0) -it else it }
            if (dbm == null || dbm !in RogueAps.MIN_ALLOWED_DBM..RogueAps.MAX_ALLOWED_DBM) {
                throw ConfigException(getString(R.string.guide_custom_invalid, RogueAps.MIN_ALLOWED_DBM, RogueAps.MAX_ALLOWED_DBM))
            }
            guideStore.setRogueMinDbm(dbm)
        }
    }

    /** iPerf3 and Internet tests on or off from here; their servers are edited in the usual dialog. */
    private fun performanceSection(content: LinearLayout) {
        val t = throughputStore.load()
        content.addView(header(getString(R.string.config_performance_header)))
        content.addView(note(getString(R.string.config_performance_hint)))
        content.addView(switchRow(getString(R.string.config_iperf_enabled), t.iperfEnabled) { on ->
            throughputStore.save(throughputStore.load().copy(iperfEnabled = on))
            // Without a server there is nothing to run: ask for it right away.
            if (on && throughputStore.load().iperfHost.isBlank()) ThroughputSettingsDialog.show(this, throughputStore) { render() }
        })
        content.addView(row(
            if (t.iperfHost.isBlank()) getString(R.string.config_iperf_no_server) else getString(R.string.config_iperf_server, t.iperfHost, t.iperfPort),
            getString(R.string.config_edit) to { ThroughputSettingsDialog.show(this, throughputStore) { render() } }
        ))
        content.addView(switchRow(getString(R.string.config_internet_enabled), t.internetEnabled) { throughputStore.save(throughputStore.load().copy(internetEnabled = it)) })
        // Where the Internet test goes: the LibreSpeed servers (a city and an operator), or your own URLs.
        val server = t.internetServer?.label ?: getString(R.string.config_internet_custom)
        content.addView(row(getString(R.string.config_internet_server, server), getString(R.string.config_internet_choose) to { ThroughputSettingsDialog.show(this, throughputStore) { render() } }))
    }

    private fun meters(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", value)

    private fun profileName(id: String) = when (id) {
        SignalProfile.PDA.id -> R.string.profile_pda
        SignalProfile.VOICE.id -> R.string.profile_voice
        SignalProfile.DATA.id -> R.string.profile_data
        else -> R.string.profile_custom
    }

    private fun editMeters(label: Int, current: Double, save: (Double) -> Unit) {
        val form = Form()
        val field = form.text(getString(label), meters(current)).also { it.field.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        form.show(getString(label)) {
            save(field.value().replace(',', '.').toDoubleOrNull() ?: throw ConfigException(getString(R.string.config_number_invalid)))
        }
    }

    private fun editGuideSsid(current: String) {
        val form = Form()
        val field = form.text(getString(R.string.config_guide_ssid_label), current)
        form.show(getString(R.string.config_guide_ssid_label)) { guideStore.save(guideStore.load().copy(ssidFilter = field.value())) }
    }

    private fun editProfile(current: SurveyGuideSettings) {
        val options = listOf(SignalProfile.PDA.id, SignalProfile.VOICE.id, SignalProfile.DATA.id, SignalProfile.CUSTOM_ID)
        val labels = options.map { id -> getString(profileName(id)) }
        val form = Form()
        val profile = form.choice(getString(R.string.config_guide_profile_label), labels, getString(profileName(current.profile)))
        val primary = form.number(getString(R.string.guide_custom_primary), (current.customPrimaryDbm ?: current.signal.primaryDbm).toString())
        val secondary = form.number(getString(R.string.guide_custom_secondary), (current.customSecondaryDbm ?: current.signal.secondaryDbm).toString())
        form.show(getString(R.string.config_guide_profile_label)) {
            val id = options[profile.selectedItemPosition]
            fun dbm(f: Form.Field) = f.value().toIntOrNull()?.let { if (it > 0) -it else it }?.takeIf { it in SignalThresholds.MIN_DBM..SignalThresholds.MAX_DBM }
            val p = dbm(primary)
            val s = dbm(secondary)
            if (id == SignalProfile.CUSTOM_ID && (p == null || s == null)) {
                throw ConfigException(getString(R.string.guide_custom_invalid, SignalThresholds.MIN_DBM, SignalThresholds.MAX_DBM))
            }
            guideStore.save(guideStore.load().copy(profile = id, customPrimaryDbm = p.takeIf { s != null } ?: current.customPrimaryDbm, customSecondaryDbm = s.takeIf { p != null } ?: current.customSecondaryDbm))
        }
    }

    private fun editRoaming() {
        lifecycleScope.launch {
            val current = withContext(Dispatchers.IO) { store.load().roamingSettings }
            editRoaming(current)
        }
    }

    private fun editRoaming(current: RoamingSettings) {
        val form = Form()
        val host = form.text(getString(R.string.config_field_host), current.host)
        val port = form.number(getString(R.string.config_field_port), current.port.toString())
        val interval = form.number(getString(R.string.config_field_interval), current.intervalMillis.toString())
        val method = form.choice(getString(R.string.config_field_roaming_method), listOf(RoamingSettings.METHOD_TCP, RoamingSettings.METHOD_ICMP), current.method)
        form.show(getString(R.string.config_roaming)) {
            val settings = current.copy(
                host = host.value(),
                port = port.value().toIntOrNull() ?: current.port,
                intervalMillis = interval.value().toIntOrNull() ?: current.intervalMillis,
                method = method.selectedItem as String
            ).sanitized()
            mutate { store.update { it.copy(roaming = settings) } }
        }
    }

    private fun editTest(existing: NetworkTest?) {
        val form = Form()
        val name = form.text(getString(R.string.config_field_name), existing?.name.orEmpty(), enabled = existing == null)
        val alias = form.text(getString(R.string.config_field_alias), existing?.alias.orEmpty())
        val type = form.choice(getString(R.string.config_field_type), NetworkTest.TYPES.sorted(), existing?.type ?: NetworkTest.TCP)
        val host = form.text(getString(R.string.config_field_host_hint), existing?.host.orEmpty())
        val port = form.number(getString(R.string.config_field_port), existing?.port?.toString().orEmpty())
        val url = form.text(getString(R.string.config_field_url), existing?.url.orEmpty())
        val count = form.number(getString(R.string.config_field_count), existing?.count?.toString().orEmpty())
        form.show(getString(if (existing == null) R.string.config_add_test else R.string.config_edit)) {
            val json = com.google.gson.JsonObject().apply {
                addProperty("format", WiproberConfigParser.FORMAT)
                addProperty("version", WiproberConfigParser.VERSION)
                add("tests", com.google.gson.JsonArray().apply {
                    add(com.google.gson.JsonObject().apply {
                        addProperty("name", name.value())
                        addProperty("alias", alias.value().ifEmpty { null })
                        addProperty("type", type.selectedItem as String)
                        addProperty("host", host.value().ifEmpty { null })
                        port.value().toIntOrNull()?.let { addProperty("port", it) }
                        addProperty("url", url.value().ifEmpty { null })
                        count.value().toIntOrNull()?.let { addProperty("count", it) }
                        addProperty("enabled", existing?.enabled ?: true)
                    })
                })
            }
            // Same validation as an imported file.
            val test = WiproberConfigParser.parse(json.toString(), "test").tests!!.single()
            mutate { store.update { imported ->
                val others = imported.tests.orEmpty().filterNot { it.name == test.name }
                if (existing == null && others.size != imported.tests.orEmpty().size) throw ConfigException("Test names must be unique")
                if (others.size + 1 > WiproberConfigParser.MAX_TESTS) throw ConfigException("At most ${WiproberConfigParser.MAX_TESTS} tests")
                imported.copy(tests = imported.tests.orEmpty().map { if (it.name == test.name) test else it }.let { list ->
                    if (list.any { it.name == test.name }) list else list + test
                })
            } }
        }
    }

    private fun showSteps(script: HttpScript) {
        val text = script.steps.mapIndexed { i, step ->
            "${i + 1}. ${step.name}\n   ${step.method} ${step.url.substringBefore('?')}" +
                (if (step.isWrite) "  ⚠ ${getString(R.string.config_write)}" else "")
        }.joinToString("\n")
        MaterialAlertDialogBuilder(this).setTitle(script.displayAlias).setMessage(text).setPositiveButton(R.string.action_ok, null).show()
    }

    private fun editCredential(existing: String?) {
        val form = Form()
        val name = form.text(getString(R.string.config_field_name), existing.orEmpty(), enabled = existing == null)
        val value = form.text(getString(R.string.config_field_value), "", secret = true)
        form.show(existing ?: getString(R.string.config_add_credential)) {
            val credentialName = name.value()
            val credentialValue = value.field.text?.toString().orEmpty()
            mutate { store.setCredential(credentialName, credentialValue) }
        }
    }

    private fun confirmDelete(what: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.config_delete_confirm, what))
            .setPositiveButton(R.string.config_delete) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmRemoveAll() {
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.config_remove_confirm)
            .setPositiveButton(R.string.config_remove) { _, _ ->
                mutate { store.clear() }
                Toast.makeText(this, R.string.config_removed, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun export(uri: android.net.Uri, shareable: Boolean) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = if (shareable) ConfigExport.toShareable(store.load(), throughputStore.load(), guideStore.load())
                    else ConfigExport.toJson(store.load(), throughputStore.load(), guideStore.load(), store.credentialNames())
                    requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "Cannot open the destination" }.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    }
                }
            }
            Toast.makeText(
                this@ConfigurationActivity,
                if (result.isSuccess) getString(R.string.config_exported) else getString(R.string.config_export_failed, result.exceptionOrNull()?.message.orEmpty()),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // --- small view builders -----------------------------------------------------------------

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun header(text: String) = TextView(this).apply {
        this.text = text
        setTextAppearance(R.style.TextAppearance_NimWifi_TitleMedium)
        setPadding(0, dp(20), 0, dp(4))
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        setTextAppearance(R.style.TextAppearance_NimWifi_BodySmall)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun switchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        this.text = text
        isChecked = checked
        minHeight = dp(48)
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    private fun row(text: String?, vararg actions: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        if (text != null) addView(TextView(context).apply { this.text = text }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        else addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        actions.forEach { (label, action) -> addView(textButton(label, action)) }
    }

    private fun buttons(vararg actions: Pair<String, () -> Unit>) = com.google.android.material.chip.ChipGroup(this).apply {
        actions.forEach { (label, action) -> addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = label
            setOnClickListener { action() }
        }) }
    }

    private fun textButton(label: String, action: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = label
            setOnClickListener { action() }
        }

    /** A dialog with labelled fields; [onSave] errors are shown and the item is not saved. */
    private inner class Form {
        inner class Field(val field: TextInputEditText) {
            fun value() = field.text?.toString()?.trim().orEmpty()
        }

        private val layout = LinearLayout(this@ConfigurationActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20)) }

        fun text(hint: String, value: String, enabled: Boolean = true, secret: Boolean = false): Field {
            val input = TextInputEditText(this@ConfigurationActivity).apply {
                setText(value)
                isEnabled = enabled
                inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
                isSingleLine = true
            }
            layout.addView(TextInputLayout(this@ConfigurationActivity).apply {
                this.hint = hint
                if (secret) endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
                addView(input)
            })
            return Field(input)
        }

        fun number(hint: String, value: String): Field = text(hint, value).also { it.field.inputType = InputType.TYPE_CLASS_NUMBER }

        fun choice(label: String, options: List<String>, selected: String): Spinner {
            layout.addView(TextView(this@ConfigurationActivity).apply { text = label; setPadding(0, dp(8), 0, 0) })
            return Spinner(this@ConfigurationActivity).apply {
                adapter = ArrayAdapter(this@ConfigurationActivity, android.R.layout.simple_spinner_dropdown_item, options)
                setSelection(options.indexOf(selected).coerceAtLeast(0))
                minimumHeight = dp(48)
                layout.addView(this)
            }
        }

        fun show(title: String, onSave: () -> Unit) {
            val dialog = MaterialAlertDialogBuilder(this@ConfigurationActivity)
                .setTitle(title)
                .setView(android.widget.ScrollView(this@ConfigurationActivity).apply { addView(layout) })
                .setPositiveButton(R.string.action_ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                runCatching(onSave)
                    .onSuccess { dialog.dismiss(); render() }
                    .onFailure { error ->
                        Toast.makeText(this@ConfigurationActivity, (error as? ConfigException)?.message ?: error.message ?: "", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    companion object {
        /** The project whose own options are edited; without it the screen edits the defaults of every project. */
        const val EXTRA_PROJECT_ID = "project_id"
    }
}
