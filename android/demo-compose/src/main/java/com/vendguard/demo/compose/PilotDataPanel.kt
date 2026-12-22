package com.vendguard.demo.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun DataPanel(title: String, values: List<Pair<String, String>>) {
    val colors = MaterialTheme.colorScheme
    Card(shape = pilotCorners, border = BorderStroke(1.dp, colors.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Text(title, Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(14.dp, 10.dp)
            .semantics { heading() }, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        values.forEachIndexed { i, (label, value) ->
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
            Row(Modifier.fillMaxWidth().padding(14.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.weight(1.3f))
                Text(value, Modifier.weight(1f), textAlign = TextAlign.End, fontWeight = FontWeight.Medium)
            }
        }
    }
}
