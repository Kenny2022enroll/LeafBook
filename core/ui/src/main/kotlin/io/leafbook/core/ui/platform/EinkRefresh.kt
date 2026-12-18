package io.leafbook.core.ui.platform

import android.view.View

/**
 * Wipes the panel.
 *
 * An ink panel refreshes itself: it changes the pixels it is told to change and keeps the rest
 * of the last picture. That is what makes it fast and what makes it remember - the words of the
 * page before, and the band of a selection that was dragged away. Asking for the whole window
 * to be drawn again is what tells the panel to let go of the old picture and start from a clean
 * sheet.
 */
object EinkRefresh {
    /**
     * Asks the panel to redraw the whole window.
     *
     * The invalidation is posted, so that it happens after the frame that carries the new
     * picture has been drawn; asking the panel to start over before that would only make it
     * start over on the old picture.
     */
    fun requestFullRefresh(view: View) {
        view.post {
            val root = view.rootView
            if (root.width > 0 && root.height > 0) root.invalidate()
        }
    }
}
