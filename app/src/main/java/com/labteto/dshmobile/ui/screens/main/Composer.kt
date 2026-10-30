package com.labteto.dshmobile.ui.screens.main

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.input.key.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import com.labteto.dshmobile.R
import com.labteto.dshmobile.core.wire.dto.ContextBreakdownView
import com.labteto.dshmobile.core.wire.dto.ContextPressureView
import com.labteto.dshmobile.core.wire.dto.FULL_ACCESS_PRESET
import com.labteto.dshmobile.core.wire.dto.EncodedImageAttachment
import com.labteto.dshmobile.core.wire.dto.FileAttachmentRef
import com.labteto.dshmobile.core.wire.dto.PermissionSelect
import com.labteto.dshmobile.core.wire.dto.displayPermissionPreset
import com.labteto.dshmobile.ui.components.ContextRing
import com.labteto.dshmobile.ui.components.FeatherIcons
import com.labteto.dshmobile.ui.components.DsIconButton
import com.labteto.dshmobile.ui.components.skeleton
import com.labteto.dshmobile.ui.theme.DsAnimations
import com.labteto.dshmobile.ui.theme.DsShapes
import com.labteto.dshmobile.ui.theme.DsSpacing
import com.labteto.dshmobile.ui.theme.DsTheme
import com.labteto.dshmobile.ui.theme.DsType
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor

/**
 * Something picked and waiting to be sent with the next message.
 *
 * Two kinds, because the harness carries them two ways. An [Image] rides the prompt as bytes,
 * so it is held here fully encoded. A [File] is uploaded the moment it is picked — harness
 * 0.1.3 streams it to the host verbatim — and what the prompt carries is the receipt that upload
 * answered with, so the chip tracks the upload rather than the bytes.
 */
internal sealed interface PendingAttachment {
    /** Display name, when the picker had one. */
    val name: String?

    /**
     * A picked image, held with its decoded preview.
     *
     * [bytes], [width] and [height] are the encoded size and intrinsic dimensions the picker already
     * had to learn to admit the image; keeping them means the *next* pick can be measured against
     * the message's running totals without decoding everything already attached a second time.
     */
    data class Image(
        val mediaType: String,
        val base64: String,
        val preview: ImageBitmap?,
        val bytes: Int,
        val width: Int,
        val height: Int,
        override val name: String? = null,
    ) : PendingAttachment {
        /** The wire form `session/prompt` carries. */
        fun encoded(): EncodedImageAttachment = EncodedImageAttachment(mediaType, base64, name)
    }

    /** A picked file and the state of its upload. [id] is what a progress callback keys on. */
    data class File(
        val id: String,
        val uri: Uri,
        override val name: String,
        /** Size as the provider reported it; `-1` when it would not say. */
        val size: Long,
        val state: FileUploadState,
    ) : PendingAttachment {
        /** The receipt to cite, once the upload has one. */
        val receiptId: String? get() = (state as? FileUploadState.Ready)?.receiptId
    }
}

/** Where one file's upload stands. */
internal sealed interface FileUploadState {
    /** Bytes are still going up; [sent] is the running count. */
    data class Uploading(val sent: Long) : FileUploadState

    /** The host holds the file and minted a receipt for it. */
    data class Ready(val receiptId: String, val file: FileAttachmentRef) : FileUploadState

    /** The upload did not complete; the chip offers a retry. */
    data class Failed(val message: String) : FileUploadState
}

/**
 * The composer's floor: one line of the editor plus the action row.
 *
 * A sibling can ask for the space above the keyboard and win it — the `/` autocomplete is measured
 * *before* this card, so on a short screen it took its full height and left the field with nothing,
 * which reads as the input box having disappeared. A ceiling alone (the 280dp below) cannot express
 * that: the card was never too tall, it was too short. The floor is what makes the card's height a
 * range rather than "whatever is left over".
 */
private val COMPOSER_MIN_HEIGHT = 112.dp

/** One line at [DsType.base16] plus the field's own inset, so the editor can never reach zero. */
private val COMPOSER_MIN_FIELD_HEIGHT = 40.dp

/**
 * The message composer, laid out like the harness's own: the `/` and paperclip buttons on the
 * left, the permission chip and context ring on the right of the field, send at the far edge.
 *
 * The two leading buttons used to be one `+` that opened a menu holding a command palette, a file
 * picker and a send-mode switch. That is three unrelated things behind one glyph, and the reader
 * had to open it to find out which. `/` now opens only commands and the paperclip only
 * attachments; the send mode moved to the session details panel, where a working preference
 * belongs rather than a per-message menu.
 *
 * The model selector is deliberately *not* here — it lives in the tab row, which leaves this row
 * for the controls you change mid-conversation and keeps the composer from wrapping on a narrow
 * phone.
 */
@Composable
internal fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    attachments: List<PendingAttachment>,
    onRemoveAttachment: (Int) -> Unit,
    onRetryAttachment: (Int) -> Unit,
    permissions: PermissionSelect?,
    pendingPermission: String?,
    onPermissionPick: (String) -> Unit,
    contextBreakdown: ContextBreakdownView?,
    contextPressure: ContextPressureView?,
    running: Boolean,
    enabled: Boolean,
    /**
     * Whether the enter key sends. Off, the field keeps the multi-line default and enter inserts
     * a newline, which is what a field of this shape is expected to do.
     */
    enterToSend: Boolean = false,
    onOpenCommands: () -> Unit,
    onOpenAttachments: () -> Unit,
    /**
     * How many subagents this session has spawned. The chip that opens their list appears only
     * above zero — a control that opens an empty sheet is worse than no control.
     */
    subagentCount: Int = 0,
    /** Background jobs in flight; counted with [subagentCount] in the one chip that shows them. */
    jobCount: Int = 0,
    onOpenSubagents: () -> Unit = {},
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    preparing: Boolean = false,
    cursor: Int = draft.length,
    onCursorChange: (Int) -> Unit = {},
    references: List<DraftReference> = emptyList(),
    onOpenReference: (DraftReference) -> Unit = {},
    onAddReference: () -> Unit = {},
) {
    var editor by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(draft, androidx.compose.ui.text.TextRange(cursor))) }
    androidx.compose.runtime.LaunchedEffect(draft, cursor) {
        if (editor.text != draft || editor.selection.end != cursor) editor = editor.copy(text = draft, selection = androidx.compose.ui.text.TextRange(cursor.coerceIn(0, draft.length)))
    }
    val colors = DsTheme.colors
    val haptics = LocalHapticFeedback.current
    // A file that is still uploading has no receipt to cite yet, and one that failed never will;
    // the send affordance waits for the chips rather than sending a message that names neither.
    val attachmentsSettled = attachments.none { it is PendingAttachment.File && it.state !is FileUploadState.Ready }
    val canSend = enabled && !preparing && (draft.isNotBlank() || attachments.isNotEmpty()) && attachmentsSettled
    val currentDraft by rememberUpdatedState(draft)
    val currentOnDraftChange by rememberUpdatedState(onDraftChange)
    val currentOnSend by rememberUpdatedState(onSend)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            // A range, not just a ceiling. The ceiling keeps the transcript from disappearing
            // under an unbounded card, and the floor ([COMPOSER_MIN_HEIGHT]) keeps the card from
            // being squeezed to nothing by whatever else wants the space above the keyboard.
            // Attachments plus a full-height field still fit under the ceiling.
            .heightIn(min = COMPOSER_MIN_HEIGHT, max = 280.dp)
            .padding(horizontal = DsSpacing.pageHorizontal, vertical = DsSpacing.small)
            .animateContentSize(),
        shape = DsShapes.composer,
        color = colors.composerCard,
        border = BorderStroke(1.dp, colors.borderL1),
    ) {
        BoxWithConstraints {
            val boundedHeight = constraints.hasBoundedHeight
            Column(
                Modifier.padding(horizontal = DsSpacing.small, vertical = DsSpacing.xsmall),
                verticalArrangement = Arrangement.spacedBy(DsSpacing.small),
            ) {
                // Reserve the action row before measuring any draft content, including attachments.
                Column(
                    Modifier.then(if (boundedHeight) Modifier.weight(1f, fill = false) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(DsSpacing.small),
                ) {
                if (references.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DsSpacing.small),
                    ) {
                        references.forEach { reference ->
                            val type = referenceKindLabel(reference.kind)
                            val openLabel = stringResource(R.string.ux_b_open_reference, type, reference.label)
                            Row(
                                Modifier.clip(DsShapes.cube).background(colors.hoverSolid),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier.heightIn(min = DsSpacing.touchTarget).widthIn(min = DsSpacing.touchTarget, max = 210.dp)
                                        .clickable { onOpenReference(reference) }
                                        .semantics(mergeDescendants = true) { contentDescription = openLabel }
                                        .padding(horizontal = DsSpacing.small),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(DsSpacing.small),
                                ) {
                                    Icon(referenceKindIcon(reference.kind), null, Modifier.size(18.dp), tint = colors.labelSecondary)
                                    Text(technicalDisplay(reference.label), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = DsType.small13, color = colors.labelSecondary)
                                }
                                DsIconButton(Icons.Filled.Close, stringResource(R.string.ux_b_remove_reference, reference.label), {
                                    onDraftChange(draft.removeRange(reference.start, reference.end))
                                    onCursorChange(reference.start)
                                })
                            }
                        }
                    }
                }
                // BasicTextField, not Material3's TextField. Material3 enforces a hard-coded 56dp
                // minimum height (TextFieldDefaults.MinHeight) plus its own internal content padding,
                // neither of which a caller can remove — the `colors` block only hides its container
                // and indicator. That unremovable inset is the "large border" around the text: every
                // value tuned on the card around it was fighting a floor it could not go under.
                //
                // BasicTextField has no decoration box at all, so the field is exactly as tall as its
                // text and its placeholder needs a manual overlay.
                BasicTextField(
                    value = editor,
                    onValueChange = {
                        val edited = atomicReferenceEdit(editor.text, it, references)
                        editor = edited
                        onDraftChange(edited.text)
                        onCursorChange(edited.selection.end)
                    },
                    visualTransformation = remember(references, colors.accent, colors.accentTertiary) {
                        ReferenceTransformation(references, SpanStyle(color = colors.accent, background = colors.accentTertiary))
                    },
                    modifier = Modifier
                        .then(if (boundedHeight) Modifier.weight(1f, fill = false) else Modifier)
                        .fillMaxWidth()
                        .heightIn(min = COMPOSER_MIN_FIELD_HEIGHT, max = 160.dp)
                        .onPreviewKeyEvent { event ->
                            // Ctrl/Cmd+Enter is the shortcut and always sends. Plain Enter sends only
                            // when the reader asked for it: the field is multi-line, so
                            // newline-by-default is what it would otherwise do.
                            val shortcut = event.isCtrlPressed || event.isMetaPressed
                            if (event.key == Key.Enter && (shortcut || enterToSend)) {
                                if (event.type == KeyEventType.KeyUp && canSend) {
                                    val text = currentDraft
                                    currentOnDraftChange("")
                                    currentOnSend(text)
                                }
                                true
                            } else false
                        },
                    enabled = enabled,
                    textStyle = DsType.base16.copy(color = colors.labelPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = if (enterToSend) {
                        KeyboardOptions(imeAction = ImeAction.Send)
                    } else {
                        KeyboardOptions(imeAction = ImeAction.Default)
                    },
                    keyboardActions = if (enterToSend) {
                        KeyboardActions(
                            onSend = {
                                if (canSend) {
                                    val text = currentDraft
                                    currentOnDraftChange("")
                                    currentOnSend(text)
                                }
                            },
                        )
                    } else {
                        KeyboardActions()
                    },
                    minLines = 1,
                    maxLines = 6,
                    decorationBox = { innerTextField ->
                        // The placeholder has to be drawn by hand now that there is no decoration box
                        // to do it. It must not occupy space, or the field jumps by a line when the
                        // first character lands.
                        Box(modifier = Modifier.padding(DsSpacing.textFieldInset)) {
                            if (draft.isEmpty()) {
                                Text(
                                    stringResource(R.string.chat_composer_hint),
                                    style = DsType.base16,
                                    color = colors.labelTertiary,
                                )
                            }
                            innerTextField()
                        }
                    },
                )

                if (preparing) Text(stringResource(R.string.photos_preparing), style = DsType.caption11)
                AnimatedVisibility(visible = attachments.isNotEmpty()) {
                    AttachmentStrip(attachments, onRemoveAttachment, onRetryAttachment)
                }
                }

                Row(
                    // Bottom, not centre: the action buttons ride the field's last line as it grows,
                    // which is the ChatGPT/WhatsApp arrangement. Centre made them drift to the middle
                    // of a tall draft, away from the line being typed.
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DsSpacing.compact),
                ) {
                    // `/` and the paperclip are siblings rather than one `+`: the glyph is the label,
                    // and a slash for "insert a command" needs no explaining where a `+` covering
                    // three unrelated actions did. `@` is upstream 0.13.0's reference picker, folded
                    // into the same 28dp construction so the row still has one button shape.
                    ComposerRoundButton(
                        icon = FeatherIcons.Slash,
                        label = stringResource(R.string.chat_composer_commands),
                        enabled = enabled,
                        onClick = onOpenCommands,
                    )
                    ComposerRoundButton(
                        icon = FeatherIcons.Paperclip,
                        label = stringResource(R.string.chat_composer_attach),
                        enabled = enabled,
                        onClick = onOpenAttachments,
                    )
                    ComposerRoundButton(
                        icon = FeatherIcons.AtSign,
                        label = stringResource(R.string.harness_add_reference),
                        enabled = enabled,
                        onClick = onAddReference,
                    )

                    // Flexible spacer: absorbs the leftover width so the trailing controls
                    // (subagents, permission, context ring, send) are pinned to the right edge.
                    Spacer(Modifier.weight(1f))

                    // The subagent chip sits immediately left of the permission trigger. It used
                    // to cancel the row's gap so the two round buttons touched, on the reasoning
                    // that identical circles read as one group. As a pill it no longer needs that:
                    // the shape difference already separates it from the circle beside it, and
                    // butting a pill flush against a circle reads as a collision rather than a
                    // pair. So it keeps the row's normal `compact` gap.
                    // Always present, including at zero. A control that appears and disappears
                    // moves everything beside it, and the row's other three buttons are round
                    // targets that would shift under the thumb; a pill that keeps its width and
                    // just changes its digit does not.
                    ActiveWorkChip(
                        count = subagentCount + jobCount,
                        enabled = enabled,
                        onClick = onOpenSubagents,
                    )

                    // Permission and context sit together at the trailing edge, both icon-only: a
                    // 28dp preset-glyph button (the web hides its label below ~460px, and a phone
                    // never has that room) and a 14dp occupancy ring. Each opens its own bottom sheet.
                    PermissionChip(
                        select = permissions,
                        pending = pendingPermission,
                        enabled = enabled,
                        onPick = onPermissionPick,
                    )

                    ContextRing(contextBreakdown, contextPressure)

                    // Send is always present; stop joins it while a turn runs.
                    //
                    // These used to share one slot, swapping on `running`, which meant a running
                    // session offered no way to send at all — the Queue and Steer modes in the + sheet
                    // were unreachable from the phone, and the on-screen return key inserts a newline,
                    // so there was nothing else to press. The host has always admitted
                    // `session/prompt` with `mode: queue|steer` mid-turn; only the button was missing.
                    //
                    // Stop keeps the right-hand position it had, so the gesture for stopping a turn is
                    // where it always was and send appears beside it rather than under the thumb
                    // already reaching for stop.
                    CircleAction(
                        icon = Icons.Filled.ArrowUpward,
                        description = stringResource(R.string.chat_composer_send),
                        size = 36,
                        background = if (canSend) colors.buttonInfoFill else colors.buttonPrimaryDimmed,
                        tint = if (canSend) Color.White else colors.labelTertiary,
                        enabled = canSend,
                        onClick = {
                            val text = currentDraft
                            currentOnDraftChange("")
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnSend(text)
                        },
                    )

                    AnimatedVisibility(
                        visible = running,
                        enter = fadeIn(DsAnimations.fade) + scaleIn(initialScale = 0.85f),
                        exit = fadeOut(DsAnimations.fade) + scaleOut(targetScale = 0.85f),
                    ) {
                        CircleAction(
                            icon = null,
                            description = stringResource(R.string.chat_composer_stop),
                            size = 36,
                            background = colors.error,
                            tint = Color.White,
                            enabled = true,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onStop()
                            },
                        ) {
                            Box(
                                Modifier
                                    .size(11.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.White),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One 28dp round button of the composer's action row.
 *
 * Extracted from the `+` it replaces so the two leading buttons (`/` and the paperclip) are
 * literally the same construction as each other and as the permission trigger beside them: a 28dp
 * circle, a 1dp `borderL2` ring, a 14dp glyph. Three copies of that recipe is how they drifted
 * apart the last time; one helper is how they stay together.
 *
 * The ring is not decoration — the fill is the page colour, and a touch screen has no hover to
 * reveal that the button is pressable.
 */
@Composable
private fun ComposerRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = DsTheme.colors
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(colors.hoverSolid)
            .border(1.dp, colors.borderL2, CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (enabled) colors.labelPrimary else colors.labelTertiary,
            modifier = Modifier.size(14.dp),
        )
    }
}

/**
 * The work chip: a pill carrying a glyph and how much is running in the background.
 *
 * A pill rather than the round 28dp target its neighbours use, because it has to say two things at
 * once — *what* this opens and *how many* are running — and a 28dp circle cannot hold a glyph and
 * a number without crowding both. The height still matches the row at 28dp and the ring, fill and
 * glyph size are the same recipe, so it reads as part of the group even though its outline
 * differs; the width is the only thing that changed.
 *
 * The icon is load-bearing, not decoration: the count alone ("3") does not say what it counts, and
 * this control sits among three others that are identified purely by their glyph.
 */
@Composable
private fun ActiveWorkChip(
    count: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DsTheme.colors
    // Reuses the sheet's own title rather than a new `Subagents (%d)` resource: this is an
    // accessibility label, and a new translatable string would ship untranslated in the nine
    // locales that do not have it.
    val label = "${stringResource(R.string.subagents_title)} ($count)"
    Row(
        modifier = modifier
            .height(28.dp)
            .clip(DsShapes.pillFull)
            .background(colors.hoverSolid)
            .border(1.dp, colors.borderL2, DsShapes.pillFull)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .padding(horizontal = DsSpacing.small),
        verticalAlignment = Alignment.CenterVertically,
        // The gap the icon needs: without it the glyph touches the digit and the two read as one
        // smudged mark rather than "subagents, three of them".
        horizontalArrangement = Arrangement.spacedBy(DsSpacing.tiny),
    ) {
        Icon(
            FeatherIcons.Layers,
            contentDescription = null,
            tint = if (enabled) colors.labelSecondary else colors.labelTertiary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            // Past nine the count stops being a digit and starts being a number; the pill would
            // grow a character wider for no added meaning.
            text = if (count > 9) "9+" else count.toString(),
            style = DsType.small13,
            color = if (enabled) colors.labelSecondary else colors.labelTertiary,
            maxLines = 1,
        )
    }
}

/**
 * The permission preset chip.
 *
 * Renders nothing when the projection key is absent: that means the harness composes no permission
 * service at all, and a dead control would be worse than none. Labels come from the wire, because
 * the preset table is deployment-configurable — mapping ids to local strings would mislabel any
 * deployment that renamed one.
 */
@Composable
private fun PermissionChip(
    select: PermissionSelect?,
    pending: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    val colors = DsTheme.colors
    if (select == null) return
    var menuOpen by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<String?>(null) }
    val effective = pending ?: select.currentValue

    Box {
        // Icon only: the preset's own glyph on a 28dp round target. The label moves to the
        // picker sheet, where there is room for it and its description.
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (pending == null) colors.hoverSolid else colors.bgLayer2)
                .border(1.dp, colors.borderL2, CircleShape)
                .clickable(
                    enabled = enabled && pending == null,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.permission_preset),
                ) { menuOpen = true },
            contentAlignment = Alignment.Center,
        ) {
            permissionPresetGlyph(effective, FULL_ACCESS_PRESET)?.let { glyph ->
                Icon(
                    glyph,
                    contentDescription = stringResource(R.string.permission_preset),
                    tint = if (effective == FULL_ACCESS_PRESET) colors.warnLabel else colors.labelSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        if (menuOpen) {
            PermissionMenu(
                select = select,
                current = effective,
                onDismiss = { menuOpen = false },
                onPick = { value ->
                    menuOpen = false
                    // Full access removes the approval prompt entirely, so it gets an explicit
                    // acknowledgement the way the desktop client does.
                    if (value == FULL_ACCESS_PRESET) confirming = value else onPick(value)
                },
            )
        }
    }

    confirming?.let { target ->
        FullAccessConfirmDialog(
            onDismiss = { confirming = null },
            onConfirm = {
                confirming = null
                onPick(target)
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Attachments
// ---------------------------------------------------------------------------

@Composable
private fun AttachmentStrip(
    attachments: List<PendingAttachment>,
    onRemove: (Int) -> Unit,
    onRetry: (Int) -> Unit,
) {
    val colors = DsTheme.colors
    Row(
        horizontalArrangement = Arrangement.spacedBy(DsSpacing.small),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        attachments.forEachIndexed { index, attachment ->
            Box {
                when (attachment) {
                    is PendingAttachment.Image -> Box(
                        Modifier
                            .size(56.dp)
                            .clip(DsShapes.block)
                            .background(colors.bgModulePlatform),
                    ) {
                        attachment.preview?.let {
                            Image(
                                bitmap = it,
                                contentDescription = attachment.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    is PendingAttachment.File -> FileAttachmentChip(attachment, onRetry = { onRetry(index) })
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.toastBg)
                        .clickable { onRemove(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(
                            if (attachment is PendingAttachment.File) R.string.chat_composer_remove_file
                            else R.string.chat_composer_remove_image,
                        ),
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

/**
 * One file in the strip: name, then either its size, its upload progress, or the failure.
 *
 * The chip is the same height as an image tile so the strip does not step. A failed upload is
 * retried by tapping the chip itself — the remove affordance stays where it is on every kind.
 */
@Composable
private fun FileAttachmentChip(file: PendingAttachment.File, onRetry: () -> Unit) {
    val colors = DsTheme.colors
    val failed = file.state is FileUploadState.Failed
    Row(
        modifier = Modifier
            .height(56.dp)
            .widthIn(min = 120.dp, max = 200.dp)
            .clip(DsShapes.block)
            .background(colors.bgModulePlatform)
            .border(1.dp, if (failed) colors.error else colors.borderL3, DsShapes.block)
            .clickable(enabled = failed, onClick = onRetry)
            .padding(start = 10.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (val state = file.state) {
            is FileUploadState.Uploading -> CircularProgressIndicator(
                progress = {
                    if (file.size > 0) (state.sent.toFloat() / file.size).coerceIn(0f, 1f) else 0f
                },
                modifier = Modifier.size(18.dp),
                color = colors.accent,
                trackColor = colors.borderL3,
                strokeWidth = 2.dp,
            )
            else -> Icon(
                Icons.Outlined.Description,
                contentDescription = null,
                tint = if (failed) colors.error else colors.labelSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column {
            Text(
                file.name,
                style = DsType.small13,
                color = colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when (val state = file.state) {
                    is FileUploadState.Uploading -> stringResource(R.string.chat_attachment_uploading)
                    is FileUploadState.Ready -> fileSizeText(state.file.bytes)
                    is FileUploadState.Failed -> stringResource(R.string.chat_attachment_upload_failed)
                },
                style = DsType.caption11,
                color = if (failed) colors.error else colors.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Shared circular affordance
// ---------------------------------------------------------------------------

@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    description: String,
    size: Int,
    background: Color,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = DsTheme.colors
    Surface(
        onClick = onClick,
        // Described here rather than on the icon, because not every one of these has an icon: the
        // stop button draws a plain square through `content`, and while the description hung off
        // the icon that button announced nothing at all to a screen reader.
        // `size` then `requiredSize`: the Row may try to squeeze a sibling when space is short,
        // and a squashed circle reads as a broken button. requiredSize wins that negotiation.
        modifier = Modifier
            .requiredSize(size.dp)
            .semantics { this.contentDescription = description },
        enabled = enabled,
        shape = CircleShape,
        color = background,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            when {
                content != null -> content()
                icon != null -> Icon(
                    icon,
                    // The Surface above already carries it; repeating it here would have a screen
                    // reader say the label twice.
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size((size * 0.46f).dp),
                )
            }
        }
    }
}
