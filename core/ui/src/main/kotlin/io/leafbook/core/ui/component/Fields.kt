package io.leafbook.core.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/**
 * A field on a form.
 *
 * The label sits above the field as a running head, letterspaced the way a printed form sets its
 * labels, rather than floating inside the box and jumping when the field is touched.
 */
@Composable
fun LeafTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    focusRequester: FocusRequester? = null,
    // What the field is, for the system's autofill. null – the default – keeps autofill away from
    // the field: a form of server addresses and folder names is where a password manager fills a
    // saved user name into the wrong box. A field that should accept a fill-in says what it is.
    contentType: ContentType? = null,
) {
    val colors = Leaf.colors
    var focused by remember { mutableStateOf(false) }
    // While focused, the field is the source of truth: the settings store echoes values back
    // asynchronously, and applying an echo that is a few keystrokes behind moves the cursor.
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    LaunchedEffect(value) {
        if (!focused && value != field.text) {
            field = TextFieldValue(value, TextRange(value.length))
        }
    }
    val fillAs = contentType
    val shape = RoundedCornerShape(Radii.md)
    val outline by animateColorAsState(
        targetValue = when {
            !enabled -> colors.rule
            focused -> colors.river
            else -> colors.rule
        },
        animationSpec = LeafMotion.standard(),
        label = "fieldOutline",
    )

    Column(modifier) {
        LeafText(text = label, style = Leaf.type.label, color = colors.inkFaint)
        Spacer(Modifier.height(Spacing.xs))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (enabled) colors.leafHigh else colors.paper)
                .border(1.dp, outline, shape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(Spacing.s))
            }
            Box(Modifier.weight(1f)) {
                BasicTextField(
                    value = field,
                    onValueChange = { new ->
                        val changed = new.text != field.text
                        field = new
                        if (changed) onValueChange(new.text)
                    },
                    enabled = enabled,
                    singleLine = singleLine,
                    minLines = if (singleLine) 1 else minLines,
                    visualTransformation = visualTransformation,
                    keyboardOptions = keyboardOptions,
                    textStyle = Leaf.type.body.copy(color = if (enabled) colors.ink else colors.inkFaint),
                    cursorBrush = SolidColor(colors.river),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        // Written to the properties directly: the field's own parameter has the
                        // same name as the extension property, and would be the one assigned.
                        .semantics { if (fillAs != null) set(SemanticsProperties.ContentType, fillAs) }
                        .onFocusChanged { focused = it.isFocused },
                    decorationBox = { inner ->
                        Box {
                            if (field.text.isEmpty() && placeholder != null) {
                                LeafText(text = placeholder, style = Leaf.type.body, color = colors.inkFaint)
                            }
                            inner()
                        }
                    },
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(Spacing.s))
                trailing()
            }
        }
    }
}
