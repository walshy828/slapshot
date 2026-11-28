@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.slapshot.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.slapshot.app.R
import com.slapshot.app.data.Handedness
import com.slapshot.app.data.PlayLevel
import com.slapshot.app.data.Player
import com.slapshot.app.data.Position

private fun String.titleCase() = lowercase().replaceFirstChar { it.uppercase() }

@Composable
fun PlayerEditorScreen(initial: Player?, onSave: (Player) -> Unit, onDelete: (Player) -> Unit, onBack: () -> Unit, firstPlayer: Boolean = false) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var birthYear by remember { mutableStateOf(initial?.birthYear?.toString() ?: "") }
    val initialInches = initial?.let { Math.round(it.heightCm / 2.54).toInt() }
    var feet by remember { mutableStateOf(initialInches?.let { (it / 12).toString() } ?: "") }
    var inches by remember { mutableStateOf(initialInches?.let { (it % 12).toString() } ?: "") }
    var weight by remember { mutableStateOf(initial?.let { Math.round(it.weightKg * 2.20462).toInt().toString() } ?: "") }
    var years by remember { mutableStateOf(initial?.yearsPlaying?.toString() ?: "") }
    var flex by remember { mutableStateOf(initial?.stickFlex?.toString() ?: "") }
    var stickLength by remember { mutableStateOf(initial?.stickLengthIn?.toString() ?: "") }
    var goal by remember { mutableStateOf(initial?.goal ?: "") }
    var position by remember { mutableStateOf(initial?.position ?: Position.FORWARD) }
    var shoots by remember { mutableStateOf(initial?.shoots ?: Handedness.RIGHT) }
    var level by remember { mutableStateOf(initial?.level ?: PlayLevel.PEEWEE) }
    var confirmDelete by remember { mutableStateOf(false) }

    val valid = name.isNotBlank() && birthYear.toIntOrNull() != null &&
        feet.toIntOrNull() != null && weight.toIntOrNull() != null
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)

    Screen(
        when {
            initial != null -> "Edit player"
            firstPlayer -> "Build your roster"
            else -> "New player"
        },
        onBack,
        actions = {
            if (initial != null) {
                if (confirmDelete) {
                    TextButton(onClick = { onDelete(initial); onBack() }) { Text("Tap to delete", color = MaterialTheme.colorScheme.error) }
                } else {
                    IconButton(onClick = { confirmDelete = true }) { AppIcon(R.drawable.ic_trash, "Delete player") }
                }
            }
        },
    ) {
        // Live jersey preview.
        HeroPanel(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                JerseyAvatar(name.ifBlank { "?" }, initial?.id ?: 0L, size = 72.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Eyebrow(if (initial == null) "New to the roster" else "On the roster", color = Color(0xFF9FB4CC))
                    Text(name.ifBlank { "Player name" }, color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    Text("${level.label} · ${position.name.titleCase()} · shoots ${shoots.name.lowercase()}", color = Color(0xFFB7C8DB), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (firstPlayer) Hint("Tell us who's shooting. Size and level help score technique against the right standard.")

        SectionCard("About the player") {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(birthYear, { birthYear = it }, label = { Text("Birth year") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = numbers)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(feet, { feet = it }, label = { Text("Height (ft)") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = numbers)
                OutlinedTextField(inches, { inches = it }, label = { Text("(in)") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = numbers)
                OutlinedTextField(weight, { weight = it }, label = { Text("Weight (lbs)") }, modifier = Modifier.weight(1.3f), singleLine = true, keyboardOptions = numbers)
            }
        }
        SectionCard("On the ice") {
            Eyebrow("Position")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Position.entries.forEachIndexed { i, p ->
                    SegmentedButton(position == p, { position = p }, SegmentedButtonDefaults.itemShape(i, Position.entries.size), colors = segmentColors()) { Text(p.name.titleCase()) }
                }
            }
            Eyebrow("Shoots")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Handedness.entries.forEachIndexed { i, h ->
                    SegmentedButton(shoots == h, { shoots = h }, SegmentedButtonDefaults.itemShape(i, Handedness.entries.size), colors = segmentColors()) { Text(h.name.titleCase()) }
                }
            }
            Eyebrow("Level")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayLevel.entries.forEach { FilterChip(level == it, { level = it }, { Text(it.label) }) }
            }
            OutlinedTextField(years, { years = it }, label = { Text("Years playing") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = numbers)
        }
        SectionCard("Stick and goal (optional)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(flex, { flex = it }, label = { Text("Stick flex") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = numbers)
                OutlinedTextField(stickLength, { stickLength = it }, label = { Text("Stick length (in)") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = numbers)
            }
            OutlinedTextField(goal, { goal = it }, label = { Text("Goal: harder, quicker, more accurate…") }, modifier = Modifier.fillMaxWidth())
        }
        Button(
            enabled = valid, modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = {
                onSave(
                    (initial ?: Player(name = "", birthYear = 0, position = position, shoots = shoots, heightCm = 0, weightKg = 0, level = level)).copy(
                        name = name.trim(),
                        birthYear = birthYear.toInt(),
                        position = position,
                        shoots = shoots,
                        heightCm = Math.round(((feet.toInt() * 12) + (inches.toIntOrNull() ?: 0)) * 2.54).toInt(),
                        weightKg = Math.round(weight.toInt() / 2.20462).toInt(),
                        level = level,
                        yearsPlaying = years.toIntOrNull() ?: 0,
                        stickFlex = flex.toIntOrNull(),
                        stickLengthIn = stickLength.toIntOrNull(),
                        goal = goal.trim(),
                    ),
                )
                onBack()
            },
        ) { Text(if (initial == null) "Add to roster" else "Save changes", style = MaterialTheme.typography.titleMedium) }
        if (!valid) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Hint("Name, birth year, height and weight are needed.") }
    }
}
