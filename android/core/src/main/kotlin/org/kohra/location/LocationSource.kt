package org.kohra.location

import org.kohra.model.Fix

/** Where fixes come from: the phone's fused GPS, or a replayed trace feeding the same pipeline. */
interface LocationSource {
    fun start(onFix: (Fix) -> Unit)
    fun stop()
}
