package com.kitt.hud.engine.nav

import com.kitt.hud.data.model.FinancialGuardianState
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavigationBillingTier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Financial Guardian for HUD_VERSION_7.2 AR NAVIGATION:
 * - Enforces a strict $0 operating budget by hard-capping any billable Google Navigation SDK
 *   destination requests at 998 destinations per calendar month (safely below the 1,000-destination
 *   monthly free allowance).
 * - Resets the monthly destination counter automatically on calendar month rollover (YYYY-MM).
 * - Automatically falls back to 100% free navigation (Google Maps / Waze official deep-link
 *   handoff + NotificationListenerService + on-device GPS guidance) whenever:
 *     1. Monthly SDK destination count reaches or exceeds 998, OR
 *     2. Google Navigation SDK mode is disabled / no API key is configured.
 */
object NavigationFinancialGuardian {

    const val MONTHLY_SDK_DESTINATION_HARD_LIMIT = 998
    const val WARNING_THRESHOLD_DESTINATIONS = 900

    fun currentYearMonthUtc(nowMs: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyy-MM", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(nowMs))
    }

    /**
     * Evaluates current Financial Guardian status, automatically rolling over the counter
     * when a new calendar month begins.
     */
    fun evaluate(
        storedYearMonth: String,
        storedMonthlyCount: Int,
        sdkRequestedEnabled: Boolean,
        sdkApiKeyConfigured: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): FinancialGuardianState {
        val activeMonth = currentYearMonthUtc(nowMs)
        val effectiveCount = if (storedYearMonth == activeMonth) {
            storedMonthlyCount.coerceAtLeast(0)
        } else {
            0
        }
        val remaining = (MONTHLY_SDK_DESTINATION_HARD_LIMIT - effectiveCount).coerceAtLeast(0)
        val limitReached = effectiveCount >= MONTHLY_SDK_DESTINATION_HARD_LIMIT
        val canUseSdk = sdkRequestedEnabled && sdkApiKeyConfigured && !limitReached

        val tier = when {
            canUseSdk -> NavigationBillingTier.GOOGLE_NAV_SDK_FREE_TIER
            else -> NavigationBillingTier.FREE_FALLBACK_INTENT_AND_LISTENER
        }
        val reason = when {
            limitReached -> "Monthly limit reached ($effectiveCount/$MONTHLY_SDK_DESTINATION_HARD_LIMIT) — Free Navigation Fallback active"
            !sdkRequestedEnabled -> "Free Navigation Mode active ($effectiveCount/$MONTHLY_SDK_DESTINATION_HARD_LIMIT SDK quota used)"
            !sdkApiKeyConfigured -> "No Google Navigation SDK key — Free Navigation Fallback active"
            effectiveCount >= WARNING_THRESHOLD_DESTINATIONS -> "Approaching monthly free limit ($remaining remaining)"
            else -> "Google Nav SDK Guarded Free Tier ($effectiveCount/$MONTHLY_SDK_DESTINATION_HARD_LIMIT)"
        }

        return FinancialGuardianState(
            yearMonth = activeMonth,
            monthlyDestinationsUsed = effectiveCount,
            monthlyHardLimit = MONTHLY_SDK_DESTINATION_HARD_LIMIT,
            remainingQuota = remaining,
            limitReached = limitReached,
            sdkEnabledByUser = sdkRequestedEnabled,
            sdkKeyConfigured = sdkApiKeyConfigured,
            activeTier = tier,
            statusSummary = reason
        )
    }

    data class DestinationDispatchDecision(
        val useGoogleNavSdk: Boolean,
        val fallbackProvider: NavProvider,
        val nextYearMonth: String,
        val nextMonthlyCount: Int,
        val guardianState: FinancialGuardianState
    )

    /**
     * Authoritative gate invoked before dispatching any destination.
     * Guarantees the 999th destination NEVER calls the billable Google Navigation SDK and
     * instead routes seamlessly through free Google Maps / Waze fallback.
     */
    fun authorizeDestinationDispatch(
        storedYearMonth: String,
        storedMonthlyCount: Int,
        sdkRequestedEnabled: Boolean,
        sdkApiKeyConfigured: Boolean,
        preferredProvider: NavProvider,
        nowMs: Long = System.currentTimeMillis()
    ): DestinationDispatchDecision {
        val preState = evaluate(
            storedYearMonth = storedYearMonth,
            storedMonthlyCount = storedMonthlyCount,
            sdkRequestedEnabled = sdkRequestedEnabled,
            sdkApiKeyConfigured = sdkApiKeyConfigured,
            nowMs = nowMs
        )

        if (preState.activeTier == NavigationBillingTier.GOOGLE_NAV_SDK_FREE_TIER &&
            preState.monthlyDestinationsUsed < MONTHLY_SDK_DESTINATION_HARD_LIMIT
        ) {
            val incremented = preState.monthlyDestinationsUsed + 1
            val postState = evaluate(
                storedYearMonth = preState.yearMonth,
                storedMonthlyCount = incremented,
                sdkRequestedEnabled = sdkRequestedEnabled,
                sdkApiKeyConfigured = sdkApiKeyConfigured,
                nowMs = nowMs
            )
            return DestinationDispatchDecision(
                useGoogleNavSdk = true,
                fallbackProvider = preferredProvider,
                nextYearMonth = preState.yearMonth,
                nextMonthlyCount = incremented,
                guardianState = postState
            )
        }

        // Strict free fallback: do NOT increment billable SDK counter
        return DestinationDispatchDecision(
            useGoogleNavSdk = false,
            fallbackProvider = preferredProvider,
            nextYearMonth = preState.yearMonth,
            nextMonthlyCount = preState.monthlyDestinationsUsed,
            guardianState = preState
        )
    }
}
