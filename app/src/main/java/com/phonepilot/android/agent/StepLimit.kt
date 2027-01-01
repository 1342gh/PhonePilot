package com.phonepilot.android.agent

/**
 * maxSteps == 0 disables the step limit. Int.MAX_VALUE is effectively unlimited for a run,
 * while the user can still stop it at any time.
 */
internal fun stepLimitOrUnlimited(maxSteps: Int): Int =
    if (maxSteps > 0) maxSteps else Int.MAX_VALUE
