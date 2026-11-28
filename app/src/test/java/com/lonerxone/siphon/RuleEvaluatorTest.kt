package com.lonerxone.siphon

import com.google.common.truth.Truth.assertThat
import com.lonerxone.siphon.data.db.entity.RuleType
import com.lonerxone.siphon.data.db.entity.SavedNetwork
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.network.NetworkState
import com.lonerxone.siphon.data.repository.RuleEvaluator
import org.junit.Test

class RuleEvaluatorTest {

    private val unmeteredWifi = NetworkState(
        isConnected = true,
        isWifi = true,
        isValidated = true,
        isMetered = false,
        isUsableForDownload = true,
        ssid = "HomeNet"
    )

    private val meteredWifi = unmeteredWifi.copy(isMetered = true, isUsableForDownload = false)

    private val mobileData = NetworkState(
        isConnected = true,
        isWifi = false,
        isValidated = true,
        isMetered = true,
        isUsableForDownload = false,
        ssid = null
    )

    @Test
    fun defaultRule_startsOnAnyUnmeteredWifi_blocksOnMobile() {
        val ok = RuleEvaluator.evaluate(
            rule = null,
            network = unmeteredWifi,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(ok.canStart).isTrue()

        val blocked = RuleEvaluator.evaluate(
            rule = null,
            network = mobileData,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(blocked.canStart).isFalse()
    }

    @Test
    fun meteredWifi_respectsRuleOrGlobalSetting() {
        val blocked = RuleEvaluator.evaluate(
            rule = null,
            network = meteredWifi,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(blocked.canStart).isFalse()

        val allowedGlobally = RuleEvaluator.evaluate(
            rule = null,
            network = meteredWifi,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = true
        )
        assertThat(allowedGlobally.canStart).isTrue()

        val ruleAllowingMetered = WaitlistRule(name = "Hotspot OK", allowMetered = true)
        val allowedByRule = RuleEvaluator.evaluate(
            rule = ruleAllowingMetered,
            network = meteredWifi,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(allowedByRule.canStart).isTrue()
    }

    @Test
    fun specificWifiRule_matchesCaseInsensitiveAndBlocksOtherNetworks() {
        val homeRule = WaitlistRule(
            name = "Home Only",
            ruleType = RuleType.SPECIFIC_WIFI,
            allowedSsids = "homenet\nOffice5G"
        )

        val matched = RuleEvaluator.evaluate(
            rule = homeRule,
            network = unmeteredWifi,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(matched.canStart).isTrue()

        val otherWifi = unmeteredWifi.copy(ssid = "CafeGuest")
        val blocked = RuleEvaluator.evaluate(
            rule = homeRule,
            network = otherWifi,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(blocked.canStart).isFalse()
        assertThat(blocked.waitingReason).contains("Home Only")

        val hiddenSsid = unmeteredWifi.copy(ssid = null)
        val missingLocation = RuleEvaluator.evaluate(
            rule = homeRule,
            network = hiddenSsid,
            savedNetworks = emptyList(),
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(missingLocation.canStart).isFalse()
        assertThat(missingLocation.waitingReason).contains("Location")
    }

    @Test
    fun specificWifiRule_fallsBackToSavedNetworksWhenRuleSsidsBlank() {
        val rule = WaitlistRule(name = "Saved Wi-Fi", ruleType = RuleType.SPECIFIC_WIFI, allowedSsids = "")
        val saved = listOf(SavedNetwork(ssid = "HomeNet", label = "Home"))

        val res = RuleEvaluator.evaluate(
            rule = rule,
            network = unmeteredWifi,
            savedNetworks = saved,
            isCharging = false,
            currentMinutesOfDay = 12 * 60,
            globalAllowMeteredWifi = false
        )
        assertThat(res.canStart).isTrue()
    }

    @Test
    fun chargingAndOvernightWindow_enforcedCorrectly() {
        val overnightRule = WaitlistRule(
            name = "Overnight",
            ruleType = RuleType.ANY_WIFI,
            requireCharging = true,
            windowStartMinutes = 23 * 60, // 11 PM
            windowEndMinutes = 6 * 60     // 6 AM
        )

        // 1 AM + charging -> OK
        assertThat(
            RuleEvaluator.evaluate(overnightRule, unmeteredWifi, emptyList(), isCharging = true, currentMinutesOfDay = 1 * 60, globalAllowMeteredWifi = false).canStart
        ).isTrue()

        // 11:30 PM + charging -> OK
        assertThat(
            RuleEvaluator.evaluate(overnightRule, unmeteredWifi, emptyList(), isCharging = true, currentMinutesOfDay = 23 * 60 + 30, globalAllowMeteredWifi = false).canStart
        ).isTrue()

        // 1 AM + NOT charging -> blocked
        val notCharging = RuleEvaluator.evaluate(overnightRule, unmeteredWifi, emptyList(), isCharging = false, currentMinutesOfDay = 1 * 60, globalAllowMeteredWifi = false)
        assertThat(notCharging.canStart).isFalse()
        assertThat(notCharging.waitingReason).contains("charger")

        // 2 PM + charging -> blocked (outside 11 PM – 6 AM)
        val daytime = RuleEvaluator.evaluate(overnightRule, unmeteredWifi, emptyList(), isCharging = true, currentMinutesOfDay = 14 * 60, globalAllowMeteredWifi = false)
        assertThat(daytime.canStart).isFalse()
        assertThat(daytime.waitingReason).contains("11 PM")
    }
}
