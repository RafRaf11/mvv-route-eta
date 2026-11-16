package de.mvvroute.app.ui.estimate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mvvroute.app.R
import de.mvvroute.app.data.repository.MUNICH_ZONE
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Picks the time the rider has to be there by.
 *
 * A date picker would be too much for what this is used for - "be at work by nine" is about
 * today or tomorrow - so the day is a pair of chips and only the time is really chosen. A time
 * that has already passed today defaults to tomorrow, since planning to arrive in the past is
 * never what was meant.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArriveByDialog(initial: LocalDateTime?, onConfirm: (LocalDateTime) -> Unit, onDismiss: () -> Unit) {
    val now = remember { LocalDateTime.now(MUNICH_ZONE) }
    val start = initial ?: now.plusHours(1)
    val state = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute, is24Hour = true)
    var tomorrow by remember { mutableStateOf(initial?.toLocalDate()?.isAfter(now.toLocalDate()) ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.estimate_arrive_by_title)) },
        text = {
            Column {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                ) {
                    FilterChip(
                        selected = !tomorrow,
                        onClick = { tomorrow = false },
                        label = { Text(stringResource(R.string.estimate_arrive_by_today)) },
                    )
                    FilterChip(
                        selected = tomorrow,
                        onClick = { tomorrow = true },
                        label = { Text(stringResource(R.string.estimate_arrive_by_tomorrow)) },
                    )
                }
                TimePicker(state = state)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val time = LocalTime.of(state.hour, state.minute)
                    val day = pickDay(now, time, tomorrow)
                    onConfirm(LocalDateTime.of(day, time))
                },
            ) { Text(stringResource(R.string.estimate_arrive_by_set)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * The day the deadline falls on: the chosen one, except that "today" at a time that has already
 * gone is read as tomorrow rather than as a deadline in the past.
 */
internal fun pickDay(now: LocalDateTime, time: LocalTime, tomorrow: Boolean): LocalDate = when {
    tomorrow -> now.toLocalDate().plusDays(1)
    time.isAfter(now.toLocalTime()) -> now.toLocalDate()
    else -> now.toLocalDate().plusDays(1)
}

private val ARRIVE_BY_TIME: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")

/**
 * The arrival-deadline control under Earlier/Now/Later: a plain "Arrive by…" button until a
 * deadline is set, then a card saying how the connection on screen does against it.
 */
@Composable
fun ArriveByBar(
    arriveBy: LocalDateTime?,
    outcome: EstimateViewModel.ArriveByOutcome?,
    hasConnection: Boolean,
    countedAtDoor: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onClear: () -> Unit,
) {
    if (arriveBy == null) {
        TextButton(onClick = onOpen, enabled = enabled, modifier = Modifier.padding(bottom = 4.dp)) {
            Text(stringResource(R.string.estimate_arrive_by))
        }
        return
    }

    val today = remember { LocalDate.now(MUNICH_ZONE) }
    val time = ARRIVE_BY_TIME.format(arriveBy).let { clock ->
        if (arriveBy.toLocalDate() == today) clock else "${stringResource(R.string.estimate_arrive_by_tomorrow)} $clock"
    }
    val slack = outcome?.slackMinutes ?: 0L
    val label = when {
        outcome == null -> stringResource(R.string.estimate_arrive_by_pending, time)
        !hasConnection -> stringResource(R.string.estimate_arrive_by_none, time)
        !outcome.makesIt -> stringResource(R.string.estimate_arrive_by_late, time, -slack)
        slack == 0L -> stringResource(R.string.estimate_arrive_by_exact, time)
        else -> stringResource(R.string.estimate_arrive_by_spare, time, slack)
    }
    val missed = outcome != null && (!outcome.makesIt || !hasConnection)

    androidx.compose.material3.Card(
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = if (missed) {
                androidx.compose.material3.MaterialTheme.colorScheme.errorContainer
            } else {
                androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer
            },
        ),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(label, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                // Without a finish address the deadline can only mean the last stop, and saying
                // "at the door" there would promise a walk the app knows nothing about.
                if (countedAtDoor) {
                    Text(
                        stringResource(R.string.estimate_arrive_by_door),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    )
                }
            }
            androidx.compose.material3.IconButton(onClick = onClear) {
                androidx.compose.material3.Icon(
                    Icons.Filled.Clear,
                    contentDescription = stringResource(R.string.estimate_arrive_by_clear_cd),
                )
            }
        }
    }
}
