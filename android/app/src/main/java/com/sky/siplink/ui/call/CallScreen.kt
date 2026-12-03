package com.sky.siplink.ui.call

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sky.siplink.R
import com.sky.siplink.core.CallManager
import com.sky.siplink.core.logic.CallRules
import com.sky.siplink.core.logic.Formatters
import com.sky.siplink.core.model.CallInfo
import com.sky.siplink.core.model.CallPhase
import com.sky.siplink.core.model.TransferStatus
import com.sky.siplink.engine
import com.sky.siplink.ui.Motion
import com.sky.siplink.ui.components.FadingText
import com.sky.siplink.ui.components.text
import com.sky.siplink.ui.theme.Brand
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal enum class Controls { INCOMING, ACTIVE, ENDED }

/**
 * Full-screen call UI: incoming, outgoing, established and ended states of the current call.
 *
 * @param glass the window is see through and what is behind it is blurred, so the background
 *   may let it shine through; without the blur it covers it whole
 * @param activityNotice a notice of the activity (why answering from the notification did not
 *   work), shown like the screen's own; [onActivityNoticeShown] once it is
 * @param onSolid whether the screen covers what is behind the window whole, and goes on doing so
 *   until this changes: true once a call that is dialled, up or on hold is shown in full and its
 *   glass has turned solid; false while it rings, fades in or out, and once it has ended (it
 *   fades out next)
 */
@Composable
fun CallScreen(
    onAnswer: (video: Boolean, id: Long) -> Unit,
    onFinished: () -> Unit,
    glass: Boolean = false,
    endRoomAsked: Boolean = false,
    onEndRoomAsked: () -> Unit = {},
    activityNotice: String? = null,
    onActivityNoticeShown: () -> Unit = {},
    onSolid: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val calls = context.engine.calls
    val live by calls.call.collectAsStateWithLifecycle()
    // Keep showing the last known call while the screen animates away.
    val last = remember { LastShown(live) }
    val info = live?.also { last.call = it } ?: last.call
    var keypadOpen by remember { mutableStateOf(false) }
    var transferOpen by remember { mutableStateOf(false) }
    var shortcutsOpen by remember { mutableStateOf(false) }
    var addMembersOpen by remember { mutableStateOf(false) }
    var confirmRoom by remember { mutableStateOf(false) }
    var confirmRoomEnd by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    // Over video the controls go by themselves, and with a tap on the picture.
    val controls = remember { ControlsVisibility() }
    val stage = remember { VideoStageState() }

    // The camera permission is asked for where video is first wanted. Whatever the answer, the
    // action goes on: without the camera the video is only received (the call manager decides).
    var afterCameraPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        afterCameraPermission?.invoke()
        afterCameraPermission = null
    }
    fun withCamera(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            afterCameraPermission = action
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    // The screen fades in over what was there before, and out again once the call is gone.
    val presence = remember { Animatable(0f) }
    LaunchedEffect(live) {
        if (live != null) {
            presence.animateTo(1f, tween(APPEAR_MS))
        } else {
            presence.animateTo(0f, tween(DISAPPEAR_MS))
            // What the screen collects lags the engine by a frame or more: a call that came in
            // during the fade is the engine's already, and its start went to this screen. The
            // screen then stays until it shows that call (this effect starts again and fades it
            // in), or until the engine has no call again.
            calls.call.first { it == null }
            onFinished()
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(3500)
            notice = null
        }
    }
    LaunchedEffect(activityNotice) {
        if (activityNotice == null) return@LaunchedEffect
        notice = activityNotice
        onActivityNoticeShown()
    }
    // What reaches beyond the call waits until the phone is unlocked; locked again, it closes.
    val unlocked = rememberUnlocked {
        transferOpen = false
        shortcutsOpen = false
        addMembersOpen = false
    }

    // A ringing call lets what is behind the window shine through where the system blurs it (CallBackground).
    val tint = animateFloatAsState(
        targetValue = if (info?.phase == CallPhase.INCOMING && glass) GLASS_TINT else 1f,
        animationSpec = tween(SOLIDIFY_MS, easing = FastOutSlowInEasing),
        label = "callTint",
    )
    val solidPhase = live?.phase.let { it == CallPhase.OUTGOING || it == CallPhase.CONNECTED || it == CallPhase.HELD }
    LaunchedEffect(solidPhase) {
        if (solidPhase) snapshotFlow { presence.value == 1f && tint.value == 1f }.collect { onSolid(it) } else onSolid(false)
    }
    val video = info?.video?.takeIf { info.phase == CallPhase.CONNECTED }
    val established = info != null && (info.phase == CallPhase.CONNECTED || info.phase == CallPhase.HELD)
    // The record button stands in the top end corner, ahead of the buttons of a video call.
    val recordable = established && info.recordable
    val record: @Composable () -> Unit = { RecordControl(info?.recordingSince, onToggle = calls::toggleRecording) }
    val room = info?.room?.takeIf { info.phase != CallPhase.ENDED }
    // The room takes the place of the call, or the call that of the room: what was open over the other closes.
    LaunchedEffect(room != null) {
        keypadOpen = false
        transferOpen = false
        shortcutsOpen = false
        addMembersOpen = false
    }
    // What the user chose for a video (whole or filled, swapped) ends with it.
    LaunchedEffect(video == null) { if (video == null) stage.reset() }
    // The hang up key of the notification asks here before a room ends for everyone.
    LaunchedEffect(endRoomAsked) {
        if (!endRoomAsked) return@LaunchedEffect
        onEndRoomAsked()
        val present = calls.call.value?.room?.present ?: return@LaunchedEffect
        if (CallRules.confirmRoomEnd(present)) confirmRoomEnd = true else calls.hangUp()
    }
    // From a video call the room is opened once the user knows that the video ends.
    val openRoom: () -> Unit = {
        if (info?.video != null) confirmRoom = true else calls.openRoom()?.let { notice = it }
    }
    AutoHideControls(
        controls,
        canHide = video?.received != null && !keypadOpen && !transferOpen && !shortcutsOpen && notice == null &&
            info.waitingCall == null && !info.videoOffer && info.transfer == null && !touchExplorationOn(),
    )
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = presence.value }
            .pictureTaps(controls, enabled = video != null),
    ) {
        CallBackground(tint = { tint.value })
        if (video != null) VideoStage(video = video, stage = stage, chrome = !controls.hidden)
        if (info != null) {
            val mode = when (info.phase) {
                CallPhase.INCOMING -> Controls.INCOMING
                CallPhase.ENDED -> Controls.ENDED
                else -> Controls.ACTIVE
            }
            CompositionLocalProvider(LocalControlsVisibility provides controls) {
                AnimatedVisibility(!controls.hidden || video == null, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
                    if (room != null) {
                        RoomContent(
                            info, room, calls, notice,
                            onAddMembers = { unlocked { addMembersOpen = true } },
                            onNotice = { notice = it },
                            confirmEnd = confirmRoomEnd,
                            onConfirmEnd = { confirmRoomEnd = it },
                        )
                    } else {
                        CallContent(
                            info = info,
                            controls = mode,
                            calls = calls,
                            notice = notice,
                            videoMode = video != null,
                            topBar = {
                                CallTopBar(
                                    roomButton = established && mode == Controls.ACTIVE,
                                    onOpenRoom = openRoom,
                                    record = record.takeIf { recordable },
                                    videoButtons = video?.let { shownVideo ->
                                        {
                                            VideoButtons(
                                                shownVideo,
                                                stage,
                                                onSwitchCamera = calls::switchCamera,
                                                onToggleCamera = { withCamera { calls.toggleCamera()?.let { notice = it } } },
                                            )
                                        }
                                    },
                                    onPlaced = { stage.topRowBottom = it },
                                )
                            },
                            onControlsPlaced = { stage.controls = it },
                            // The call activity asks for the microphone and, to answer with video, the camera.
                            onAnswer = onAnswer,
                            onToggleVideo = {
                                val toggle = { calls.toggleVideo()?.let { notice = it } }
                                // Ending video needs no camera.
                                if (info.video != null) toggle() else withCamera { toggle() }
                            },
                            onAcceptVideo = { withCamera { calls.answerVideoRequest(true) } },
                            onOpenKeypad = { keypadOpen = true },
                            onOpenTransfer = { unlocked { transferOpen = true } },
                            onOpenShortcuts = { unlocked { shortcutsOpen = true } },
                            onOpenRoom = openRoom,
                            onNotice = { notice = it },
                        )
                    }
                }
            }
            // The keypad takes the place of the controls, under the name upright and beside it with
            // the phone on its side: the name, the notices, the top bar and the pictures stay in sight.
            val sideways = LocalWindowInfo.current.containerSize.let { it.width > it.height }
            // On its side it comes from and goes back to the edge it stands at, the start: the slides take pixels as they are.
            val fromStart = -Motion.forward(LocalLayoutDirection.current)
            AnimatedVisibility(
                visible = keypadOpen && mode == Controls.ACTIVE && room == null,
                modifier = Modifier.align(if (sideways) Alignment.CenterStart else Alignment.BottomCenter),
                enter = if (sideways) {
                    slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = 300f)) { fromStart * it } + fadeIn()
                } else {
                    slideInVertically(spring(dampingRatio = 0.85f, stiffness = 300f)) { it } + fadeIn()
                },
                exit = if (sideways) slideOutHorizontally(tween(220)) { fromStart * it } + fadeOut() else slideOutVertically(tween(220)) { it } + fadeOut(),
            ) {
                DtmfPanel(onDigit = calls::sendDtmf, onClose = { keypadOpen = false }, sideways = sideways)
            }
            if (transferOpen && mode == Controls.ACTIVE && room == null) {
                TransferSheet(
                    canConsult = info.heldCall == null && info.waitingCall == null,
                    onDismiss = { transferOpen = false },
                    onBlind = { target ->
                        transferOpen = false
                        calls.blindTransfer(target)?.let { notice = it }
                    },
                    onConsult = { target ->
                        transferOpen = false
                        calls.startConsultation(target)?.let { notice = it }
                    },
                )
            }
            if (shortcutsOpen && mode == Controls.ACTIVE && room == null) {
                ShortcutsSheet(onDismiss = { shortcutsOpen = false }, onNotice = { notice = it })
            }
            if (addMembersOpen && room != null) {
                RoomAddSheet(room, calls, onDismiss = { addMembersOpen = false })
            }
            if (confirmRoom) {
                AlertDialog(
                    onDismissRequest = { confirmRoom = false },
                    title = { Text(stringResource(R.string.call_room_open_title)) },
                    text = { Text(stringResource(R.string.call_room_open_text)) },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmRoom = false
                            calls.openRoom()?.let { notice = it }
                        }) { Text(stringResource(R.string.call_room_open)) }
                    },
                    dismissButton = { TextButton(onClick = { confirmRoom = false }) { Text(stringResource(R.string.common_cancel)) } },
                )
            }
        }
    }
}

/**
 * Dark, with one faint blue highlight for depth. A call that only rings lets what is behind the
 * window shine through, like frosted glass, where the system blurs it; once it is dialled or
 * answered the call has the screen to itself, and the glass turns solid. Without the blur the
 * background is solid from the start: a page seen sharp behind the caller's name only confuses.
 *
 * It does not move otherwise: a call can last for hours, and a background that animates would
 * redraw the whole screen all that time.
 *
 * @param tint how much of what is behind the dark colour covers (1: all of it), read while drawing
 */
@Composable
private fun CallBackground(tint: () -> Float) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brand.CallSurface.copy(alpha = tint()))
        val radius = size.minDimension * 0.9f
        val center = Offset(size.width * 0.5f, size.height * 0.18f)
        drawCircle(
            Brush.radialGradient(listOf(Brand.Blue.copy(alpha = 0.13f), Color.Transparent), center, radius),
            radius,
            center,
        )
    }
}

/**
 * The last call the screen showed, which it keeps showing while it animates away once the call
 * is gone. A plain holder rather than state: what it holds only matters once the call is gone, and
 * state written as the call changes would draw the screen twice for each change.
 */
private class LastShown(var call: CallInfo?)

/** How much of what is behind a ringing call its dark tint covers where the system blurs it. */
private const val GLASS_TINT = 0.72f

private const val APPEAR_MS = 280
private const val DISAPPEAR_MS = 220
private const val SOLIDIFY_MS = 450

@Composable
private fun CallContent(
    info: CallInfo,
    controls: Controls,
    calls: CallManager,
    notice: String?,
    videoMode: Boolean,
    topBar: @Composable () -> Unit,
    onControlsPlaced: (Rect) -> Unit,
    onAnswer: (video: Boolean, id: Long) -> Unit,
    onToggleVideo: () -> Unit,
    onAcceptVideo: () -> Unit,
    onOpenKeypad: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onOpenRoom: () -> Unit,
    onNotice: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        // A phone on its side is too low for the controls and the avatar as they are upright: they close up.
        val compact = wide && maxHeight < CompactBelow
        // The in-call controls take two rows, so the avatar shrinks on short screens.
        val roomy = maxHeight >= 760.dp && controls != Controls.ACTIVE || maxHeight >= 860.dp
        val ringSize = when {
            roomy -> 224.dp
            compact -> 104.dp
            else -> 148.dp
        }
        val avatarSize = when {
            roomy -> 120.dp
            compact -> 60.dp
            else -> 84.dp
        }
        val controlsArea: @Composable (Modifier) -> Unit = { modifier ->
            AnimatedContent(
                targetState = controls,
                modifier = modifier,
                transitionSpec = {
                    (fadeIn(tween(260)) + slideInVertically(tween(300)) { it / 4 }) togetherWith fadeOut(tween(160))
                },
                label = "callControls",
            ) { mode ->
                when (mode) {
                    // The slider is the current call's, also while a second one rings in the banner above.
                    Controls.INCOMING -> IncomingControls(
                        videoOffered = info.videoOffer,
                        onAnswer = { video -> onAnswer(video, info.id) },
                        onDecline = { calls.decline(info.id) },
                    )
                    Controls.ACTIVE -> ActiveControls(info, calls, onOpenKeypad, onOpenTransfer, onOpenShortcuts, onToggleVideo, onOpenRoom, onNotice, compact)
                    Controls.ENDED -> Spacer(Modifier.fillMaxWidth())
                }
            }
        }

        // The top bar is part of the flow, so that nothing below it can run under its buttons,
        // whatever the size of the screen or of the font.
        if (wide) {
            // The phone lies on its side: too low for the controls under the name, so they stand
            // beside it, from top to bottom, and the top bar over the name only. The far corner
            // stays free for the picture of the own camera.
            Row(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
            ) {
                Box(
                    Modifier
                        .padding(start = 24.dp)
                        .width(SideControlsWidth)
                        .fillMaxHeight()
                        .onGloballyPositioned { onControlsPlaced(it.boundsInRoot()) }
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    controlsArea(Modifier.padding(vertical = 8.dp))
                }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    topBar()
                    // With the avatar, what waits beside the call (banners, a notice) may not fit
                    // under the name: it scrolls. Not over video: a scroll there would take the
                    // touches of the small picture under it.
                    BoxWithConstraints(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        Column(
                            Modifier
                                .then(if (videoMode) Modifier else Modifier.verticalScroll(rememberScrollState()))
                                .heightIn(min = maxHeight)
                                .fillMaxWidth()
                                .padding(start = 24.dp, end = 24.dp + if (videoMode) SideCornerWidth else 0.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(Modifier.height(8.dp))
                            CallHead(info, calls, notice, videoMode, avatarSize, ringSize, onAcceptVideo)
                            if (!videoMode) Spacer(Modifier.weight(0.6f))
                        }
                    }
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
            ) {
                topBar()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(16.dp))
                    CallHead(info, calls, notice, videoMode, avatarSize, ringSize, onAcceptVideo)
                    Spacer(Modifier.weight(1f))
                    controlsArea(
                        Modifier
                            .heightIn(min = 250.dp)
                            .onGloballyPositioned { onControlsPlaced(it.boundsInRoot()) },
                    )
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

/**
 * The buttons at the top of a call that is up: the conference room at the start, recording at
 * the end, and over video the buttons of the picture after it ([videoButtons]), all in one row.
 *
 * @param onPlaced where the row ends, in pixels from the top of the window (the small picture of a video call stays under it)
 */
@Composable
private fun CallTopBar(
    roomButton: Boolean,
    onOpenRoom: () -> Unit,
    record: (@Composable () -> Unit)?,
    videoButtons: (@Composable () -> Unit)?,
    onPlaced: (Float) -> Unit,
) {
    AnimatedVisibility(
        visible = roomButton || record != null || videoButtons != null,
        enter = expandVertically(tween(220)) + fadeIn(tween(180)),
        exit = shrinkVertically(tween(200)) + fadeOut(tween(140)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .onGloballyPositioned { onPlaced(it.boundsInRoot().bottom) }
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A long label (a large font) gives way to the buttons and fades.
            if (roomButton) RoomButton(onOpenRoom, Modifier.weight(1f, fill = false)) else Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                record?.invoke()
                videoButtons?.invoke()
            }
        }
    }
}

/** Opens the conference room with the call that is up. */
@Composable
private fun RoomButton(onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Groups, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        FadingText(stringResource(R.string.call_room_button), style = MaterialTheme.typography.labelLarge, color = Color.White, modifier = Modifier.weight(1f, fill = false))
    }
}

/** Who the call is with and how it stands: the line, what waits beside it, the name, the time. */
@Composable
private fun ColumnScope.CallHead(
    info: CallInfo,
    calls: CallManager,
    notice: String?,
    videoMode: Boolean,
    avatarSize: Dp,
    ringSize: Dp,
    onAcceptVideo: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // Over video the corner belongs to the own picture: the line is left out there.
        // A long line name gives way to the chips beside it.
        if (info.accountLabel.isNotEmpty() && !videoMode) Chip(text = info.accountLabel, modifier = Modifier.weight(1f, fill = false))
        if (info.intercom) Chip(text = stringResource(R.string.call_intercom_chip), icon = Icons.Rounded.Campaign, highlighted = true)
    }

    AnimatedVisibility(
        visible = info.waitingCall != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        // Its keys are the waiting call's alone; they do nothing once it is gone and the banner folds away.
        WaitingCallBanner(
            info.waitingCall,
            onAnswer = { info.waitingCall?.let { calls.answer(id = it.id) } },
            onDecline = { info.waitingCall?.let { calls.decline(it.id) } },
        )
    }
    AnimatedVisibility(
        visible = info.heldCall != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        HeldCallBanner(info, onSwap = calls::swap)
    }
    AnimatedVisibility(
        visible = info.videoOffer && info.phase != CallPhase.INCOMING,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        VideoRequestBanner(onAccept = onAcceptVideo, onDecline = { calls.answerVideoRequest(false) })
    }

    // Over video the picture is what matters: the name and the time go to the top.
    if (videoMode) {
        Spacer(Modifier.height(12.dp))
    } else {
        Spacer(Modifier.weight(0.4f))
        CallAvatar(
            name = info.remoteName,
            beating = info.phase == CallPhase.INCOMING || info.phase == CallPhase.OUTGOING,
            size = avatarSize,
            haloSize = ringSize,
        )
        Spacer(Modifier.height(4.dp))
    }
    FadingText(
        info.remoteName,
        style = MaterialTheme.typography.headlineMedium,
        color = Color.White,
    )
    if (info.remoteAddress != info.remoteName && !videoMode) {
        Spacer(Modifier.height(2.dp))
        FadingText(
            info.remoteAddress,
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.7f),
        )
    }
    Spacer(Modifier.height(10.dp))
    StatusLine(info)
    NoticeLine(notice ?: transferLabel(info))
}

/** With the phone on its side: the width of the controls, and what the own picture needs of the far corner. */
internal val SideControlsWidth = 380.dp
private val SideCornerWidth = 172.dp

/** The controls with the margin before them: what the keypad takes the place of with the phone on its side. */
internal val SidePaneWidth = SideControlsWidth + 24.dp

/** A screen on its side lower than this has the controls closed up. */
private val CompactBelow = 420.dp

@Composable
private fun transferLabel(info: CallInfo): String? = when (info.transfer) {
    TransferStatus.IN_PROGRESS -> R.string.call_transferring
    TransferStatus.SUCCEEDED -> if (info.parked) R.string.call_parked_listen else R.string.call_transfer_succeeded
    TransferStatus.FAILED -> R.string.call_transfer_failed
    null -> null
}?.let { stringResource(it) }

@Composable
internal fun NoticeLine(text: String?) {
    AnimatedVisibility(text != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Text(
            text.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = Brand.Amber,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Chip(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, highlighted: Boolean = false) {
    Row(
        modifier
            .clip(CircleShape)
            .background(if (highlighted) Brand.Amber.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        FadingText(text, style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun StatusLine(info: CallInfo) {
    AnimatedContent(
        targetState = info.phase,
        transitionSpec = {
            (slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(260))) togetherWith
                (slideOutVertically(tween(200)) { -it / 2 } + fadeOut(tween(160)))
        },
        label = "callStatus",
    ) { phase ->
        val style = MaterialTheme.typography.titleMedium.copy(color = Color.White.copy(alpha = 0.88f), fontWeight = FontWeight.Medium)
        val connectedAt = info.connectedAt
        if (phase == CallPhase.CONNECTED && connectedAt != null) {
            CallTimer(connectedAt, style)
        } else {
            val text = when (phase) {
                CallPhase.INCOMING -> when {
                    info.intercom -> stringResource(R.string.call_status_intercom)
                    info.videoOffer -> stringResource(R.string.call_status_video)
                    else -> stringResource(R.string.call_status_incoming)
                }
                CallPhase.OUTGOING -> stringResource(R.string.call_status_calling)
                CallPhase.CONNECTED -> stringResource(R.string.call_status_connected)
                CallPhase.HELD -> stringResource(R.string.call_status_held)
                CallPhase.ENDED -> info.endReason ?: stringResource(R.string.call_ended)
            }
            Text(text, style = style)
        }
    }
}

/**
 * How long a call (or the room) has been up since [since] (SystemClock.elapsedRealtime()). It
 * counts on as each second is complete, and only this text is drawn anew for it.
 */
@Composable
internal fun CallTimer(since: Long, style: TextStyle) {
    val seconds by produceState(elapsedSeconds(since), since) {
        while (true) {
            value = elapsedSeconds(since)
            delay(MS_PER_SECOND - (SystemClock.elapsedRealtime() - since).mod(MS_PER_SECOND))
        }
    }
    Text(Formatters.duration(seconds), style = style)
}

private fun elapsedSeconds(since: Long): Long = (SystemClock.elapsedRealtime() - since) / MS_PER_SECOND

private const val MS_PER_SECOND = 1000L
