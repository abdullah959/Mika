package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.smart.OpenCodeFreeModels
import com.wangzan101.mika.smart.SmartModeDuration
import com.wangzan101.mika.smart.SmartModelConfig
import com.wangzan101.mika.smart.SmartModelSource
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSheet
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * Small button above the composer: shows whether Smart mode is ON/OFF and the remaining active time.
 * Tapping it toggles Smart mode directly; duration and model live in [SmartModeSheet] (chat ⋯ menu).
 */
@Composable
internal fun SmartModePill(
    enabled: Boolean,
    countdown: String?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    val label = when {
        !enabled -> stringResource(R.string.smart_mode_pill_off)
        countdown != null -> stringResource(R.string.smart_mode_pill_on, countdown)
        else -> stringResource(R.string.smart_mode_pill_until_off)
    }
    Row(
        modifier
            .clip(CircleShape)
            .background(if (enabled) c.accent else c.neutralSoft)
            .clickable(onClickLabel = stringResource(R.string.smart_mode_button_description), onClick = onToggle)
            .padding(horizontal = 11.dp, vertical = 6.dp)
            .testTag("smart-mode-pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(MikaIcons.Spark, null, Modifier.size(13.dp), tint = if (enabled) c.onAccent else c.ink2)
        Text(
            label,
            style = MikaType.Caption,
            color = if (enabled) c.onAccent else c.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Smart mode settings: ON/OFF switch, how long it stays active, and the model it uses.
 * Tapping the Model row opens [SmartModelSheet] where OpenCode free models or the chat main model can be chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SmartModeSheet(
    enabled: Boolean,
    duration: SmartModeDuration,
    countdown: String?,
    modelSummary: String,
    onToggle: (Boolean) -> Unit,
    onDuration: (SmartModeDuration) -> Unit,
    onModel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MikaTheme.colors
    MikaSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("smart-mode-sheet"),
        ) {
            Text(
                stringResource(R.string.smart_mode_title),
                Modifier.padding(horizontal = 16.dp),
                style = MikaType.BodyStrong,
                color = c.ink,
            )
            Text(
                stringResource(R.string.smart_mode_note),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MikaType.Caption,
                color = c.ink3,
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.smart_mode_toggle_label),
                        style = MikaType.Body,
                        color = c.ink,
                    )
                    if (enabled) {
                        Text(
                            if (countdown != null) stringResource(R.string.smart_mode_active, countdown)
                            else stringResource(R.string.smart_mode_active_until_off),
                            style = MikaType.Caption,
                            color = c.accent,
                        )
                    }
                }
                MikaSwitch(enabled, onToggle, Modifier.testTag("smart-mode-switch"))
            }
            Text(
                stringResource(R.string.smart_mode_duration_title),
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MikaType.Caption,
                color = c.ink3,
            )
            for (option in SmartModeDuration.entries) {
                RadioRow(
                    title = smartDurationLabel(option),
                    selected = option == duration,
                    onClick = { onDuration(option) },
                    modifier = Modifier.testTag("smart-mode-duration-${option.storageValue}"),
                )
            }
            ListRow(
                MikaIcons.Spark,
                stringResource(R.string.smart_mode_model_title),
                subtitle = modelSummary,
                note = stringResource(R.string.smart_mode_model_note),
                onClick = onModel,
                modifier = Modifier.testTag("smart-mode-model"),
            )
        }
    }
}

/**
 * Model picker for Smart mode. OpenCode's own free models are listed first (no API key needed);
 * the Nusa chat main model and provider settings stay reachable from the same sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SmartModelSheet(
    config: SmartModelConfig,
    chatModelLabel: String?,
    onPickFree: (String) -> Unit,
    onPickChatMain: () -> Unit,
    onChangeChatModel: () -> Unit,
    onManageProviders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MikaTheme.colors
    MikaSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("smart-model-sheet"),
        ) {
            Text(
                stringResource(R.string.smart_model_sheet_title),
                Modifier.padding(horizontal = 16.dp),
                style = MikaType.BodyStrong,
                color = c.ink,
            )
            Text(
                stringResource(R.string.smart_model_sheet_note),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MikaType.Caption,
                color = c.ink3,
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                item(key = "free-heading") {
                    Text(
                        stringResource(R.string.smart_model_free_heading),
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        style = MikaType.Caption,
                        color = c.ink3,
                    )
                }
                items(OpenCodeFreeModels.all, key = { it.id }) { model ->
                    RadioRow(
                        title = model.label,
                        subtitle = model.id,
                        selected = config.source == SmartModelSource.OpenCodeFree && config.openCodeModelId == model.id,
                        onClick = { onPickFree(model.id); onDismiss() },
                        modifier = Modifier.testTag("smart-model-free-${model.id}"),
                    )
                }
                item(key = "own-heading") {
                    Text(
                        stringResource(R.string.smart_model_own_heading),
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        style = MikaType.Caption,
                        color = c.ink3,
                    )
                }
                item(key = "chat-main") {
                    RadioRow(
                        title = stringResource(R.string.smart_model_chat_main),
                        subtitle = chatModelLabel ?: stringResource(R.string.smart_mode_model_none),
                        selected = config.source == SmartModelSource.ChatMain,
                        onClick = { onPickChatMain(); onDismiss() },
                        modifier = Modifier.testTag("smart-model-chat-main"),
                    )
                }
                item(key = "change-chat") {
                    ListRow(
                        MikaIcons.Spark,
                        stringResource(R.string.smart_model_change_chat),
                        subtitle = stringResource(R.string.smart_model_change_chat_subtitle),
                        onClick = onChangeChatModel,
                        modifier = Modifier.testTag("smart-model-change-chat"),
                    )
                }
                item(key = "manage") {
                    ListRow(
                        MikaIcons.Gear,
                        stringResource(R.string.smart_model_manage_providers),
                        subtitle = stringResource(R.string.smart_model_manage_providers_subtitle),
                        onClick = onManageProviders,
                        modifier = Modifier.testTag("smart-model-manage-providers"),
                    )
                }
            }
        }
    }
}

@Composable
private fun smartDurationLabel(duration: SmartModeDuration): String = stringResource(
    when (duration) {
        SmartModeDuration.FIVE -> R.string.smart_mode_duration_5
        SmartModeDuration.TEN -> R.string.smart_mode_duration_10
        SmartModeDuration.FIFTEEN -> R.string.smart_mode_duration_15
        SmartModeDuration.THIRTY -> R.string.smart_mode_duration_30
        SmartModeDuration.UNTIL_OFF -> R.string.smart_mode_duration_until_off
    },
)
