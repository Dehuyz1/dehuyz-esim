package im.angry.openeuicc.automation

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.AutoCompleteTextView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import im.angry.openeuicc.common.R
import im.angry.openeuicc.util.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The screen a macro app opens to set up one of our actions, conditions or events. What comes out is
 * a bundle that the macro app stores and later hands back to AutomationReceiver / QueryReceiver.
 */
abstract class PluginEditActivity : AppCompatActivity() {
    /** One entry of the first dropdown, along with the inputs that belong to it. */
    protected class Kind(
        val name: String,
        @param:StringRes val title: Int,
        @param:StringRes val help: Int,
        vararg val fields: String,
    )

    protected abstract val kindKey: String
    protected abstract val kindLabel: Int
    protected abstract val kinds: List<Kind>
    protected open val variables: List<String> = OUTPUT_VARIABLES
    protected open val waitsForResult = false

    companion object {
        private val OUTPUT_VARIABLES = listOf(
            "active_iccid", "active_name", "active_msisdn", "active_provider", "active_order_id",
            "active_slot", "active_has_service", "active_signal", "profile_count", "free_slots", "free_bytes", "last_error"
        )
        private const val RESULT_TIMEOUT_MILLIS = 600_000
    }

    private data class Target(val value: String, val label: String) {
        override fun toString() = label
    }

    private val inputs: Map<String, TextInputLayout> by lazy {
        mapOf(
            AutomationCommand.EXTRA_TARGET to R.id.plugin_target,
            QueryReceiver.EXTRA_VALUE to R.id.plugin_value,
            AutomationCommand.EXTRA_CODE to R.id.plugin_code,
            AutomationCommand.EXTRA_CONFIRMATION_CODE to R.id.plugin_confirmation_code,
            AutomationCommand.EXTRA_SELECTOR to R.id.plugin_selector,
            AutomationCommand.EXTRA_NICKNAME to R.id.plugin_nickname,
            AutomationCommand.EXTRA_MSISDN to R.id.plugin_msisdn,
            AutomationCommand.EXTRA_ORDER_ID to R.id.plugin_order_id,
            AutomationCommand.EXTRA_NOTES to R.id.plugin_notes,
        ).mapValues { requireViewById(it.value) }
    }
    private val kindInput by lazy { requireViewById<TextInputLayout>(R.id.plugin_kind) }

    private lateinit var kind: Kind
    private lateinit var targets: List<Target>

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_plugin_edit)
        setSupportActionBar(requireViewById(R.id.toolbar))
        supportActionBar!!.setDisplayHomeAsUpEnabled(true)
        supportActionBar!!.setHomeAsUpIndicator(R.drawable.ic_close)
        setupRootViewSystemBarInsets(
            window.decorView.rootView,
            arrayOf(this::activityToolbarInsetHandler, mainViewPaddingInsetHandler(requireViewById(R.id.plugin_scroll))),
            withIme = true
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true)

        val saved = intent.safeExtras(PluginProtocol.EXTRA_BUNDLE)
        kind = kinds.find { it.name == saved?.getString(kindKey) } ?: kinds.first()

        setupAutomationSwitch()
        setupTargets(saved?.getString(AutomationCommand.EXTRA_TARGET))
        inputs.filterKeys { it != AutomationCommand.EXTRA_TARGET }.forEach { (key, input) ->
            saved?.getString(key)?.let { input.editText!!.setText(it) }
        }

        inputs.values.forEach { input -> input.editText!!.doAfterTextChanged { input.error = null } }

        kindInput.setHint(kindLabel)
        (kindInput.editText as MaterialAutoCompleteTextView).apply {
            setSimpleItems(kinds.map { getString(it.title) }.toTypedArray())
            setOnItemClickListener { _, _, position, _ -> showKind(kinds[position]) }
        }
        requireViewById<TextView>(R.id.plugin_consent).apply {
            isVisible = callingPackage != null
            text = getString(R.string.plugin_consent, callerName())
        }
        showKind(kind)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // The dropdown restores its own text, which tells which entry was chosen
        val text = kindInput.editText!!.text.toString()
        kinds.find { getString(it.title) == text }?.let(::showKind)
    }

    private fun callerName(): CharSequence = callingPackage?.let {
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)) }.getOrDefault(it)
    } ?: ""

    private fun setupAutomationSwitch() {
        val flow = preferenceRepository.automationEnabledFlow
        requireViewById<MaterialSwitch>(R.id.plugin_automation_switch).apply {
            lifecycleScope.launch {
                isChecked = flow.first()
                setOnCheckedChangeListener { _, checked ->
                    lifecycleScope.launch { flow.updatePreference(checked) }
                }
            }
        }
    }

    private fun setupTargets(saved: String?) {
        val profiles = profileStore.snapshot.profiles
        targets = listOf(
            Target("active", getString(R.string.plugin_target_active)),
            Target("inactive", getString(R.string.plugin_target_inactive)),
            Target("newest", getString(R.string.plugin_target_newest)),
            Target("next", getString(R.string.plugin_target_next)),
            Target("prev", getString(R.string.plugin_target_prev))
        ) + profiles.mapIndexed { index, it ->
            Target(it.iccid, getString(R.string.plugin_target_profile, index + 1, it.name, it.iccid.takeLast(4)))
        } + profiles.indices.map {
            Target("#${it + 1}", getString(R.string.plugin_target_position, it + 1))
        }
        val input = inputs.getValue(AutomationCommand.EXTRA_TARGET).editText as MaterialAutoCompleteTextView
        input.setText(targets.find { it.value == saved }?.label ?: saved, false)
    }

    private fun showKind(new: Kind) {
        kind = new
        (kindInput.editText as AutoCompleteTextView).setText(getString(new.title), false)
        requireViewById<TextView>(R.id.plugin_help).setText(new.help)
        inputs.forEach { (key, input) ->
            input.isVisible = key in new.fields
            input.error = null
        }
        // These never do anything useful with the active profile
        val offered = targets.filterNot { it.value == "active" && new.name in listOf("SWITCH", "DELETE", "ACTIVE_IS") }
        (inputs.getValue(AutomationCommand.EXTRA_TARGET).editText as MaterialAutoCompleteTextView)
            .setSimpleItems(offered.map { it.label }.toTypedArray())
        requireViewById<View>(R.id.plugin_variables_hint).isVisible = new.fields.isNotEmpty()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.activity_plugin_edit, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            finish() // leaves the macro as it was
            true
        }

        R.id.save -> {
            save()
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    /**
     * A profile picked from the list is stored by its ICCID. A name that was typed in stays a name, so
     * that it can mean another eSIM later on.
     */
    private fun targetValue(text: String): String = targets.find { it.label == text }?.value ?: text

    private fun hasVariable(text: String) = '%' in text || '{' in text

    /** Returns the key of an input which is missing or can't work, or null if all is well. */
    protected abstract fun validate(kindName: String, values: Bundle): String?

    private fun save() {
        val values = Bundle().apply {
            putString(kindKey, kind.name)
            kind.fields.forEach { key ->
                val text = inputs.getValue(key).editText!!.text.toString().trim()
                if (text.isEmpty()) return@forEach
                putString(key, if (key == AutomationCommand.EXTRA_TARGET) targetValue(text) else text)
            }
        }
        inputs.values.forEach { it.error = null }
        val invalid = validate(kind.name, values)
        if (invalid != null && !hasVariable(values.getString(invalid).orEmpty())) {
            inputs.getValue(invalid).apply {
                error = getString(R.string.plugin_field_required)
                requestFocus()
            }
            return
        }

        val target = values.getString(AutomationCommand.EXTRA_TARGET)
        val detail = targets.find { it.value == target }?.label ?: target ?: values.getString(QueryReceiver.EXTRA_VALUE)
        val blurb = listOfNotNull(getString(kind.title), detail).joinToString(": ")

        lifecycleScope.launch {
            callingPackage?.let {
                preferenceRepository.allowAutomationPackage(it)
                values.putString(AutomationCommand.EXTRA_HOST, it)
            }
            values.putString(AutomationCommand.EXTRA_TOKEN, preferenceRepository.automationToken())
            // Lets people use the macro app's own variables in any of the inputs
            values.putString(PluginProtocol.KEY_VARIABLE_REPLACE_KEYS, kind.fields.joinToString(" "))
            val result = Intent()
                .putExtra(PluginProtocol.EXTRA_BUNDLE, values)
                .putExtra(PluginProtocol.EXTRA_BLURB, blurb)
                .putExtra(
                    PluginProtocol.EXTRA_RELEVANT_VARIABLES,
                    variables.map { "%$it\n$it\n" }.toTypedArray()
                )
            if (waitsForResult) result.putExtra(PluginProtocol.EXTRA_REQUESTED_TIMEOUT, RESULT_TIMEOUT_MILLIS)
            setResult(RESULT_OK, result)
            finish()
        }
    }
}

class ActionEditActivity : PluginEditActivity() {
    override val kindKey = AutomationCommand.EXTRA_ACTION
    override val kindLabel = R.string.plugin_kind_action
    override val waitsForResult = true
    override val variables = super.variables + "new_iccid"
    override val kinds = listOf(
        Kind(
            "SWITCH", R.string.action_switch, R.string.action_switch_help,
            AutomationCommand.EXTRA_TARGET
        ),
        Kind(
            "REPLACE", R.string.action_replace, R.string.action_replace_help,
            AutomationCommand.EXTRA_CODE, AutomationCommand.EXTRA_CONFIRMATION_CODE, AutomationCommand.EXTRA_SELECTOR
        ),
        Kind(
            "ADD_FROM_SERVER", R.string.action_add_from_server, R.string.action_add_from_server_help,
            AutomationCommand.EXTRA_SELECTOR
        ),
        Kind(
            "ADD_FROM_CODE", R.string.action_add_from_code, R.string.action_add_from_code_help,
            AutomationCommand.EXTRA_CODE, AutomationCommand.EXTRA_CONFIRMATION_CODE
        ),
        Kind(
            "DELETE", R.string.action_delete, R.string.action_delete_help,
            AutomationCommand.EXTRA_TARGET
        ),
        Kind(
            "SET_METADATA", R.string.action_set_metadata, R.string.action_set_metadata_help,
            AutomationCommand.EXTRA_TARGET, AutomationCommand.EXTRA_MSISDN,
            AutomationCommand.EXTRA_ORDER_ID, AutomationCommand.EXTRA_NOTES
        ),
        Kind(
            "RENAME", R.string.action_rename, R.string.action_rename_help,
            AutomationCommand.EXTRA_TARGET, AutomationCommand.EXTRA_NICKNAME
        ),
        Kind("REFRESH", R.string.action_refresh, R.string.action_refresh_help),
    )

    override fun validate(kindName: String, values: Bundle): String? = try {
        AutomationCommand.parse(kindName, values)
        null
    } catch (e: AutomationException) {
        e.message!!.substringAfter(": ")
    }
}

class ConditionEditActivity : PluginEditActivity() {
    override val kindKey = QueryReceiver.EXTRA_CONDITION
    override val kindLabel = R.string.plugin_kind_condition
    override val kinds = listOf(
        Kind(
            "ACTIVE_IS", R.string.condition_active_is, R.string.condition_active_is_help,
            AutomationCommand.EXTRA_TARGET
        ),
        Kind(
            "EXISTS", R.string.condition_exists, R.string.condition_exists_help,
            AutomationCommand.EXTRA_TARGET
        ),
        Kind(
            "PROVIDER_IS", R.string.condition_provider_is, R.string.condition_provider_is_help,
            QueryReceiver.EXTRA_VALUE
        ),
        Kind(
            "FREE_AT_LEAST", R.string.condition_free_at_least, R.string.condition_free_at_least_help,
            QueryReceiver.EXTRA_VALUE
        ),
        Kind("CARD_FULL", R.string.condition_card_full, R.string.condition_card_full_help),
        Kind("HAS_SERVICE", R.string.condition_has_service, R.string.condition_has_service_help),
        Kind("AUTOMATION_ON", R.string.condition_automation_on, R.string.condition_automation_on_help),
    )

    override fun validate(kindName: String, values: Bundle): String? =
        kinds.first { it.name == kindName }.fields.firstOrNull {
            val value = values.getString(it)
            value.isNullOrEmpty() || kindName == "FREE_AT_LEAST" && value.toIntOrNull() == null
        }
}

class EventEditActivity : PluginEditActivity() {
    override val kindKey = QueryReceiver.EXTRA_EVENT
    override val kindLabel = R.string.plugin_kind_event
    override val variables = super.variables +
        listOf("event_iccid", "event_msisdn", "event_order_id", "event_provider", "event_state", "event_result")
    override val kinds = listOf(
        Kind("SWITCHED", R.string.event_switched, R.string.event_switched_help),
        Kind("DOWNLOADED", R.string.event_downloaded, R.string.event_downloaded_help),
        Kind("DELETED", R.string.event_deleted, R.string.event_deleted_help),
        Kind("SERVICE_LOST", R.string.event_service_lost, R.string.event_service_lost_help),
        Kind("SERVICE_RESTORED", R.string.event_service_restored, R.string.event_service_restored_help),
        Kind("SERVER_RESULT", R.string.event_server_result, R.string.event_server_result_help),
        Kind("CARD_ERROR", R.string.event_card_error, R.string.event_card_error_help),
    )

    override fun validate(kindName: String, values: Bundle): String? = null
}
