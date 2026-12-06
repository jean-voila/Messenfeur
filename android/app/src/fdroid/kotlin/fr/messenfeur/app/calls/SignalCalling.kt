package fr.messenfeur.app.calls

import android.content.Context
import fr.messenfeur.core.ffi.CallSignalRecord

@Suppress("UNUSED_PARAMETER")
internal object SignalCalling {
    const val available = false

    fun start(context: Context, accountId: String, peer: String, video: Boolean, name: String, avatar: String?) =
        Unit

    fun receive(context: Context, signal: CallSignalRecord) =
        Unit
}
