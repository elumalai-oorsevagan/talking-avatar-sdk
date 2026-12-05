@file:JvmName("AvatarViews")

package io.github.elumalaioorsevagan.talkingavatar.ui

import android.app.Activity
import android.content.Context
import android.view.ViewGroup
import androidx.core.view.children
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager

/**
 * Creates a floating avatar view bound to this manager. Add it to an overlay-capable parent
 * (`FrameLayout`, `CoordinatorLayout`, `ConstraintLayout`, `RelativeLayout`).
 *
 * @param context an Activity (or themed) context; the view lives as long as its parent
 */
public fun AvatarManager.createAvatarView(
    context: Context,
    style: AvatarViewStyle = AvatarViewStyle.Transparent,
): FloatingAvatarView = FloatingAvatarView(context, this).also { it.style = style }

/**
 * Adds the floating avatar on top of [activity]'s content (`android.R.id.content`).
 * Returns the existing avatar for this manager if one is already attached there.
 * Call it from `onCreate` after `setContentView`; it's safe on every recreation.
 */
public fun AvatarManager.attachTo(
    activity: Activity,
    style: AvatarViewStyle = AvatarViewStyle.Transparent,
): FloatingAvatarView = attachTo(activity.findViewById<ViewGroup>(android.R.id.content), style)

/** Adds the floating avatar as the top child of [container], or returns the existing one. */
public fun AvatarManager.attachTo(
    container: ViewGroup,
    style: AvatarViewStyle = AvatarViewStyle.Transparent,
): FloatingAvatarView {
    container.children.filterIsInstance<FloatingAvatarView>().firstOrNull { it.manager === this }?.let { return it }
    return createAvatarView(container.context, style).also { container.addView(it) }
}

/** Removes every floating avatar view of this manager from [container]. */
public fun AvatarManager.detachFrom(container: ViewGroup) {
    container.children.filterIsInstance<FloatingAvatarView>().filter { it.manager === this }.toList()
        .forEach(container::removeView)
}
