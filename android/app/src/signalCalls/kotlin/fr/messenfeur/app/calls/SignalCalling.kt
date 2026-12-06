package fr.messenfeur.app.calls

import android.content.Context
import fr.messenfeur.core.ffi.CallSignalRecord

internal object SignalCalling {
    const val available = true

    fun start(context: Context, accountId: String, peer: String, video: Boolean, name: String, avatar: String?) =
        CallActivity.call(context, accountId, peer, video, name, avatar)

    fun receive(context: Context, signal: CallSignalRecord) =
        SignalCalls.get(context).onSignal(signal)
}
