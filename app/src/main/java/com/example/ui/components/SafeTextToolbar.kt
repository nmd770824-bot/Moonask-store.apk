package com.example.ui.components

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * Defensive wrapper around Compose [TextToolbar] to prevent Android 15/16 DecorView
 * "Destroying unexpected ActionMode instance of TYPE_FLOATING; ... Expected null" errors
 * when Compose requests duplicate hide() or overlapping showMenu() transitions.
 */
class SafeTextToolbar(
    private val delegate: TextToolbar
) : TextToolbar {
    @Volatile
    private var isHiding: Boolean = false

    override val status: TextToolbarStatus
        get() = runCatching { delegate.status }.getOrDefault(TextToolbarStatus.Hidden)

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        // Do NOT call delegate.hide() right before delegate.showMenu(): Android's FloatingActionMode
        // finishes asynchronously with an exit animation and triggers DecorView's
        // "Destroying unexpected ActionMode instance of TYPE_FLOATING" error if a new
        // ActionMode is started immediately afterward. AndroidTextToolbar updates in-place safely.
        runCatching {
            delegate.showMenu(
                rect = rect,
                onCopyRequested = onCopyRequested,
                onPasteRequested = onPasteRequested,
                onCutRequested = onCutRequested,
                onSelectAllRequested = onSelectAllRequested
            )
        }
    }

    override fun hide() {
        if (isHiding) return
        if (status == TextToolbarStatus.Shown) {
            isHiding = true
            try {
                runCatching { delegate.hide() }
            } finally {
                isHiding = false
            }
        }
    }
}
