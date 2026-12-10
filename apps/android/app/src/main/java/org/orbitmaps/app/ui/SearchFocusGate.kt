package org.orbitmaps.app.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the search box may take the keyboard focus on its own, around a
 * link opened from another app (a `geo:` link, a map web link, shared text).
 *
 * Out of touch mode (a phone used with a hardware keyboard or a D-pad, or any
 * key event before the app opens) Android gives the first focusable view the
 * focus as the window opens, and gives it back each time the focus is cleared.
 * In the browse screen that view is the search box: it would take the focus,
 * open the keyboard and its panel of saved places, and the panel would push
 * aside the place card the link was meant to show.
 *
 * So from the moment a link is opened until what it showed is gone (the map is
 * back to plain browsing) the box is closed to that default focus. It stays
 * open to the person: in touch mode (Android 9+) it can always take the focus,
 * and a press on it (a mouse click too, which leaves touch mode as it is), a
 * search key or the Search shortcut open it ([searchAsked]). A link that shows
 * nothing opens it again at once.
 */
class SearchFocusGate {
    private enum class Link { NONE, READING, SHOWN, ON_SCREEN }

    private var link = Link.NONE

    /** The last [browsing] report: the browse screen shows the bare map. */
    private var bare = true
    private val _open = MutableStateFlow(true)

    /** True when nothing from a link keeps the search box from taking the focus. */
    val open: StateFlow<Boolean> = _open.asStateFlow()

    /** A link from another app is being read (before its place, search or route is shown). */
    fun linkOpening() = set(Link.READING)

    /**
     * The link's place card, search or route is now on screen. When the screen was
     * already showing something (another card, a route) it is counted as on screen at
     * once; otherwise once the screen reports it is no longer bare.
     */
    fun linkShown() = set(if (bare) Link.SHOWN else Link.ON_SCREEN)

    /** The link showed nothing (no place in it, a message instead, or the question for a short link was declined). */
    fun linkShowedNothing() = set(Link.NONE)

    /** The person asked for search: a press on the box, a search key or the Search shortcut. */
    fun searchAsked() = set(Link.NONE)

    /**
     * Whether the browse screen shows the bare map (no card, route or query).
     * Once the link's result has been on screen, back to browsing opens the box again.
     */
    fun browsing(bare: Boolean) {
        this.bare = bare
        when {
            !bare && link == Link.SHOWN -> set(Link.ON_SCREEN)
            bare && link == Link.ON_SCREEN -> set(Link.NONE)
        }
    }

    /**
     * Whether the search box may take the focus now: when [open], and in touch mode on Android 9+
     * (API [sdk] ≥ 28), where the window gives no first focus and a cleared focus is not given back,
     * so only the person (a tap, TalkBack) can ask for it. Before Android 9 both happen in touch mode too.
     */
    fun mayFocus(inTouchMode: Boolean, sdk: Int): Boolean = _open.value || (inTouchMode && sdk >= TOUCH_MODE_KEEPS_FOCUS_SDK)

    private companion object {
        /** Android 9 (P): no default focus and no refocus after clearFocus() in touch mode. */
        const val TOUCH_MODE_KEEPS_FOCUS_SDK = 28
    }

    private fun set(next: Link) {
        link = next
        _open.value = next == Link.NONE
    }
}
