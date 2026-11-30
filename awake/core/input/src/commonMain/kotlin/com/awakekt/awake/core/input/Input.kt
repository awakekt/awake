/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.input

import kotlin.concurrent.Volatile

/**
 * Every physical key this engine can be told about.
 *
 * **One vocabulary, shared by gameplay and UI.** A host maps its platform's keycodes to this once;
 * two enums would mean two mapping tables per host for the same keyboard, and they drift.
 *
 * An enum rather than Compose's `Key(keyCode: Long)` value class with per-platform `actual`
 * constants. That design leans on every target having a mature windowing toolkit whose native event
 * object can be carried around as `Any` — true for Android and AWT, false here, where the hosts are
 * GLFW, a wasm canvas, UIKit and Android and share no such type. An enum is portable, comparable
 * across targets, and testable in `commonTest` with no actuals.
 *
 * [Unknown] is the honest answer for a key a host does not map, so a caller can never name a key it
 * will never receive.
 */
enum class Key {
    /** An unmapped or unrecognized hardware key. */
    Unknown,

    // Gameplay movement and debug — the original set.

    /** The 'W' key, typically used for forward movement. */
    W,

    /** The 'A' key, typically used for left strafe movement. */
    A,

    /** The 'S' key, typically used for backward movement. */
    S,

    /** The 'D' key, typically used for right strafe movement. */
    D,

    /** The Spacebar key. */
    Space,

    /** The Escape key. */
    Escape,

    /** Function key F1. */
    F1,

    /** Function key F2. */
    F2,

    /** Function key F3. */
    F3,

    /** Function key F4. */
    F4,

    /** Function key F5. */
    F5,

    /** Function key F6. */
    F6,

    /** Function key F7. */
    F7,

    /** Function key F8. */
    F8,

    /** Function key F9. */
    F9,

    /** Function key F10. */
    F10,

    /** Function key F11. */
    F11,

    /** Function key F12. */
    F12,

    // Modifiers. Entries rather than a separate flag set, because [InputSnapshot.keysDown] already
    // models "held" exactly right -- a second representation would be a second thing to keep in
    // sync. Left and right map to the same entry: nothing in this engine distinguishes them, and
    // splitting them would double every host's table for a difference no caller reads.

    /** The Control modifier key (left or right). */
    Ctrl,

    /** The Shift modifier key (left or right). */
    Shift,

    /** The Alt modifier key (left or right). */
    Alt,

    /** The Meta modifier key (Command on macOS, Windows key on Windows). */
    Meta,

    // Navigation and activation — what a focus ring, a menu and a dialog need.

    /** The Tab navigation key. */
    Tab,

    /** The Enter or Return key. */
    Enter,

    /** The Backspace key. */
    Backspace,

    /** The forward Delete key. */
    Delete,

    /** The Up Arrow navigation key. */
    ArrowUp,

    /** The Down Arrow navigation key. */
    ArrowDown,

    /** The Left Arrow navigation key. */
    ArrowLeft,

    /** The Right Arrow navigation key. */
    ArrowRight,

    /** The Home navigation key. */
    Home,

    /** The End navigation key. */
    End,

    /** The Page Up navigation key. */
    PageUp,

    /** The Page Down navigation key. */
    PageDown,

    // The rest of the letters. A shortcut needs the key's identity: `typedText` reporting that "s"
    // was produced is not the same as knowing S went down while Ctrl was held.

    /** The letter key 'B'. */
    B,

    /** The letter key 'C'. */
    C,

    /** The letter key 'E'. */
    E,

    /** The letter key 'F'. */
    F,

    /** The letter key 'G'. */
    G,

    /** The letter key 'H'. */
    H,

    /** The letter key 'I'. */
    I,

    /** The letter key 'J'. */
    J,

    /** The letter key 'K'. */
    K,

    /** The letter key 'L'. */
    L,

    /** The letter key 'M'. */
    M,

    /** The letter key 'N'. */
    N,

    /** The letter key 'O'. */
    O,

    /** The letter key 'P'. */
    P,

    /** The letter key 'Q'. */
    Q,

    /** The letter key 'R'. */
    R,

    /** The letter key 'T'. */
    T,

    /** The letter key 'U'. */
    U,

    /** The letter key 'V'. */
    V,

    /** The letter key 'X'. */
    X,

    /** The letter key 'Y'. */
    Y,

    /** The letter key 'Z'. */
    Z,

    /** The digit key '0'. */
    Digit0,

    /** The digit key '1'. */
    Digit1,

    /** The digit key '2'. */
    Digit2,

    /** The digit key '3'. */
    Digit3,

    /** The digit key '4'. */
    Digit4,

    /** The digit key '5'. */
    Digit5,

    /** The digit key '6'. */
    Digit6,

    /** The digit key '7'. */
    Digit7,

    /** The digit key '8'. */
    Digit8,

    /** The digit key '9'. */
    Digit9,
}

/**
 * Discrete text-editing commands.
 */
enum class TextEditAction {
    /** Deletes the character before the cursor. */
    Backspace,

    /** Deletes the character after the cursor. */
    Delete,

    /** Inserts a newline or commits the text field. */
    Enter,

    /** Moves the cursor one character to the left. */
    ArrowLeft,

    /** Moves the cursor one character to the right. */
    ArrowRight,

    /** Moves the cursor one word to the left: Ctrl+Left, or Option+Left on Apple platforms. */
    WordLeft,

    /** Moves the cursor one word to the right: Ctrl+Right, or Option+Right on Apple platforms. */
    WordRight,

    /** Moves the cursor one line up. */
    ArrowUp,

    /** Moves the cursor one line down. */
    ArrowDown,

    /** Moves the cursor to the beginning of the line. */
    Home,

    /** Moves the cursor to the end of the line. */
    End,

    /** Selects the whole text: Ctrl+A, or Cmd+A on Apple platforms. */
    SelectAll,
}

/**
 * A clipboard command that needs the focused field's answer.
 *
 * Copy and cut are requests: a platform cannot know the selection, and a password field refuses
 * both, so the UI answers through [Input.clipboardWrite] and the platform writes what comes back.
 * Paste has no entry: the platform reads its own clipboard and delivers the text through
 * [Input.pushTypedText], where it follows the same focus and single-line rules as typing.
 */
enum class ClipboardCommand {
    /** Puts the focused field's selection on the clipboard. */
    Copy,

    /** Puts the focused field's selection on the clipboard and removes it from the field. */
    Cut,
}

/**
 * Which pointer button an event or held state belongs to.
 *
 * Modelled as a set on the snapshot rather than a boolean per button, the same way keys are: the
 * held-set already answers "is Middle down", and adding a `middlePointerDown` beside
 * `secondaryPointerDown` would need a third and a fourth the day back/forward matter.
 *
 * [Primary] and [Secondary] keep their dedicated snapshot fields for compatibility -- every
 * existing bridge and consumer reads those -- and are also members of the sets.
 */
enum class PointerButton {
    /** Primary pointer button (typically left mouse button or primary touch). */
    Primary,

    /** Secondary pointer button (typically right mouse button). */
    Secondary,

    /** Middle mouse button or wheel click. */
    Middle,

    /** Auxiliary back button on extended mice. */
    Back,

    /** Auxiliary forward button on extended mice. */
    Forward,
}

/**
 * What sent a frame's scroll, where the platform can tell: a trackpad scrolls in fine, continuous
 * deltas and is usually meant to pan, a wheel in whole notches and is usually meant to zoom.
 *
 * Only desktop macOS reports it today (`NSEvent.hasPreciseScrollingDeltas`); elsewhere a scroll is
 * [Unknown] and a consumer that cares falls back to its own guess.
 */
enum class ScrollSource {
    /** No scroll this frame, or a platform that cannot tell. */
    Unknown,

    /** A notched mouse wheel. */
    Wheel,

    /** A trackpad, or another touch surface such as a Magic Mouse. */
    Trackpad,
}

/**
 * Immutable capture of the hardware state for a single frame.
 *
 * [keysDown] is level-triggered (held), [keysPressed]/[keysReleased] are the edges against the
 * previous frame. The edges live here, computed once in [Input.updateSnapshot], because every
 * consumer that hand-rolled its own `lastKeysDown` diff had to remember to refresh that copy
 * even on the frames it early-returned -- forget it once and a keypress made over a UI widget
 * replays as "just pressed" the moment the UI lets go.
 *
 * @property pointerX Current horizontal coordinate of the primary pointer in screen pixels.
 * @property pointerY Current vertical coordinate of the primary pointer in screen pixels.
 * @property pointerDown True if the primary pointer is currently pressed down.
 * @property scrollDeltaX Horizontal scroll delta accumulated during this frame.
 * @property scrollDeltaY Vertical scroll delta accumulated during this frame.
 * @property keysDown Set of all physical keys currently held down.
 * @property keysPressed Set of physical keys pressed down during this frame.
 * @property keysReleased Set of physical keys released during this frame.
 * @property typedText Unicode text characters typed during this frame.
 * @property editActions High-level text navigation and editing actions triggered during this frame.
 * @property secondaryPointerDown True if the secondary pointer (e.g. right mouse button) is currently pressed down.
 * @property pointerPressed True if a primary pointer press edge occurred during this frame.
 * @property pointerReleased True if a primary pointer release edge occurred during this frame.
 * @property imeComposition Active uncommitted IME pre-edit composition text, or `null` if none.
 * @property imeCommit Finalized text string committed by an IME during this frame, or `null` if none.
 * @property buttonsDown Set of all pointer buttons currently held down.
 * @property buttonsPressed Set of pointer buttons pressed down during this frame.
 * @property buttonsReleased Set of pointer buttons released during this frame.
 * @property scrollSource Hardware source driving scroll deltas for this frame.
 * @property clipboardCommands Copy and cut requests made during this frame, in order.
 * @property touches Every finger on a touch screen this frame, including one that lifted during it.
 * @property pointerFromTouch True while the primary pointer follows a finger rather than a mouse.
 * @property pinch This frame's trackpad pinch, or `null` if there was none; see [PinchGesture].
 * @property gamepadButtonsDown Controller buttons currently held, for a host that reads a controller.
 * @property gamepadButtonsPressed Controller buttons pressed down during this frame.
 * @property gamepadButtonsReleased Controller buttons released during this frame.
 *
 * It is an [ActionInputSource], so [InputActions] can read a frame straight from it.
 */
data class InputSnapshot(
    val pointerX: Float,
    val pointerY: Float,
    val pointerDown: Boolean,
    val scrollDeltaX: Float,
    val scrollDeltaY: Float,
    val keysDown: Set<Key>,
    /** Went down this frame (in [keysDown] now, absent from the previous frame's). */
    val keysPressed: Set<Key>,
    /** Went up this frame (in the previous frame's [keysDown], absent now). */
    val keysReleased: Set<Key>,
    val typedText: String,
    val editActions: List<TextEditAction>,
    val secondaryPointerDown: Boolean = false,
    /** A press happened this frame. A press released before this snapshot -- a tap -- shows
     * here with [pointerDown] true, and its release in the next snapshot. See [Input.updateSnapshot]. */
    val pointerPressed: Boolean = false,
    /** A release happened this frame: a press released here, or a tap from the frame before. */
    val pointerReleased: Boolean = false,
    val imeComposition: ImeComposition? = null,
    val imeCommit: String? = null,
    /** Every pointer button currently held. */
    val buttonsDown: Set<PointerButton> = emptySet(),
    /** Went down this frame (in [buttonsDown] now, absent from the previous frame's). */
    val buttonsPressed: Set<PointerButton> = emptySet(),
    /** Went up this frame (in the previous frame's [buttonsDown], absent now). */
    val buttonsReleased: Set<PointerButton> = emptySet(),
    /** What sent [scrollDeltaX]/[scrollDeltaY], when the platform can tell. */
    val scrollSource: ScrollSource = ScrollSource.Unknown,
    val clipboardCommands: List<ClipboardCommand> = emptyList(),
    val touches: List<TouchPoint> = emptyList(),
    val pointerFromTouch: Boolean = false,
    val pinch: PinchGesture? = null,
    /** Every controller button currently held. */
    val gamepadButtonsDown: Set<GamepadButton> = emptySet(),
    /** Went down this frame (in [gamepadButtonsDown] now, absent from the previous frame's). */
    val gamepadButtonsPressed: Set<GamepadButton> = emptySet(),
    /** Went up this frame (in the previous frame's [gamepadButtonsDown], absent now). */
    val gamepadButtonsReleased: Set<GamepadButton> = emptySet(),
) : ActionInputSource {
    /**
     * True while two or more fingers touch the screen: a pinch, which a camera zooms by [pinch] and
     * must not also read as a drag of the primary pointer, which the first finger still drives.
     */
    val isMultiTouch: Boolean
        get() {
            var down = 0
            for (index in touches.indices) if (touches[index].down && ++down == 2) return true
            return false
        }

    /** True if the specified pointer [button] is currently held down. */
    override fun isDown(button: PointerButton): Boolean = button in buttonsDown

    /** True if the specified pointer [button] was pressed down during this frame. */
    override fun wasPressed(button: PointerButton): Boolean = button in buttonsPressed

    /** True if the specified pointer [button] was released during this frame. */
    fun wasReleased(button: PointerButton): Boolean = button in buttonsReleased

    /** True if controller [button] is currently held down. */
    override fun isDown(button: GamepadButton): Boolean = button in gamepadButtonsDown

    /** True if controller [button] was pressed down during this frame. */
    override fun wasPressed(button: GamepadButton): Boolean = button in gamepadButtonsPressed

    /** True if controller [button] was released during this frame. */
    fun wasReleased(button: GamepadButton): Boolean = button in gamepadButtonsReleased

    /** True if the specified [key] is currently held down. */
    override fun isDown(key: Key): Boolean = key in keysDown

    /** True if the specified [key] was pressed down during this frame. */
    override fun wasPressed(key: Key): Boolean = key in keysPressed
}

/**
 * Accumulator for polled input state.
 *
 * One instance per game session. Decoupled from global state. Safe to mutate from a platform's UI
 * or event thread (such as Android's `onTouchEvent` / `onKeyDown`) concurrently with
 * [updateSnapshot] on a dedicated render thread.
 */
class Input {
    internal val lock = InputLock()

    /** Runs [action] under [lock] so multi-pointer platform events commit atomically. */
    internal inline fun <T> withLock(action: () -> T): T = lock.withLock(action)

    private val keysDown = mutableSetOf<Key>()
    private val typedText = StringBuilder()
    private val pendingEditActions = mutableListOf<TextEditAction>()
    private val pendingClipboardCommands = mutableListOf<ClipboardCommand>()
    private var imeComposition: ImeComposition? = null
    private var pendingImeCommit: String? = null

    private var pointerDownState: Boolean = false
    private var pointerXState: Float = 0f
    private var pointerYState: Float = 0f
    private var scrollDeltaXState: Float = 0f
    private var scrollDeltaYState: Float = 0f
    private var scrollSourceState: ScrollSource = ScrollSource.Unknown

    /** True if the primary pointer is currently pressed down. */
    var pointerDown: Boolean
        get() = lock.withLock { pointerDownState }
        private set(value) {
            pointerDownState = value
        }

    /** Current horizontal coordinate of the primary pointer in pixels. */
    var pointerX: Float
        get() = lock.withLock { pointerXState }
        private set(value) {
            pointerXState = value
        }

    /** Current vertical coordinate of the primary pointer in pixels. */
    var pointerY: Float
        get() = lock.withLock { pointerYState }
        private set(value) {
            pointerYState = value
        }

    /** Horizontal scroll delta accumulated since the last snapshot. */
    var scrollDeltaX: Float
        get() = lock.withLock { scrollDeltaXState }
        set(value) {
            lock.withLock { scrollDeltaXState = value }
        }

    /** Vertical scroll delta accumulated since the last snapshot. */
    var scrollDeltaY: Float
        get() = lock.withLock { scrollDeltaYState }
        set(value) {
            lock.withLock { scrollDeltaYState = value }
        }

    /** Set by a bridge that can tell a trackpad from a wheel; cleared each snapshot like the deltas. */
    var scrollSource: ScrollSource
        get() = lock.withLock { scrollSourceState }
        set(value) {
            lock.withLock { scrollSourceState = value }
        }

    // The pinch since the last snapshot: its steps multiplied, about the latest focus. A scale of
    // exactly 1 is no pinch, which is what keeps a snapshot's pinch null on the frames without one.
    private var pendingPinchScale = 1f
    private var pendingPinchX = 0f
    private var pendingPinchY = 0f

    /** Derives a pinch from two fingers for a bridge whose platform reports none, such as Android's. */
    internal val touchPinch = TouchPinch()

    /**
     * Adds one step of a trackpad pinch: zoom by the factor [scale] about ([focusX], [focusY]), in the
     * same pixels as [setPointer]. Steps that land before the next snapshot multiply into one
     * [PinchGesture], about the latest focus. A [scale] that is not finite and positive is dropped.
     */
    fun addPinch(scale: Float, focusX: Float, focusY: Float) {
        if (!scale.isFinite() || scale <= 0f) return
        lock.withLock {
            pendingPinchScale *= scale
            pendingPinchX = focusX
            pendingPinchY = focusY
        }
    }

    /** The pinch since the last snapshot, or `null` for none, and starts the next frame without one. */
    private fun takePinch(): PinchGesture? {
        if (pendingPinchScale == 1f) return null
        return PinchGesture(pendingPinchScale, pendingPinchX, pendingPinchY).also { pendingPinchScale = 1f }
    }

    // Accumulated (OR'd), not overwritten, so a down+up pair landing within one frame
    // interval -- a fast tap, a trackpad tap, any synthetic/automation click -- still
    // latches both edges instead of the second event silently erasing the first. Cleared
    // in updateSnapshot(), same lifecycle as pendingEditActions/typedText below.
    private var pendingPointerPressed = false
    private var pendingPointerReleased = false

    // A press released before the snapshot that would have seen it was shown held in the last
    // snapshot, so this one owes its release. See updateSnapshot().
    private var releaseOwed = false

    /** Set by the UI pass to signal focus to platform bridges (e.g. soft keyboard). */
    @Volatile
    var textInputFocused: Boolean = false

    /**
     * Set by the UI pass when the focused field masks its text, so a platform bridge can tell the
     * IME it is editing a password and the keyboard neither learns nor suggests what is typed.
     *
     * Meaningful only while [textInputFocused] is true. A bridge whose platform has no such hint
     * ignores it; the field still masks what it draws either way.
     */
    @Volatile
    var textInputPassword: Boolean = false

    /**
     * Whether a platform's keyboard may replace the app with its full-screen extract editor while a
     * text field has focus, as Android's does in landscape. Off by default, so the app stays drawn
     * above the keyboard; a host that wants the extract editor sets it.
     *
     * Read when the keyboard connects to a field, so a change reaches it the next time one gains
     * focus. A bridge whose platform has no extract editor ignores it.
     */
    @Volatile
    var textInputExtractEditor: Boolean = false

    private var clipboardWriteState: String? = null

    /**
     * Text the UI answered a [ClipboardCommand] with, waiting for the platform bridge to put it on
     * the system clipboard. Set by the UI pass; a bridge takes it with [takeClipboardWrite].
     */
    var clipboardWrite: String?
        get() = lock.withLock { clipboardWriteState }
        set(value) {
            lock.withLock { clipboardWriteState = value }
        }

    /** Returns the pending [clipboardWrite] and clears it, so each answer is written once. */
    fun takeClipboardWrite(): String? = lock.withLock {
        clipboardWriteState.also { clipboardWriteState = null }
    }

    /** The stable hardware state for the current frame. Updated via [updateSnapshot]. */
    @Volatile
    var currentSnapshot: InputSnapshot = InputSnapshot(
        pointerX = -1f,
        pointerY = -1f,
        pointerDown = false,
        scrollDeltaX = 0f,
        scrollDeltaY = 0f,
        keysDown = emptySet(),
        keysPressed = emptySet(),
        keysReleased = emptySet(),
        typedText = "",
        editActions = emptyList(),
    )
        private set

    /** Captures the current state into an immutable snapshot and prepares the
     * accumulator for the next frame. */
    fun updateSnapshot(): InputSnapshot = lock.withLock {
        val previousKeysDown = currentSnapshot.keysDown
        val previousButtonsDown = currentSnapshot.buttonsDown
        val previousGamepadDown = currentSnapshot.gamepadButtonsDown
        // The shared empty set on every frame without a controller button held, which is most of them.
        val heldGamepad = if (gamepadButtonsDown.isEmpty()) emptySet() else gamepadButtonsDown.toSet()
        val heldKeys = keysDown.toSet()
        // A press and release that both land between two snapshots -- a trackpad tap, a fast or
        // automated click -- shows as held in this snapshot and released in the next. Code that
        // reads only pointerDown or isDown(Primary) then sees the click, and a UI that captures on
        // press still takes it first. A press that comes while that release is owed joins the
        // first: two clicks inside two frames read as one.
        val owed = releaseOwed
        val tap = !owed && pendingPointerPressed && !pointerDownState
        releaseOwed = tap
        val shownButtons = if (tap) heldButtons + PointerButton.Primary else heldButtons.toSet()
        val snapshot = InputSnapshot(
            pointerX = pointerXState,
            pointerY = pointerYState,
            pointerDown = pointerDownState || tap,
            scrollDeltaX = scrollDeltaXState,
            scrollDeltaY = scrollDeltaYState,
            keysDown = heldKeys,
            keysPressed = heldKeys - previousKeysDown,
            keysReleased = previousKeysDown - heldKeys,
            typedText = typedText.toString(),
            imeComposition = imeComposition,
            imeCommit = pendingImeCommit,
            editActions = pendingEditActions.toList(),
            secondaryPointerDown = secondaryPointerDownState,
            pointerPressed = pendingPointerPressed && !owed,
            pointerReleased = if (owed) !pointerDownState else pendingPointerReleased && !tap,
            buttonsDown = shownButtons,
            buttonsPressed = shownButtons - previousButtonsDown,
            buttonsReleased = previousButtonsDown - shownButtons,
            scrollSource = scrollSourceState,
            // The shared empty list on the frames without one, which is nearly all of them.
            clipboardCommands = pendingClipboardCommands.takeIf { it.isNotEmpty() }?.toList() ?: emptyList(),
            touches = if (fingers.isEmpty()) emptyList() else fingers.values.map(Finger::snapshot),
            pointerFromTouch = pointerFromTouch,
            pinch = takePinch(),
            gamepadButtonsDown = heldGamepad,
            gamepadButtonsPressed = if (heldGamepad.isEmpty()) emptySet() else heldGamepad - previousGamepadDown,
            gamepadButtonsReleased = if (previousGamepadDown.isEmpty()) emptySet() else previousGamepadDown - heldGamepad,
        )
        currentSnapshot = snapshot
        resetTransientState()
        snapshot
    }

    /** Clears one-frame accumulators and advances finger edges after a snapshot is captured. */
    private fun resetTransientState() {
        // A lifted finger shows in exactly one snapshot, released; the rest start the next frame clean.
        if (fingers.isNotEmpty()) {
            val iterator = fingers.values.iterator()
            while (iterator.hasNext()) {
                val finger = iterator.next()
                if (!finger.down) {
                    iterator.remove()
                } else {
                    finger.pressed = false
                    finger.released = false
                }
            }
        }
        scrollDeltaXState = 0f
        scrollDeltaYState = 0f
        scrollSourceState = ScrollSource.Unknown
        typedText.clear()
        pendingEditActions.clear()
        pendingClipboardCommands.clear()
        pendingImeCommit = null
        pendingPointerPressed = false
        pendingPointerReleased = false
    }

    /** Legacy support or internal use. Prefer [updateSnapshot]. */
    fun snapshot(): InputSnapshot = updateSnapshot()

    /** Checks whether the specified [key] is currently held down. */
    fun isKeyDown(key: Key): Boolean = lock.withLock { keysDown.contains(key) }

    /** Appends typed character [text] to the current frame accumulator. */
    fun pushTypedText(text: String) {
        lock.withLock { typedText.append(text) }
    }

    /** Updates visible IME pre-edit text without adding it to [typedText]. */
    fun setImeComposition(composition: ImeComposition?) {
        lock.withLock { imeComposition = composition }
    }

    /** Finalizes IME text once and clears the persistent pre-edit range. */
    fun commitImeText(text: String) {
        lock.withLock {
            imeComposition = null
            pendingImeCommit = text
        }
    }

    /** Appends a text [action] command to the current frame accumulator. */
    fun pushEditAction(action: TextEditAction) {
        lock.withLock { pendingEditActions.add(action) }
    }

    /** Appends a clipboard [command] for the focused field to answer this frame. */
    fun pushClipboardCommand(command: ClipboardCommand) {
        lock.withLock { pendingClipboardCommands.add(command) }
    }

    /** Updates the held state of the specified physical [key]. */
    fun setKeyDown(key: Key, down: Boolean) {
        lock.withLock {
            if (down) keysDown.add(key) else keysDown.remove(key)
        }
    }

    private val heldButtons = mutableSetOf<PointerButton>()

    private var secondaryPointerDownState: Boolean = false

    /** True if the secondary pointer (right mouse button) is currently pressed down. */
    var secondaryPointerDown: Boolean
        get() = lock.withLock { secondaryPointerDownState }
        private set(value) {
            secondaryPointerDownState = value
        }

    /** Updates the pressed state of the secondary pointer. */
    fun setSecondaryPointer(down: Boolean) {
        lock.withLock {
            secondaryPointerDownState = down
            setButtonLocked(PointerButton.Secondary, down)
        }
    }

    /** Updates the pressed state and pixel position ([x], [y]) of the primary pointer. */
    fun setPointer(down: Boolean, x: Float, y: Float) {
        lock.withLock {
            pointerFromTouch = false
            movePointer(down, x, y)
        }
    }

    private val fingers = LinkedHashMap<Long, Finger>()
    private var primaryFinger: Long? = null
    private var pointerFromTouch = false

    /**
     * Moves, puts down or lifts the finger [id] at pixel position ([x], [y]). A platform reports
     * every finger it tracks, each under an id that stays the same while that finger is down.
     *
     * A finger that touches down while the primary pointer is free also drives it until that finger
     * lifts, so code that reads only [pointerDown]/[pointerX]/[pointerY] keeps working on a touch
     * screen. A finger already down never takes it over: the pointer would jump between them.
     */
    fun setTouch(id: Long, x: Float, y: Float, down: Boolean) {
        lock.withLock {
            val finger = fingers.getOrPut(id) { Finger(id) }
            val touchedDown = down && !finger.down
            if (touchedDown) finger.pressed = true
            if (!down && finger.down) finger.released = true
            finger.x = x
            finger.y = y
            finger.down = down
            if (touchedDown && primaryFinger == null && !pointerDownState) primaryFinger = id
            if (primaryFinger == id) {
                pointerFromTouch = true
                movePointer(down, x, y)
                if (!down) primaryFinger = null
            }
        }
    }

    /** Steps [pinch] from the first two fingers down, in the order they touched down; see [TouchPinch.update]. */
    internal fun stepTouchPinch(pinch: TouchPinch) {
        lock.withLock {
            var first: Finger? = null
            for (finger in fingers.values) {
                if (!finger.down) continue
                if (first == null) {
                    first = finger
                } else {
                    pinch.track(this, first.id, first.x, first.y, finger.id, finger.x, finger.y)
                    return
                }
            }
            pinch.end()
        }
    }

    private class Finger(val id: Long) {
        var x = 0f
        var y = 0f
        var down = false
        var pressed = false
        var released = false

        fun snapshot() = TouchPoint(id, x, y, down, pressed, released)
    }

    private fun movePointer(down: Boolean, x: Float, y: Float) {
        if (down && !pointerDownState) pendingPointerPressed = true
        if (!down && pointerDownState) pendingPointerReleased = true
        pointerDownState = down
        pointerXState = x
        pointerYState = y
        setButtonLocked(PointerButton.Primary, down)
    }

    private fun setButtonLocked(button: PointerButton, down: Boolean) {
        if (down) heldButtons.add(button) else heldButtons.remove(button)
    }

    /**
     * Holds or releases one button.
     *
     * The dedicated `pointerDown`/`secondaryPointerDown` fields are kept in step by
     * [setPointer]/[setSecondaryPointer] rather than derived from this set, so a bridge that only
     * knows those two keeps working unchanged and one that knows more can call this directly.
     */
    fun setButton(button: PointerButton, down: Boolean) {
        lock.withLock { setButtonLocked(button, down) }
    }

    private val gamepadButtonsDown = mutableSetOf<GamepadButton>()

    /**
     * Holds or releases one controller button, for a host that reads a controller. One controller
     * is read: a host with several feeds the one that plays.
     */
    fun setGamepadButton(button: GamepadButton, down: Boolean) {
        lock.withLock {
            if (down) gamepadButtonsDown.add(button) else gamepadButtonsDown.remove(button)
        }
    }

    /** Clears all held controller buttons atomically. */
    internal fun clearGamepadButtons() {
        lock.withLock { gamepadButtonsDown.clear() }
    }

    /** Clears all held physical keys from the accumulator. */
    fun clearKeys() {
        lock.withLock { keysDown.clear() }
    }
}

/**
 * One finger on a touch screen, as of a frame's [InputSnapshot].
 *
 * @property id Stays the same while the finger is down; a later touch may reuse a lifted finger's id.
 * @property x Horizontal position in screen pixels.
 * @property y Vertical position in screen pixels.
 * @property down True while the finger touches the screen.
 * @property pressed It touched down during this frame.
 * @property released It lifted during this frame; this is the last snapshot it appears in.
 */
data class TouchPoint(
    val id: Long,
    val x: Float,
    val y: Float,
    val down: Boolean,
    val pressed: Boolean = false,
    val released: Boolean = false,
)
