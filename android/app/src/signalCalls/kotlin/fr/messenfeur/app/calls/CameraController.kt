package fr.messenfeur.app.calls

import android.content.Context
import org.signal.ringrtc.CameraControl
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.CapturerObserver
import org.webrtc.EglBase
import org.webrtc.SurfaceTextureHelper

/** The phone's cameras for video calls: the front one first, and the switch to the back. */
class CameraController(private val context: Context, private val eglBase: EglBase) : CameraControl {
    private val enumerator = Camera2Enumerator(context)
    private val capturer: CameraVideoCapturer? = run {
        val names = enumerator.deviceNames
        val front = names.firstOrNull(enumerator::isFrontFacing) ?: names.firstOrNull()
        front?.let { enumerator.createCapturer(it, null) }
    }
    private var helper: SurfaceTextureHelper? = null
    private var capturing = false

    override fun hasCapturer(): Boolean = capturer != null

    override fun initCapturer(observer: CapturerObserver) {
        val capturer = capturer ?: return
        val helper = SurfaceTextureHelper.create("call-camera", eglBase.eglBaseContext).also { helper = it }
        capturer.initialize(helper, context, observer)
    }

    override fun setEnabled(enabled: Boolean) {
        val capturer = capturer ?: return
        if (enabled && !capturing) {
            capturer.startCapture(1280, 720, 30)
            capturing = true
        } else if (!enabled && capturing) {
            runCatching { capturer.stopCapture() }
            capturing = false
        }
    }

    override fun flip() {
        capturer?.switchCamera(null)
    }

    override fun setOrientation(orientation: Int?) = Unit

    fun release() {
        setEnabled(false)
        capturer?.dispose()
        helper?.dispose()
        helper = null
    }
}
