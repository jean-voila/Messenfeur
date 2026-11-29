import AVFoundation
import SwiftUI
import UIKit

/// A native zoom surface shared by still images and the video layer.
struct InstagramZoomCanvas: UIViewRepresentable {
    enum Media {
        case image(UIImage)
        case video(AVPlayer)
    }

    let media: Media
    let zoomRequest: Int
    @Binding var zoomed: Bool

    func makeUIView(context: Context) -> ZoomScrollView {
        ZoomScrollView()
    }

    func updateUIView(_ view: ZoomScrollView, context: Context) {
        view.setMedia(media)
        let binding = $zoomed
        view.onZoom = { enlarged in
            if binding.wrappedValue != enlarged { binding.wrappedValue = enlarged }
        }
        if view.zoomRequest != zoomRequest {
            view.zoomRequest = zoomRequest
            view.toggleZoom(at: nil)
        }
    }

    final class ZoomScrollView: UIScrollView, UIScrollViewDelegate {
        var zoomRequest = 0
        var onZoom: ((Bool) -> Void)?

        private let mediaView = MediaView()
        private var viewportSize = CGSize.zero
        private var reportedZoom = false

        init() {
            super.init(frame: .zero)
            delegate = self
            minimumZoomScale = 1
            maximumZoomScale = 4
            showsHorizontalScrollIndicator = false
            showsVerticalScrollIndicator = false
            contentInsetAdjustmentBehavior = .never
            panGestureRecognizer.isEnabled = false
            addSubview(mediaView)

            let tap = UITapGestureRecognizer(target: self, action: #selector(doubleTap(_:)))
            tap.numberOfTapsRequired = 2
            addGestureRecognizer(tap)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) { fatalError() }

        override func layoutSubviews() {
            super.layoutSubviews()
            guard bounds.size != viewportSize, bounds.width > 0, bounds.height > 0 else { return }
            viewportSize = bounds.size
            setZoomScale(1, animated: false)
            mediaView.frame = CGRect(origin: .zero, size: viewportSize)
            contentSize = viewportSize
        }

        func setMedia(_ media: Media) {
            switch media {
            case .image(let image):
                if mediaView.photo.image !== image { mediaView.photo.image = image }
                mediaView.video.player = nil
            case .video(let player):
                mediaView.photo.image = nil
                if mediaView.video.player !== player { mediaView.video.player = player }
            }
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? { mediaView }

        func scrollViewDidZoom(_ scrollView: UIScrollView) {
            let enlarged = zoomScale > 1.01
            if panGestureRecognizer.isEnabled != enlarged { panGestureRecognizer.isEnabled = enlarged }
            if reportedZoom != enlarged {
                reportedZoom = enlarged
                // UIKit can call the delegate while SwiftUI is laying out its representable.
                DispatchQueue.main.async { [weak self] in
                    guard let self else { return }
                    self.onZoom?(self.reportedZoom)
                }
            }
        }

        func toggleZoom(at point: CGPoint?) {
            guard viewportSize.width > 0, viewportSize.height > 0 else { return }
            let animated = !UIAccessibility.isReduceMotionEnabled
            if zoomScale > 1.01 {
                setZoomScale(1, animated: animated)
            } else {
                let focal = point ?? CGPoint(x: viewportSize.width / 2, y: viewportSize.height / 2)
                let width = viewportSize.width / 2.5
                let height = viewportSize.height / 2.5
                zoom(to: CGRect(x: focal.x - width / 2, y: focal.y - height / 2, width: width, height: height), animated: animated)
            }
        }

        @objc private func doubleTap(_ gesture: UITapGestureRecognizer) {
            toggleZoom(at: gesture.location(in: mediaView))
        }
    }

    private final class MediaView: UIView {
        let photo = UIImageView()
        let video = AVPlayerLayer()

        override init(frame: CGRect) {
            super.init(frame: frame)
            photo.contentMode = .scaleAspectFit
            addSubview(photo)
            video.videoGravity = .resizeAspect
            layer.addSublayer(video)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) { fatalError() }

        override func layoutSubviews() {
            super.layoutSubviews()
            photo.frame = bounds
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            video.frame = bounds
            CATransaction.commit()
        }
    }
}
