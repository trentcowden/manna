package com.trentcowden.mealie

import com.thelightphone.sdk.SealedLightContext
import com.trentcowden.mealie.data.MealieDb
import com.trentcowden.mealie.storage.MealieStore
import com.trentcowden.mealie.sync.Sync

/**
 * One-time wiring of the process-wide pieces. There's no Application class in a Light tool,
 * so every screen calls this (cheap after the first time).
 */
object AppInit {
    fun init(context: SealedLightContext) {
        MealieStore.init(context.filesDir)
        Sync.init(MealieDb.get(context))
    }
}
