package com.aadebug.recorder

/**
 * What a tap on Stop or Mark audio cut feels and reads like, wherever it's tapped (app, widget,
 * notification): one label, one confirmation, one vibration pattern.
 */
object Feedback {
    const val MARK_AUDIO_CUT = "Mark audio cut"
    const val AUDIO_CUT_MARKED = "✓ Audio cut marked"
    const val FLASH_MS = 2_500L

    /** Vibration (ms off/on): two short pulses for a mark, one long one for a stop. */
    val MARKED_BUZZ = longArrayOf(0, 60, 90, 60)
    val STOPPED_BUZZ = longArrayOf(0, 250)
}
