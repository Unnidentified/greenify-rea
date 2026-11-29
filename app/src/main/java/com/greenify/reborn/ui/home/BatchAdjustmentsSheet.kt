package com.greenify.reborn.ui.home

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.greenify.reborn.model.AppComponentInfo
import com.greenify.reborn.model.AppEntry
import com.greenify.reborn.model.AppOpRestriction
import com.greenify.reborn.model.DevicePresets
import com.greenify.reborn.model.HardenedNapMode
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.model.PerAppPolicy
import com.greenify.reborn.model.RecentsProtection
import com.greenify.reborn.model.StandbyBucket
import com.greenify.reborn.model.SwipeCloseMode
import com.greenify.reborn.model.WakeupCategory
import com.greenify.reborn.ui.components.AppIconImage
import com.greenify.reborn.ui.components.GreenifySwitch
import com.greenify.reborn.ui.components.MiuixSearchBar
import com.greenify.reborn.ui.components.StandbyBucketChip
import com.greenify.reborn.ui.components.fadingHorizontalEdges
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchAdjustmentsSheet(
    selectedApps: List<AppEntry>,
    hasPrivilegedBackend: Boolean,
    onHibernateSelected: (ignoreProtection: Boolean) -> Unit,
    onUpdateBatchPolicy: ((PerAppPolicy) -> PerAppPolicy) -> Unit,
    onSetBatchStandbyBucket: (StandbyBucket) -> Unit,
    onSetBatchAppOp: (AppOpRestriction, Boolean) -> Unit,
    onBatchCutOffCategories: (Set<WakeupCategory>, Boolean) -> Unit,
    onEmitMessage: (String) -> Unit,
) {
    var currentTab by remember { mutableStateOf(BatchTab.ADJUSTMENTS) }
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Batch Adjustments (${selectedApps.size} apps)",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Text(
            text = selectedApps.take(4).joinToString(", ") { it.label } +
                if (selectedApps.size > 4) " +${selectedApps.size - 4} more" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp),
        )

        val tabScrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fadingHorizontalEdges(tabScrollState, fadeWidth = 24.dp)
                .horizontalScroll(tabScrollState),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Spacer(Modifier.width(12.dp))
            BatchTab.entries.forEach { tab ->
                SheetTabPill(
                    label = tab.label,
                    selected = currentTab == tab,
                    onClick = { currentTab = tab },
                )
            }
            Spacer(Modifier.width(12.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .padding(horizontal = 20.dp),
        ) {
        when (currentTab) {
            BatchTab.ADJUSTMENTS -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { onHibernateSelected(false) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Outlined.Bedtime, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Hibernate ${selectedApps.size} Selected")
                    }

                    SheetCard {
                        Text(
                            text = "Collected List Membership",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { onUpdateBatchPolicy { it.copy(isCollected = true) } },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Add to Collected")
                            }
                            OutlinedButton(
                                onClick = { onUpdateBatchPolicy { it.copy(isCollected = false) } },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Remove")
                            }
                        }

                        InsetLine()
                        Text(
                            text = "Scheduled Naps Membership",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { onUpdateBatchPolicy { it.copy(includeInScheduledNaps = true) } },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Include All")
                            }
                            OutlinedButton(
                                onClick = { onUpdateBatchPolicy { it.copy(includeInScheduledNaps = false) } },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Exclude All")
                            }
                        }

                        InsetLine()
                        Text(
                            text = "Batch Hibernation Strategy",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HibernationStrategy.entries.forEach { strategy ->
                                ChoiceChip(
                                    label = strategy.displayName,
                                    selected = false,
                                    onClick = { onUpdateBatchPolicy { it.copy(strategy = strategy) } },
                                )
                            }
                        }

                        InsetLine()
                        Text(
                            text = "Batch Recents & Audio Protection",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RecentsProtection.entries.forEach { mode ->
                                ChoiceChip(
                                    label = mode.displayName,
                                    selected = false,
                                    onClick = { onUpdateBatchPolicy { it.copy(recentsProtection = mode) } },
                                )
                            }
                        }

                        InsetLine()
                        Text(
                            text = "Batch Auto-Close on Recents Swipe",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SwipeCloseMode.entries.forEach { mode ->
                                ChoiceChip(
                                    label = mode.displayName,
                                    selected = false,
                                    onClick = { onUpdateBatchPolicy { it.copy(autoCloseOnSwipe = mode) } },
                                )
                            }
                        }

                        InsetLine()
                        Text(
                            text = "Apply Standby Bucket to Selected",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StandbyBucket.assignableBuckets.forEach { bucket ->
                                ChoiceChip(
                                    label = bucket.label,
                                    selected = false,
                                    onClick = { onSetBatchStandbyBucket(bucket) },
                                )
                            }
                        }
                    }

                    SheetCard {
                        Text(
                            text = "Batch AppOps Cut-offs",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        AppOpRestriction.entries.forEachIndexed { idx, op ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = op.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilledTonalButton(
                                        onClick = { onSetBatchAppOp(op, true) },
                                        enabled = hasPrivilegedBackend,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Text("Block All")
                                    }
                                    OutlinedButton(
                                        onClick = { onSetBatchAppOp(op, false) },
                                        enabled = hasPrivilegedBackend,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Text("Allow All")
                                    }
                                }
                            }
                            if (idx < AppOpRestriction.entries.lastIndex) InsetLine()
                        }
                    }
                    Spacer(Modifier.height(14.dp).navigationBarsPadding())
                }
            }

            BatchTab.CUTOFFS -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!hasPrivilegedBackend) {
                        Text(
                            text = "Shizuku or Root access is required to cut off wake-up services across selected apps.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    SheetCard {
                        Text(
                            text = "Cut Off Wake-up Services by Category",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        WakeupCategory.entries.forEachIndexed { idx, category ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = category.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilledTonalButton(
                                        onClick = { onBatchCutOffCategories(setOf(category), false) },
                                        enabled = hasPrivilegedBackend,
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text("Cut off")
                                    }
                                    OutlinedButton(
                                        onClick = { onBatchCutOffCategories(setOf(category), true) },
                                        enabled = hasPrivilegedBackend,
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text("Restore")
                                    }
                                }
                            }
                            if (idx < WakeupCategory.entries.lastIndex) InsetLine()
                        }
                        InsetLine()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    onBatchCutOffCategories(
                                        setOf(
                                            WakeupCategory.BOOT,
                                            WakeupCategory.PUSH_SYNC,
                                            WakeupCategory.ALARM_JOB,
                                            WakeupCategory.CONNECTIVITY,
                                        ),
                                        false,
                                    )
                                },
                                enabled = hasPrivilegedBackend,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Cut All Wake-ups")
                            }
                            OutlinedButton(
                                onClick = {
                                    onBatchCutOffCategories(WakeupCategory.entries.toSet(), true)
                                },
                                enabled = hasPrivilegedBackend,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Restore All")
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp).navigationBarsPadding())
                }
            }

            BatchTab.WAKE_LOGS -> {
                val formatter = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }
                val combined = remember(selectedApps) {
                    selectedApps.flatMap { app ->
                        app.wakeupSummary.recentEvents.map { ev -> Triple(app, ev.timestampMillis, ev.cause) }
                    }.sortedByDescending { it.second }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${combined.size} wake event(s) across selection",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(
                            onClick = {
                                val text = combined.joinToString("\n") { (app, ts, cause) ->
                                    "[${formatter.format(Date(ts))}] ${app.label} (${app.packageName}): $cause"
                                }.ifBlank { "No wake-up events recorded for selected apps." }
                                clipboard.setText(AnnotatedString(text))
                                onEmitMessage("Copied batch wake logs.")
                            },
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy Logs")
                        }
                    }

                    if (combined.isEmpty()) {
                        SheetCard {
                            Text(
                                text = "No wake-up events recorded for the selected apps yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(combined) { (app, ts, cause) ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "${app.label} • $cause",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "${formatter.format(Date(ts))} (${DateUtils.getRelativeTimeSpanString(ts)})",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            item {
                                Spacer(Modifier.height(14.dp).navigationBarsPadding())
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

