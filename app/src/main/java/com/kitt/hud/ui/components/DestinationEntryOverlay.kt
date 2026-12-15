package com.kitt.hud.ui.components

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.FinancialGuardianState
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.ui.theme.LocalKittColors

const val DESTINATION_EDIT_TEXT_TAG = "kitt_native_destination_edit_text"

/**
 * Dedicated Destination Entry Mode for K.I.T.T. NAV.
 *
 * Solves landscape keyboard occlusion (e.g., Samsung Galaxy S23) by:
 * - Temporarily hiding all cockpit instrumentation so the address field sits pinned at the top.
 * - Using a native Android EditText configured with IME_FLAG_NO_EXTRACT_UI | IME_FLAG_NO_FULLSCREEN
 *   and IME_ACTION_GO to prevent fullscreen extract mode and keep typed text + cursor visible.
 * - Applying imePadding() + automatic scroll-to-top on IME appearance.
 * - Providing an optional temporary Portrait Mode toggle that automatically restores Landscape
 *   on submit, cancel, back press, or exit.
 * - Enforcing stationary-only usage: automatically closes if the vehicle starts moving.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DestinationEntryMode(
    initialQuery: String,
    settings: CockpitSettings,
    isVehicleMoving: Boolean,
    isPortraitMode: Boolean,
    onSetPortraitMode: (Boolean) -> Unit,
    onSubmitLaunchMaps: (String) -> Unit,
    onSubmitHudOnly: (String) -> Unit,
    onSelectDefaultStation: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    selectedProvider: NavProvider = NavProvider.GOOGLE_MAPS,
    onSelectProvider: (NavProvider) -> Unit = {},
    guardianState: FinancialGuardianState? = null
) {
    val colors = LocalKittColors.current
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scrollState = rememberScrollState()
    val imeVisible = WindowInsets.isImeVisible

    var queryText by remember { mutableStateOf(initialQuery) }
    var nativeEditTextRef by remember { mutableStateOf<EditText?>(null) }

    fun dismissKeyboardAndRestoreLandscape() {
        nativeEditTextRef?.let { et ->
            et.clearFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(et.windowToken, 0)
        }
        keyboardController?.hide()
        if (isPortraitMode) {
            onSetPortraitMode(false)
        }
    }

    fun submitForGoogleMaps() {
        val trimmed = queryText.trim()
        if (trimmed.isEmpty()) return
        dismissKeyboardAndRestoreLandscape()
        onSubmitLaunchMaps(trimmed)
    }

    fun submitForHudOnly() {
        val trimmed = queryText.trim()
        if (trimmed.isEmpty()) return
        dismissKeyboardAndRestoreLandscape()
        onSubmitHudOnly(trimmed)
    }

    fun cancelEntry() {
        dismissKeyboardAndRestoreLandscape()
        onCancel()
    }

    // Intercept system back button to cancel entry and restore landscape cleanly
    BackHandler(enabled = true) {
        cancelEntry()
    }

    // Safety guard: automatically exit Destination Entry Mode if vehicle begins moving
    LaunchedEffect(isVehicleMoving) {
        if (isVehicleMoving) {
            cancelEntry()
        }
    }

    // Keep the address field pinned and scrolled to top whenever keyboard opens or orientation flips
    LaunchedEffect(imeVisible, isPortraitMode) {
        scrollState.scrollTo(0)
    }

    // Always restore landscape orientation and dismiss keyboard when leaving Destination Entry Mode
    DisposableEffect(Unit) {
        onDispose {
            nativeEditTextRef?.let { et ->
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(et.windowToken, 0)
            }
            keyboardController?.hide()
            onSetPortraitMode(false)
        }
    }

    val textColorArgb = colors.textPrimary.toArgb()
    val hintColorArgb = colors.textMuted.toArgb()
    val cursorColorArgb = colors.ledRed.toArgb()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("nav_destination_entry_mode"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Ultra-compact top bar: Title + Portrait Toggle + Cancel (48dp touch targets)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "DESTINATION ENTRY",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelAmber
                )
                Box(
                    modifier = Modifier
                        .background(colors.ledGreenDim, RoundedCornerShape(4.dp))
                        .border(1.dp, colors.ledGreen.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "STATIONARY ONLY",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.ledGreen
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Optional temporary Portrait Entry Mode toggle (auto-restores landscape on exit)
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .background(
                            if (isPortraitMode) colors.ledAmberDim else colors.panelSurface,
                            RoundedCornerShape(8.dp)
                        )
                        .border(1.dp, colors.labelAmber, RoundedCornerShape(8.dp))
                        .clickable { onSetPortraitMode(!isPortraitMode) }
                        .padding(horizontal = 10.dp)
                        .testTag("nav_entry_portrait_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ScreenRotation,
                        contentDescription = if (isPortraitMode) "Return to landscape entry" else "Switch to temporary portrait entry",
                        tint = colors.labelAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (isPortraitMode) "LANDSCAPE" else "PORTRAIT",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.labelAmber
                    )
                }

                // Cancel button
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .background(colors.panelSurface, RoundedCornerShape(8.dp))
                        .border(1.dp, colors.panelBorderBright, RoundedCornerShape(8.dp))
                        .clickable { cancelEntry() }
                        .padding(horizontal = 12.dp)
                        .testTag("nav_entry_cancel_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Cancel destination entry",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "CANCEL",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary
                    )
                }
            }
        }

        // Primary Address Input Row — pinned right below top bar so it stays 100% visible above IME
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("nav_entry_input_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Native EditText + Inline Clear Button inside amber-bordered pure black bezel
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .background(colors.background, RoundedCornerShape(8.dp))
                    .border(2.dp, colors.labelAmber, RoundedCornerShape(8.dp))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AndroidView(
                    factory = { ctx ->
                        EditText(ctx).apply {
                            tag = DESTINATION_EDIT_TEXT_TAG
                            contentDescription = "Destination street address input"
                            setText(queryText)
                            setSelection(queryText.length)
                            hint = "Enter street address or place..."
                            setTextColor(textColorArgb)
                            setHintTextColor(hintColorArgb)
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                            typeface = Typeface.MONOSPACE
                            gravity = Gravity.CENTER_VERTICAL
                            isSingleLine = true
                            maxLines = 1
                            setHorizontallyScrolling(true)
                            isCursorVisible = true
                            isFocusable = true
                            isFocusableInTouchMode = true

                            // Prevent Samsung / Android landscape fullscreen extract mode + set GO action
                            inputType = InputType.TYPE_CLASS_TEXT or
                                InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS or
                                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            imeOptions = EditorInfo.IME_ACTION_GO or
                                EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                                EditorInfo.IME_FLAG_NO_FULLSCREEN

                            // High-visibility red cursor on API 29+
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                textCursorDrawable = GradientDrawable().apply {
                                    shape = GradientDrawable.RECTANGLE
                                    setSize(6, 0)
                                    setColor(cursorColorArgb)
                                }
                            }

                            addTextChangedListener(object : TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                                override fun afterTextChanged(s: Editable?) {
                                    val updated = s?.toString().orEmpty()
                                    if (updated != queryText) {
                                        queryText = updated
                                    }
                                }
                            })

                            setOnEditorActionListener { _, actionId, event ->
                                val isSubmitAction = actionId == EditorInfo.IME_ACTION_GO ||
                                    actionId == EditorInfo.IME_ACTION_SEARCH ||
                                    actionId == EditorInfo.IME_ACTION_DONE ||
                                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                                if (isSubmitAction) {
                                    submitForGoogleMaps()
                                    true
                                } else {
                                    false
                                }
                            }

                            nativeEditTextRef = this
                            post {
                                requestFocus()
                                setSelection(text?.length ?: 0)
                                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                            }
                        }
                    },
                    update = { et ->
                        nativeEditTextRef = et
                        if (et.text.toString() != queryText) {
                            et.setText(queryText)
                            et.setSelection(queryText.length)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("nav_entry_native_field")
                )

                // Clear text button (48dp touch target)
                if (queryText.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            queryText = ""
                            nativeEditTextRef?.let { et ->
                                et.setText("")
                                et.requestFocus()
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("nav_entry_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = "Clear destination text",
                            tint = colors.labelAmber
                        )
                    }
                }
            }

            // Primary GO / Launch Google Maps button
            Button(
                onClick = { submitForGoogleMaps() },
                enabled = queryText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.ledRed,
                    disabledContainerColor = colors.ledRedDim
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .height(54.dp)
                    .testTag("nav_entry_go_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Navigation,
                    contentDescription = "Launch Google Maps navigation",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.padding(horizontal = 3.dp))
                Text(
                    text = if (selectedProvider == NavProvider.WAZE) "GO WAZE" else "GO MAPS",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary
                )
            }
        }

        // Provider selector row: Google Maps (default) or Waze (official deep link)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "PROVIDER:",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.labelAmber
            )
            NavProvider.entries.forEach { provider ->
                val active = provider == selectedProvider
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .background(
                            if (active) colors.ledGreenDim else colors.panelSurface,
                            RoundedCornerShape(8.dp)
                        )
                        .border(
                            1.dp,
                            if (active) colors.ledGreen else colors.panelBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onSelectProvider(provider) }
                        .padding(horizontal = 12.dp)
                        .testTag("nav_provider_${provider.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = provider.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (active) colors.ledGreen else colors.textMuted
                    )
                }
            }
            if (guardianState != null) {
                val badgeColor = when {
                    guardianState.limitReached -> colors.ledAmber
                    guardianState.monthlyDestinationsUsed >= com.kitt.hud.engine.nav.NavigationFinancialGuardian.WARNING_THRESHOLD_DESTINATIONS -> colors.labelAmber
                    else -> colors.ledGreen
                }
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .background(colors.panelSurface, RoundedCornerShape(8.dp))
                        .border(1.dp, badgeColor.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp)
                        .testTag("nav_entry_financial_guardian"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${guardianState.activeTier.label} • ${guardianState.monthlyDestinationsUsed}/${guardianState.monthlyHardLimit}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = badgeColor
                    )
                }
            }
        }

        // Secondary actions (visible below field when room allows or via vertical scroll)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { submitForHudOnly() },
                enabled = queryText.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("nav_entry_hud_only_button")
            ) {
                Text(
                    text = "SET HUD ROUTE ONLY",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (queryText.isNotBlank()) colors.navGreenStrip else colors.textMuted
                )
            }

            OutlinedButton(
                onClick = {
                    dismissKeyboardAndRestoreLandscape()
                    onSelectDefaultStation()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("nav_entry_preset_bp_button")
            ) {
                Text(
                    text = "${settings.defaultStationName} (CARROLLTON, GA)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.labelAmber,
                    maxLines = 1
                )
            }
        }

        Text(
            text = "TIP: PRESS KEYBOARD GO TO LAUNCH GOOGLE MAPS • TAP PORTRAIT FOR FULL-HEIGHT TYPING (AUTO-RETURNS TO LANDSCAPE)",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted
        )
    }
}
