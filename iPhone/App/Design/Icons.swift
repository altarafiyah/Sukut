import SwiftUI

/// Draws the path text of Sukut's Android icons, so both apps share the same artwork. Knows M L H V C Q S Z, large and small.
struct VectorShape: Shape {
    private let path: Path, box: CGRect
    /// Letters and Sukut's own icons look the same in Arabic and English.
    var layoutDirectionBehavior: LayoutDirectionBehavior { .fixed }

    init(_ text: String, box: CGRect = CGRect(x: 0, y: 0, width: 24, height: 24)) { path = Self.read(text); self.box = box }

    func path(in rect: CGRect) -> Path {
        let scale = min(rect.width / box.width, rect.height / box.height)
        return path.applying(CGAffineTransform(translationX: rect.midX - box.midX * scale, y: rect.midY - box.midY * scale).scaledBy(x: scale, y: scale))
    }

    private static func read(_ text: String) -> Path {
        var path = Path(), at = CGPoint.zero, begin = CGPoint.zero, bend: CGPoint?
        for part in text.matches(of: /([A-Za-z])([^A-Za-z]*)/) {
            let letter = part.1.uppercased(), small = part.1 != letter.prefix(1), n = part.2.matches(of: /-?(\d+\.?\d*|\.\d+)/).compactMap { Double($0.0) }
            func point(_ i: Int) -> CGPoint { small ? CGPoint(x: at.x + n[i], y: at.y + n[i + 1]) : CGPoint(x: n[i], y: n[i + 1]) }
            var next: CGPoint?
            switch letter {
            case "M": for i in stride(from: 0, to: n.count - 1, by: 2) { let p = point(i); if i == 0 { path.move(to: p); begin = p } else { path.addLine(to: p) }; at = p }
            case "L": for i in stride(from: 0, to: n.count - 1, by: 2) { at = point(i); path.addLine(to: at) }
            case "H": for x in n { at.x = small ? at.x + x : x; path.addLine(to: at) }
            case "V": for y in n { at.y = small ? at.y + y : y; path.addLine(to: at) }
            case "C": for i in stride(from: 0, to: n.count - 5, by: 6) { let a = point(i), b = point(i + 2), p = point(i + 4); path.addCurve(to: p, control1: a, control2: b); next = b; at = p }
            case "S": for i in stride(from: 0, to: n.count - 3, by: 4) {
                let a = (next ?? bend).map { CGPoint(x: 2 * at.x - $0.x, y: 2 * at.y - $0.y) } ?? at, b = point(i), p = point(i + 2)
                path.addCurve(to: p, control1: a, control2: b); next = b; at = p }
            case "Q": for i in stride(from: 0, to: n.count - 3, by: 4) { let a = point(i), p = point(i + 2); path.addQuadCurve(to: p, control: a); at = p }
            case "Z": path.closeSubpath(); at = begin
            default: break
            }
            bend = next
        }
        return path
    }
}

/// The letter س, as in the Android tile.
struct Seen: View {
    static let shape = VectorShape("M4.8,7.86 C2.9,8.4 1.8,10.11 1.6,11.91 C1,14.88 3.5,16.95 7.4,16.95 C10.6,16.95 12.1,15.51 12.9,13.35 C14.2,14.34 16.1,14.34 17.6,13.08 C19.3,14.7 21.7,14.43 22.3,12.63 C22.9,11.28 22.9,9.12 22.5,7.68 C22.3,6.87 21.7,6.6 21.1,6.78 C20.3,6.96 20.3,7.59 20.4,8.4 L20.4,9.93 C20.4,10.83 20.1,11.46 19.3,11.46 C18.2,11.46 17.9,10.65 17.9,9.66 L17.9,8.76 C17.9,7.95 17.4,7.68 16.8,7.68 C16.1,7.68 15.8,8.13 15.8,8.85 L15.8,9.75 C15.8,10.83 15.2,11.46 14.4,11.46 C13.5,11.46 13.1,10.74 13.1,9.75 L13.1,8.94 C13.1,8.13 12.7,7.77 12,7.77 C11.3,7.77 10.9,8.22 10.9,9.03 L10.9,10.83 C10.9,13.17 8.8,14.52 6.4,14.52 C4,14.52 2.9,13.62 3,12.09 C3.1,10.56 3.8,9.03 4.8,7.86 Z",
                                   box: CGRect(x: 1.4, y: 6.6, width: 21.4, height: 10.5))
    var body: some View { Self.shape.aspectRatio(21.4 / 10.5, contentMode: .fit) }
}

struct ModeIcon: View {
    private static let filter = VectorShape("M2,11V13 M6,7V17 M10,3V21 M14,8V16 M18,11V13 M22,12v0.1")
    private static let mix = VectorShape("M5,3V9 M5,14V21 M12,3V14 M12,19V21 M19,3V5 M19,10V21 M3,11H7 M10,16H14 M17,7H21")
    let mode: PageFilter.Mode
    var size: CGFloat = 26
    var body: some View {
        Group {
            switch mode {
            case .music: Self.filter.stroke(style: StrokeStyle(lineWidth: size * 0.079, lineCap: .round, lineJoin: .round))
            case .custom: Self.mix.stroke(style: StrokeStyle(lineWidth: size * 0.079, lineCap: .round, lineJoin: .round))
            case .strict: Image(systemName: "lock").resizable().aspectRatio(contentMode: .fit).fontWeight(.medium).padding(size * 0.04)
            }
        }.frame(width: size, height: size).accessibilityHidden(true)
    }
}

/// The five pillars. Their heights belong to the mode, and they move only while sound is being filtered or prepared.
struct Pillars: View {
    @Environment(\.accessibilityReduceMotion) private var still
    let mode: PageFilter.Mode
    var background = 0
    var state = SoundState.filtering

    static func heights(_ mode: PageFilter.Mode, background: Int) -> [Double] {
        switch mode {
        case .music: return [0.38, 0.70, 1, 0.70, 0.38]
        case .strict: return [0.16, 0.34, 1, 0.34, 0.16]
        case .custom:
            let edge = 0.19 + 0.49 * Double(background + 20) / 30
            return [edge, 1, 0.59, 1, edge]
        }
    }
    var body: some View {
        let moving = !still && (state == .waiting || state == .filtering)
        TimelineView(.animation(minimumInterval: 1 / 30, paused: !moving)) { time in
            Canvas { context, size in
                let heights = Self.heights(mode, background: background), t = time.date.timeIntervalSinceReferenceDate, thick = size.width * 0.112
                for i in 0..<5 {
                    let level = !moving ? heights[i] : state == .waiting ? 0.30 + 0.70 * abs(sin(t * 3.5 + Double(i) * 0.75))
                        : heights[i] * (0.86 + 0.14 * sin(t * 4.2 + Double(i) * 1.7))
                    let height = max(thick, size.height * level)
                    let bar = CGRect(x: size.width / 2 + Double(i - 2) * size.width * 0.211 - thick / 2, y: (size.height - height) / 2, width: thick, height: height)
                    context.fill(Path(roundedRect: bar, cornerRadius: thick / 2), with: .foreground)
                }
            }
        }.accessibilityHidden(true)
    }
}
