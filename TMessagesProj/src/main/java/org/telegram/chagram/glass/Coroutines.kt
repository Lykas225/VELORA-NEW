package org.telegram.chagram.glass

import kotlinx.coroutines.android.awaitFrame as awaitChoreographerFrame

/** Android side of the catalog app's `expect fun awaitFrame()` (Kyant0/AndroidLiquidGlass). */
internal suspend fun awaitFrame() {
    awaitChoreographerFrame()
}
