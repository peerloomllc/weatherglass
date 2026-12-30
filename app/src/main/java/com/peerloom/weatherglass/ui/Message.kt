package com.peerloom.weatherglass.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

const val LOCATION_OFF = "Location is off for Weatherglass."

/** A centred message, with the buttons that help. The first one stands out. */
@Composable
fun Message(text: String, vararg buttons: Pair<String, () -> Unit>) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        T(text, 16.sp, align = TextAlign.Center, modifier = Modifier.padding(bottom = 8.dp))
        buttons.forEachIndexed { i, (label, onClick) -> Button(look.label(label), primary = i == 0, onClick = onClick) }
    }
}

/** The same message on top of whatever is open. */
@Composable
fun MessageDialog(text: String, onClose: () -> Unit, vararg buttons: Pair<String, () -> Unit>) = Dialog(onClose) {
    Box(
        Modifier.clip(RoundedCornerShape(look.skin.corner.coerceAtLeast(8).dp)).background(look.bgTop)
            .verticalScroll(rememberScrollState()).padding(24.dp),
    ) { Message(text, *buttons) }
}

/** Android's own page for this app, with its permissions. */
fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
