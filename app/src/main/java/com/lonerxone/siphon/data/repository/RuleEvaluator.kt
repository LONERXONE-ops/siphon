package com.lonerxone.siphon.data.repository

import com.lonerxone.siphon.data.db.entity.RuleType
import com.lonerxone.siphon.data.db.entity.SavedNetwork
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkState

data class RuleEvaluationResult(
    val canStart: Boolean,
    val waitingReason: String? = null
)

/**
 * Pure, flexible waitlist rule evaluator. Nothing is hard-coded: every rule's network,
 * SSID, metering, charging, and time-window constraints are evaluated dynamically.
 */
object RuleEvaluator {

    val DEFAULT_ANY_WIFI_RULE = WaitlistRule(
        id = "default_any_wifi",
        name = "Any Wi-Fi",
        ruleType = RuleType.ANY_WIFI,
        allowMetered = false,
        requireCharging = false,
        windowStartMinutes = null,
        windowEndMinutes = null,
        allowedSsids = ""
    )

    fun evaluate(
        rule: WaitlistRule?,
        network: NetworkState,
        savedNetworks: List<SavedNetwork>,
        isCharging: Boolean,
        currentMinutesOfDay: Int,
        globalAllowMeteredWifi: Boolean
    ): RuleEvaluationResult {
        val effective = rule ?: DEFAULT_ANY_WIFI_RULE

        if (!network.isConnected || !network.isWifi) {
            return RuleEvaluationResult(false, "Waiting for Wi-Fi")
        }
        if (!network.isValidated) {
            return RuleEvaluationResult(false, "Waiting for working Wi-Fi")
        }

        val meteredAllowed = effective.allowMetered || globalAllowMeteredWifi
        if (network.isMetered && !meteredAllowed) {
            return RuleEvaluationResult(false, "Waiting for unmetered Wi-Fi")
        }

        if (effective.ruleType == RuleType.SPECIFIC_WIFI) {
            val allowed = effective.parsedSsids().ifEmpty { savedNetworks.map { it.ssid } }
                .map { it.trim() }
                .filter { it.isNotBlank() }

            if (allowed.isEmpty()) {
                return RuleEvaluationResult(false, "No Wi-Fi networks chosen for \"${effective.name}\"")
            }

            val currentSsid = network.ssid?.trim()
            if (currentSsid.isNullOrBlank()) {
                return RuleEvaluationResult(false, "Allow Location access to detect Wi-Fi name")
            }

            val matched = allowed.any { it.equals(currentSsid, ignoreCase = true) }
            if (!matched) {
                val targetLabel = if (allowed.size == 1) allowed.first() else effective.name
                return RuleEvaluationResult(false, "Waiting for $targetLabel")
            }
        }

        if (effective.requireCharging && !isCharging) {
            return RuleEvaluationResult(false, "Waiting for charger")
        }

        val start = effective.windowStartMinutes
        val end = effective.windowEndMinutes
        if (start != null && end != null && start != end) {
            val inWindow = isWithinTimeWindow(currentMinutesOfDay, start, end)
            if (!inWindow) {
                return RuleEvaluationResult(false, "Scheduled for ${formatMinutes(start)} to ${formatMinutes(end)}")
            }
        }

        return RuleEvaluationResult(true, null)
    }

    fun isWithinTimeWindow(currentMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        val now = ((currentMinutes % 1440) + 1440) % 1440
        val start = ((startMinutes % 1440) + 1440) % 1440
        val end = ((endMinutes % 1440) + 1440) % 1440
        return if (start < end) {
            now in start until end
        } else {
            // Overnight window, e.g. 23:00 (1380) to 06:00 (360)
            now >= start || now < end
        }
    }

    fun formatMinutes(minutes: Int): String {
        val m = ((minutes % 1440) + 1440) % 1440
        val h24 = m / 60
        val min = m % 60
        val amPm = if (h24 < 12) "AM" else "PM"
        val h12 = when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
        return if (min == 0) "$h12 $amPm" else String.format("%d:%02d %s", h12, min, amPm)
    }
}
