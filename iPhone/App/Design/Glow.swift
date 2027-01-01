import SwiftUI

/// Three large lights that drift slowly behind Home, in the colors of the mode. Core Animation moves them by itself,
/// so they cost the app nothing. They rest while something else is on screen, with Reduce Motion and in Low Power Mode.
final class GlowView: UIView {
    private let lights = [CAGradientLayer(), CAGradientLayer(), CAGradientLayer()], grain = CALayer()
    /// Only this layer is ever stopped. On a stopped view, turning the phone would never finish, and iOS would ignore every touch.
    private let sky = CALayer()
    private static let side: CGFloat = 640
    /// Seconds for one way, and how far.
    private static let ways: [(Double, CGPoint)] = [(19, CGPoint(x: 170, y: 90)), (23, CGPoint(x: -150, y: 120)), (27, CGPoint(x: 190, y: -110))]
    private var colors: [Int] = []

    /// Home shows it fully. Files and Settings show it faintly and at rest.
    var faint = false { didSet { if faint != oldValue { UIView.animate(withDuration: 0.6) { self.alpha = self.faint ? 0.3 : 1 }; rest() } } }
    var covered = false { didSet { if covered != oldValue { rest() } } }

    /// The tour chooses the colors itself, and its light is stronger. Otherwise they follow Sukut.
    var own: [Int]? { didSet { backgroundColor = Theme.rgb(0x0A0F1D); recolor() } }
    /// Nothing means that Sukut is off.
    static func colors(_ mode: PageFilter.Mode?) -> [Int] {
        switch mode {
        case nil: [0x5B6470, 0x434A56, 0x58606A]
        case .music: [0x2FA8FF, 0x5B5BF0, 0x1FD1B2]
        case .custom: [0x1FC98B, 0x1E8FD6, 0xA5D94A]
        case .strict: [0x8E62FF, 0xD44FC4, 0x4A7DFF]
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        clipsToBounds = true
        backgroundColor = Theme.page
        for light in lights {
            light.type = .radial
            light.startPoint = CGPoint(x: 0.5, y: 0.5)
            light.endPoint = CGPoint(x: 1, y: 1)
            light.locations = [0, 0.38, 0.7, 1]
            light.bounds = CGRect(x: 0, y: 0, width: Self.side, height: Self.side)
            sky.addSublayer(light)
        }
        layer.addSublayer(sky)
        // Fine grain hides the steps between soft colors.
        grain.contents = nil
        grain.backgroundColor = Self.noise.map { UIColor(patternImage: $0).cgColor }
        grain.opacity = 0.05
        layer.addSublayer(grain)
        registerForTraitChanges([UITraitUserInterfaceStyle.self]) { (view: GlowView, _) in view.paint(animated: false) }
        for name in [UIApplication.didEnterBackgroundNotification, UIApplication.willEnterForegroundNotification, UIAccessibility.reduceMotionStatusDidChangeNotification, .NSProcessInfoPowerStateDidChange] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] note in
                let left = note.name == UIApplication.didEnterBackgroundNotification
                MainActor.assumeIsolated { self?.away = left; self?.drift() }
            }
        }
        follow()
    }
    required init?(coder: NSCoder) { nil }
    private var away = false

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        let half = Self.side / 2
        sky.frame = bounds
        lights[0].position = CGPoint(x: -230 + half, y: -250 + half)
        lights[1].position = CGPoint(x: bounds.width + 300 - half, y: 210 + half)
        lights[2].position = CGPoint(x: -220 + half, y: bounds.height + 300 - half)
        grain.frame = bounds
        CATransaction.commit()
    }
    override func didMoveToWindow() { super.didMoveToWindow(); drift() }

    private func follow() {
        withObservationTracking { _ = (Sukut.shared.mode, Sukut.shared.isOn) } onChange: { [weak self] in Task { @MainActor in self?.follow() } }
        recolor()
    }
    private func recolor() {
        let new = own ?? Self.colors(Sukut.shared.isOn ? Sukut.shared.mode : nil)
        guard new != colors else { return }
        let first = colors.isEmpty
        colors = new
        paint(animated: !first)
    }
    private func paint(animated: Bool) {
        let dark = traitCollection.userInterfaceStyle == .dark, off = own != nil || Sukut.shared.isOn ? 1 : 0.7
        let strengths = own != nil ? [0.8, 0.72, 0.56] : dark ? [0.62, 0.58, 0.46] : [0.48, 0.36, 0.40]
        for (i, light) in lights.enumerated() {
            let color = Theme.rgb(colors[i]), shades = [1, 0.55, 0.16, 0].map { color.withAlphaComponent(strengths[i] * off * $0).cgColor }
            if animated {
                let change = CABasicAnimation(keyPath: "colors")
                change.fromValue = light.presentation()?.colors ?? light.colors
                change.toValue = shades
                change.duration = 1.1
                light.add(change, forKey: "colors")
            }
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            light.colors = shades
            CATransaction.commit()
        }
    }

    private var still: Bool { UIAccessibility.isReduceMotionEnabled || ProcessInfo.processInfo.isLowPowerModeEnabled }
    /// iOS removes the movement when the app leaves the screen, so it is added again.
    private func drift() {
        lights.forEach { $0.removeAnimation(forKey: "drift") }
        guard window != nil, !still, !away else { return }
        for (light, way) in zip(lights, Self.ways) {
            let move = CABasicAnimation(keyPath: "transform.translation")
            move.fromValue = NSValue(cgSize: .zero)
            move.toValue = NSValue(cgSize: CGSize(width: way.1.x, height: way.1.y))
            move.duration = way.0
            move.autoreverses = true
            move.repeatCount = .infinity
            move.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
            light.add(move, forKey: "drift")
        }
        sky.speed = 1
        sky.timeOffset = 0
        sky.beginTime = 0
        rest()
    }
    /// Stops every light where it is, and lets it go on from there.
    private func rest() {
        let resting = faint || covered
        if resting, sky.speed != 0 {
            let now = sky.convertTime(CACurrentMediaTime(), from: nil)
            sky.speed = 0
            sky.timeOffset = now
        } else if !resting, sky.speed == 0 {
            let since = sky.timeOffset
            sky.speed = 1
            sky.timeOffset = 0
            sky.beginTime = 0
            sky.beginTime = sky.convertTime(CACurrentMediaTime(), from: nil) - since
        }
    }

    private static let noise: UIImage? = {
        let side = 128
        var pixels = [UInt8](repeating: 0, count: side * side)
        for i in pixels.indices { pixels[i] = .random(in: 0...255) }
        guard let place = CGContext(data: &pixels, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        return place.makeImage().map { UIImage(cgImage: $0, scale: 2, orientation: .up) }
    }()
}
