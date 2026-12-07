package com.nfcalarmclock.alarm.options.googlehome

import android.content.Context
import androidx.activity.ComponentActivity

/**
 * Google Home integration.
 *
 * TODO: Placeholder until the Google Home APIs SDK is added (app/libs/google-home/).
 *       Replace with the Home APIs implementation and set IS_SUPPORTED to true.
 */
object NacGoogleHome
{

	/**
	 * Whether Google Home is supported in this build.
	 */
	const val IS_SUPPORTED = false

	/**
	 * Error of the last link attempt, or null.
	 */
	val lastError: String? = null

	/**
	 * Debug report. Empty, since there is no Google Home here.
	 */
	suspend fun debugReport(): String = ""

	/**
	 * Register the activity used for the account linking flow. Call in onCreate().
	 */
	@Suppress("UNUSED_PARAMETER")
	fun registerActivity(activity: ComponentActivity) {}

	/**
	 * Whether a Google Home account is linked.
	 */
	@Suppress("UNUSED_PARAMETER")
	suspend fun isLinked(context: Context): Boolean = false

	/**
	 * Start the account linking flow.
	 *
	 * @return True if linked, and False otherwise.
	 */
	@Suppress("UNUSED_PARAMETER")
	suspend fun link(context: Context, forceRelink: Boolean = false): Boolean = false

	/**
	 * Get the devices that can be controlled.
	 */
	@Suppress("UNUSED_PARAMETER")
	suspend fun getDevices(context: Context): List<NacGoogleHomeDevice> = emptyList()

	/**
	 * Run actions.
	 *
	 * @return The result of each action. All fail, since Google Home is not supported.
	 */
	@Suppress("UNUSED_PARAMETER")
	suspend fun runActions(context: Context, actions: List<NacGoogleHomeAction>): List<NacGoogleHomeResult> =
		NacGoogleHomeResult.allFailed(actions, "Google Home is not supported in this build")

}
