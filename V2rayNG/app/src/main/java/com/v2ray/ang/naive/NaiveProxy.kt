package com.v2ray.ang.naive

import android.content.Context

/**
 * Façade for the NaiveProxy feature.
 *
 * Upstream files call only this object (see docs/naiveproxy/SEAMS.md) so the merge surface
 * stays minimal; all logic lives in this package. NaiveProxy runs as a separate native
 * process (Chromium network stack) that Xray reaches through a local SOCKS hop.
 */
object NaiveProxy {

    /** Start the naive companion process(es) staged by the current runtime config build. */
    fun startCompanion(context: Context) = NaiveProcess.start(context)

    /** Stop any running naive companion process(es). */
    fun stopCompanion() = NaiveProcess.stop()
}