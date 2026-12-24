package com.auvalys.music.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.auvalys.music.R
import com.auvalys.music.ui.components.AuSlider
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.IosAlert
import com.auvalys.music.ui.theme.PopAction
import com.auvalys.music.ui.theme.SheetAction
import kotlinx.coroutines.launch

/*
 * The app's own dialogs, the same in Kaca and Datar (iOS): confirm and message dialogs are iOS alerts
 * ([com.auvalys.music.ui.theme.IosAlert]), single-choice dialogs are iOS action sheets
 * ([com.auvalys.music.ui.theme.AuActionSheet]). See the visual spec (settings 1.5, core 8.3).
 */

/** One action of an [AuAlert]. [main] = the semibold one; [reset] is an ordinary button now (kept for callers). */
class DialogAction(
    val label: String,
    val main: Boolean = false,
    val destructive: Boolean = false,
    val reset: Boolean = false,
    val enabled: Boolean = true,
    /** Closes the dialog after [onClick] unless false. */
    val closes: Boolean = true,
    val cancel: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The single-choice dialog of every chooser setting: an iOS action sheet with the setting's name as its grey title,
 * one row per choice (the chosen one semibold with a check mark), and "Batal". A tap on a choice saves it and closes;
 * "Batal", a tap on the dim or Back closes. [description] adds a grey line under a choice. [title] null = no title.
 */
@Composable
fun <T> ChoiceDialog(
    title: String?,
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
    description: (@Composable (T) -> String?)? = null,
) {
    val actions = options.map { o -> SheetAction(label(o), selected = o == selected, description = description?.invoke(o)) { onPick(o) } }
    AuActionSheet(title, null, actions, onDismiss)
}

/** [ChoiceDialog] with a string resource title. */
@Composable
fun <T> ChoiceDialog(title: Int, options: List<T>, selected: T?, label: @Composable (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit) =
    ChoiceDialog(stringResource(title), options, selected, label, onPick, onDismiss, null)

/**
 * Confirm / message dialog: the iOS alert (centred 17 sp title, 13 sp message, two buttons side by side or three and
 * more stacked, the main one semibold, destructive ones red). [body] goes between the message and the buttons.
 */
@Composable
fun AuAlert(
    title: String?,
    message: String?,
    actions: List<DialogAction>,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    dismissible: Boolean = true,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cancelLabel = stringResource(R.string.look_cancel)
    val pop =
        actions.map { a ->
            PopAction(a.label, preferred = a.main, destructive = a.destructive, cancel = a.cancel || (!a.main && a.label == cancelLabel), enabled = a.enabled, closes = a.closes, onClick = a.onClick)
        }
    IosAlert(title, message, pop, onDismiss, icon = icon, dismissible = dismissible, body = body)
}

/** "Batal" + "OK" for the common confirm dialog (OK = main). */
@Composable
fun ConfirmDialog(
    title: String?,
    message: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirm: String = stringResource(R.string.look_ok),
    dismiss: String = stringResource(R.string.look_cancel),
    destructive: Boolean = false,
    icon: ImageVector? = null,
) {
    AuAlert(
        title,
        message,
        listOf(
            DialogAction(dismiss, cancel = true) {},
            DialogAction(confirm, main = true, destructive = destructive, onClick = onConfirm),
        ),
        onDismiss,
        icon,
    )
}

/**
 * The value dialog of numeric settings: an iOS alert titled with the setting's name, the current value under it, a
 * full-width slider; "Atur ulang", "Batal", "OK" (stacked). Changes apply only on OK.
 */
@Composable
fun ValueSliderDialog(
    title: String,
    initial: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    resetTo: Float?,
    valueText: (Float) -> String,
    onSave: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var v by remember { mutableFloatStateOf(initial) }
    val c = Au.colors
    val actions = buildList {
        add(DialogAction(stringResource(R.string.look_ok), main = true) { onSave(v) })
        if (resetTo != null) add(DialogAction(stringResource(R.string.look_reset), reset = true, closes = false) { v = resetTo })
        add(DialogAction(stringResource(R.string.look_cancel), cancel = true) {})
    }
    AuAlert(title, null, actions, onDismiss) {
        Text(valueText(v), style = Au.type.small.copy(fontWeight = FontWeight.Medium), color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        AuSlider(value = v, onValueChange = { v = it }, valueRange = range, steps = steps)
    }
}

/**
 * A text-field dialog ("URL dasar", "Kunci API", "Prompt sistem"...): title with an optional icon, one field; Kaca = grey
 * rounded field without outline, Datar = filled field. [extraReset] adds "Atur ulang" under the field.
 */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    label: String? = null,
    hint: String? = null,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    extraReset: (() -> Unit)? = null,
    note: String? = null,
    saveLabel: String = stringResource(R.string.look_ok),
    canSave: (String) -> Boolean = { true },
    isError: (String) -> Boolean = { false },
) {
    var text by remember { mutableStateOf(initial) }
    AuAlert(
        title,
        null,
        listOf(
            DialogAction(stringResource(R.string.look_cancel), cancel = true) {},
            DialogAction(saveLabel, main = true, enabled = canSave(text)) { onSave(text) },
        ),
        onDismiss,
        icon,
    ) {
        note?.let {
            Text(it, style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = Au.colors.muted)
            Spacer(Modifier.height(8.dp))
        }
        AuTextField(text, { text = it }, label = label, hint = hint, singleLine = singleLine, maxLines = maxLines, keyboard = keyboard, isError = isError(text))
        if (extraReset != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(Modifier.clip(RoundedCornerShape(10.dp)).clickable { extraReset() }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.look_reset), style = Au.type.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = Au.colors.accent)
                }
            }
        }
    }
}

/** The text field of the app's dialogs: Kaca = grey rounded field (10 dp corners, no outline); Datar = filled field. */
@Composable
fun AuTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    hint: String? = null,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    isError: Boolean = false,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    readOnly: Boolean = false,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val c = Au.colors
    val glass = Au.look.glass
    val shape = RoundedCornerShape(if (glass) 10.dp else 12.dp)
    val colors =
        TextFieldDefaults.colors(
            focusedContainerColor = c.surfaceHigh,
            unfocusedContainerColor = c.surfaceHigh,
            disabledContainerColor = c.surfaceHigh,
            errorContainerColor = c.surfaceHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
            cursorColor = c.accent,
            focusedTextColor = c.text,
            unfocusedTextColor = c.text,
            focusedLabelColor = c.muted,
            unfocusedLabelColor = c.muted,
            focusedPlaceholderColor = c.faint,
            unfocusedPlaceholderColor = c.faint,
        )
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = label?.let { { Text(it) } },
        placeholder = hint?.let { { Text(it) } },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else maxLines,
        keyboardOptions = keyboard,
        isError = isError,
        visualTransformation = visualTransformation,
        readOnly = readOnly,
        trailingIcon = trailingIcon,
        shape = shape,
        colors = colors,
        textStyle = Au.type.body,
    )
}

/** Outlined text field in the app's colours (link dialogs, where the old app used outlined fields). */
@Composable
fun AuOutlinedField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    isError: Boolean = false,
    readOnly: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val c = Au.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = singleLine,
        isError = isError,
        readOnly = readOnly,
        keyboardOptions = keyboard,
        trailingIcon = trailingIcon,
        modifier = modifier.fillMaxWidth(),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedBorderColor = c.text,
                unfocusedBorderColor = c.faint,
                cursorColor = c.accent,
                focusedTextColor = c.text,
                unfocusedTextColor = c.text,
                focusedLabelColor = c.text,
                unfocusedLabelColor = c.muted,
            ),
        textStyle = Au.type.body,
    )
}

