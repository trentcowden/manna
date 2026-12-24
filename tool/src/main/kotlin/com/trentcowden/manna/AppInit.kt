package com.trentcowden.manna

import com.thelightphone.sdk.SealedLightContext
import com.trentcowden.manna.data.MannaDb
import com.trentcowden.manna.storage.MannaStore
import com.trentcowden.manna.sync.Sync

/**
 * One-time wiring of the process-wide pieces. There's no Application class in a Light tool,
 * so every screen calls this (cheap after the first time).
 */
object AppInit {
    fun init(context: SealedLightContext) {
        MannaStore.init(context.filesDir)
        Sync.init(MannaDb.get(context))
    }
}
