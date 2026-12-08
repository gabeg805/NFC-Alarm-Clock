package com.nfcalarmclock.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.text.inSpans
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.options.sinric.NacSinricRun
import com.nfcalarmclock.alarm.options.sinric.NacSinricRunLog
import com.nfcalarmclock.alarm.options.sinric.NacSinricTrigger
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.view.calcContrastColor
import com.nfcalarmclock.view.quickToast
import com.nfcalarmclock.view.setupThemeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Logs: the Sinric Pro triggers, including tests.
 */
class NacLogsFragment
	: Fragment(R.layout.frg_logs)
{

	/**
	 * Shared preferences.
	 */
	private lateinit var sharedPreferences: NacSharedPreferences

	/**
	 * Views.
	 */
	private lateinit var filterGroup: ChipGroup
	private lateinit var emptyText: TextView
	private lateinit var shareButton: MaterialButton
	private lateinit var clearButton: MaterialButton

	/**
	 * Adapter of the entries.
	 */
	private val adapter = NacLogsAdapter { copy(it) }

	/**
	 * Whether to show only the runs that failed.
	 */
	private var isErrorsOnly = false

	/**
	 * Sinric Pro triggers, newest first.
	 */
	private var runs: List<NacSinricRun> = emptyList()

	/**
	 * Entries shown.
	 */
	private var items: List<NacLogsItem> = emptyList()

	/**
	 * Loading the entries.
	 */
	private var loadJob: Job? = null

	/**
	 * View created.
	 */
	override fun onViewCreated(view: View, savedInstanceState: Bundle?)
	{
		super.onViewCreated(view, savedInstanceState)

		sharedPreferences = NacSharedPreferences(requireContext())
		isErrorsOnly = savedInstanceState?.getBoolean(KEY_ERRORS_ONLY) ?: false

		// Views
		filterGroup = view.findViewById(R.id.logs_filter_group)
		emptyText = view.findViewById(R.id.logs_empty_text)
		shareButton = view.findViewById(R.id.logs_share_button)
		clearButton = view.findViewById(R.id.logs_clear_button)

		val list = view.findViewById<RecyclerView>(R.id.logs_list)

		list.layoutManager = LinearLayoutManager(requireContext())
		list.adapter = adapter

		// Colors
		shareButton.setupThemeColor(sharedPreferences)
		shareButton.iconTint = ColorStateList.valueOf(calcContrastColor(sharedPreferences.themeColor))

		setupFilter()

		shareButton.setOnClickListener { share() }
		clearButton.setOnClickListener { confirmClear() }

		// Load, and reload when a run is saved
		viewLifecycleOwner.lifecycleScope.launch {
			viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
				NacSinricRunLog.version.collect { load() }
			}
		}
	}

	/**
	 * Save the filter.
	 */
	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)

		outState.putBoolean(KEY_ERRORS_ONLY, isErrorsOnly)
	}

	/**
	 * Setup the filter chips: all, errors.
	 */
	private fun setupFilter()
	{
		val context = requireContext()
		val themeColor = sharedPreferences.themeColor
		val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
		val background = ColorStateList(states, intArrayOf(themeColor, ContextCompat.getColor(context, R.color.gray_light)))
		val text = ColorStateList(states, intArrayOf(calcContrastColor(themeColor), ContextCompat.getColor(context, R.color.white)))

		listOf(R.string.label_logs_all, R.string.label_logs_errors).forEachIndexed { index, nameId ->

			val chip = Chip(context).apply {
				id = View.generateViewId()
				tag = (index == 1)
				setText(nameId)
				isCheckable = true
				isCheckedIconVisible = false
				chipBackgroundColor = background
				chipStrokeWidth = 0f
				setTextColor(text)
			}

			filterGroup.addView(chip)
			chip.isChecked = (index == 1) == isErrorsOnly

		}

		filterGroup.setOnCheckedStateChangeListener { group, ids ->
			isErrorsOnly = (ids.firstOrNull()?.let { group.findViewById<Chip>(it)?.tag } as? Boolean) ?: false
			showItems()
		}
	}

	/**
	 * Load the runs.
	 */
	private fun load()
	{
		val context = requireContext().applicationContext

		loadJob?.cancel()
		loadJob = viewLifecycleOwner.lifecycleScope.launch {
			runs = withContext(Dispatchers.IO) { NacSinricRunLog.getAll(context) }
			showItems()
		}
	}

	/**
	 * Show the runs of the selected filter.
	 */
	private fun showItems()
	{
		items = runs.filter { !isErrorsOnly || !it.isSuccess }
			.map { toItem(it) }

		adapter.submit(items)

		emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
		shareButton.isEnabled = items.isNotEmpty()
		clearButton.isEnabled = runs.isNotEmpty()
	}

	/**
	 * Entry of a Sinric Pro trigger.
	 */
	private fun toItem(run: NacSinricRun): NacLogsItem
	{
		val context = requireContext()
		val green = ContextCompat.getColor(context, R.color.green)
		val red = ContextCompat.getColor(context, R.color.red)
		val time = DateUtils.formatDateTime(context, run.time,
			DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
		val trigger = getString(when (run.trigger)
		{
			NacSinricTrigger.BEFORE_ALARM -> R.string.label_sinric_before_alarm
			NacSinricTrigger.TEST -> R.string.label_logs_test
		})
		val what = listOf(time, trigger, run.alarm).filter { it.isNotBlank() }.joinToString(" · ")

		// Title: status, time, and what ran
		val title = SpannableStringBuilder()
			.inSpans(ForegroundColorSpan(if (run.isSuccess) green else red)) { append(if (run.isSuccess) "✓" else "✗") }
			.append("  ").append(what)

		// Body: the result, or why it failed. Expanded: the steps too
		val body = SpannableStringBuilder()

		if (run.isSuccess)
		{
			body.append(getString(R.string.message_sinric_log_done))
		}
		else
		{
			body.inSpans(ForegroundColorSpan(red)) { append(run.error ?: getString(R.string.word_failed)) }
		}

		val expandedBody = if (run.steps.isNotEmpty())
		{
			SpannableStringBuilder(body).append("\n\n").append(run.steps.joinToString("\n"))
		}
		else
		{
			null
		}

		val copyText = buildString {
			append("${if (run.isSuccess) "OK" else "FAILED"}  $what")
			run.error?.let { append("\n   error: ").append(it) }
			run.steps.forEach { append("\n   ").append(it) }
		}

		return NacLogsItem(
			key = "run:${run.time}",
			title = title,
			body = body,
			expandedBody = expandedBody,
			copyText = copyText)
	}

	/**
	 * Copy an entry.
	 */
	private fun copy(item: NacLogsItem)
	{
		val context = requireContext()
		val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return

		clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.title_logs), item.copyText))

		// Android 13+ shows its own message
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
		{
			quickToast(context, R.string.message_logs_copied)
		}
	}

	/**
	 * Share the runs shown, as text.
	 */
	private fun share()
	{
		val header = "NFC Alarm Clock ${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.SDK_INT}) — ${getString(R.string.title_sinric)}"
		var text = items.joinToString("\n\n", prefix = "$header\n\n") { it.copyText }

		// Too much text cannot be sent to another app
		if (text.length > MAX_SHARE_LENGTH)
		{
			text = text.take(MAX_SHARE_LENGTH) + "\n…"
		}

		val intent = Intent(Intent.ACTION_SEND)
			.setType("text/plain")
			.putExtra(Intent.EXTRA_SUBJECT, header)
			.putExtra(Intent.EXTRA_TEXT, text)

		try
		{
			startActivity(Intent.createChooser(intent, getString(R.string.action_logs_share)))
		}
		catch (e: Exception)
		{
			NacLog.e("Unable to share the logs", e)
		}
	}

	/**
	 * Ask before deleting all runs.
	 */
	private fun confirmClear()
	{
		AlertDialog.Builder(requireContext())
			.setMessage(R.string.message_logs_clear)
			.setPositiveButton(R.string.action_clear) { _, _ -> clear() }
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}

	/**
	 * Delete all runs. The log change reloads the list.
	 */
	private fun clear()
	{
		val context = requireContext().applicationContext

		viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
			NacSinricRunLog.clear(context)
		}
	}

	companion object
	{

		/**
		 * Saved state key of the filter.
		 */
		private const val KEY_ERRORS_ONLY = "logs_errors_only"

		/**
		 * Most characters to share.
		 */
		private const val MAX_SHARE_LENGTH = 100_000

	}

}
