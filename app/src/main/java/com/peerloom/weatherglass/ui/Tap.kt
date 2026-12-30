package com.peerloom.weatherglass.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

// Every tap in the app goes through these, so each one gives the same light
// feedback and tells a screen reader what it is.

/** Android leaves the feedback out when touch feedback is off on the phone. */
@Composable
private fun withFeedback(action: () -> Unit): () -> Unit {
    val view = LocalView.current
    return { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); action() }
}

/** A button. */
@Composable
fun Modifier.tap(onClick: () -> Unit): Modifier = clickable(role = Role.Button, onClick = withFeedback(onClick))

/** One of several options, of which one is on. */
@Composable
fun Modifier.option(on: Boolean, onClick: () -> Unit): Modifier =
    selectable(on, role = Role.RadioButton, onClick = withFeedback(onClick))

/** Something to tick on or off. */
@Composable
fun Modifier.check(on: Boolean, onClick: () -> Unit): Modifier {
    val act = withFeedback(onClick)
    return toggleable(on, role = Role.Checkbox) { act() }
        .semantics { stateDescription = if (on) "Checked" else "Not checked" }
}

/** Opens and closes the part below it. */
@Composable
fun Modifier.expander(open: Boolean, onClick: () -> Unit): Modifier =
    tap(onClick).semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
