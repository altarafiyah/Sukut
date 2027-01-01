import SwiftUI

/// The pictures in the tour, all drawn by the app: sample videos, sound, and how an ad breaks.
enum TourArt {
    static let music = Color(uiColor: Theme.rgb(0xFF6F9F)), voice = Color(uiColor: Theme.rgb(0xDDF4FF)), background = Color(uiColor: Theme.rgb(0x9FB8B4))

    /// Smooth random numbers that are always the same at the same place.
    static func noise(_ x: Double) -> Double {
        func at(_ i: Double) -> Double { let s = sin(i * 127.1 + 11.7) * 43758.5453; return s - s.rounded(.down) }
        let i = x.rounded(.down), f = x - i, k = f * f * (3 - 2 * f)
        return at(i) * (1 - k) + at(i + 1) * k
    }
    /// One calm line of sound, flat at both ends. `high` is how far it swings at a place from 0 to 1.
    static func line(_ size: CGSize, long: Double, turn: Double, time: Double, high: (Double) -> Double) -> Path {
        var path = Path()
        for x in stride(from: 0, through: size.width + 3, by: 3) {
            let at = x / size.width, ends = sin(.pi * min(1, at))
            let y = size.height / 2 + high(at) * ends * (0.74 * sin(x / long * 2 * .pi + turn + time) + 0.26 * sin(x / long * 1.1 * .pi + turn * 2 - time * 0.6))
            if x == 0 { path.move(to: CGPoint(x: x, y: y)) } else { path.addLine(to: CGPoint(x: x, y: y)) }
        }
        return path
    }
    /// A color that fades at both ends of a line, and wherever `strength` says so.
    static func ink(_ color: Color, _ size: CGSize, strength: (Double) -> Double = { _ in 1 }) -> GraphicsContext.Shading {
        let stops = (0...24).map { i in let at = Double(i) / 24; return Gradient.Stop(color: color.opacity(min(1, min(at, 1 - at) * 7) * strength(at)), location: at) }
        return .linearGradient(Gradient(stops: stops), startPoint: .zero, endPoint: CGPoint(x: size.width, y: 0))
    }

    static func soft(_ x: Double) -> Double { let x = max(0, min(1, x)); return x * x * x * (x * (x * 6 - 15) + 10) }
    static func bar(_ x: Double, _ y: Double, _ height: Double, _ width: Double) -> Path { Path(roundedRect: CGRect(x: x - width / 2, y: y - max(width, height) / 2, width: width, height: max(width, height)), cornerRadius: width / 2) }
}

/// Four made-up videos: a valley in the morning, the sea, the desert at night and a wood in fog.
struct TourFilm: View {
    enum Scene: Int { case valley, sea, desert, wood }
    let scene: Scene

    var body: some View {
        Canvas { g, size in
            let w = size.width, h = size.height, all = CGRect(origin: .zero, size: size)
            func color(_ hex: Int) -> Color { Color(uiColor: Theme.rgb(hex)) }
            func sky(_ colors: [Int]) { g.fill(Path(all), with: .linearGradient(Gradient(colors: colors.map(color)), startPoint: .zero, endPoint: CGPoint(x: 0, y: h))) }
            func disc(_ x: Double, _ y: Double, _ r: Double, _ hex: Int, _ a: Double = 1) { g.fill(Path(ellipseIn: CGRect(x: w * x - r, y: h * y - r, width: 2 * r, height: 2 * r)), with: .color(color(hex).opacity(a))) }
            /// A line of hills. Two waves of different length keep it from looking regular.
            func land(_ y: Double, _ high: Double, _ seed: Double, _ rough: Double, _ hex: Int) {
                var path = Path()
                path.move(to: CGPoint(x: 0, y: h))
                for i in 0...90 {
                    let u = Double(i) / 90, up = TourArt.noise(u * 3 + seed) + rough * TourArt.noise(u * 13 + seed * 7) + rough * 0.4 * TourArt.noise(u * 41 + seed)
                    path.addLine(to: CGPoint(x: w * u, y: h * (y - high * up)))
                }
                path.addLine(to: CGPoint(x: w, y: h)); path.closeSubpath()
                g.fill(path, with: .color(color(hex)))
            }
            switch scene {
            case .valley:
                sky([0x38507F, 0xC98C86, 0xF4C795, 0xF6D9B0])
                disc(0.68, 0.46, h * 0.075, 0xFFF3D6)
                land(0.74, 0.34, 2.1, 0.34, 0x9A7F9B); land(0.84, 0.28, 7.4, 0.26, 0x66608A); land(0.97, 0.26, 12.6, 0.18, 0x3B4468); land(1.06, 0.2, 21.3, 0.12, 0x1F2A45)
            case .sea:
                sky([0x7FB4C9, 0xBFDCDD, 0xF2E8D2])
                g.fill(Path(CGRect(x: 0, y: h * 0.56, width: w, height: h * 0.44)), with: .linearGradient(Gradient(colors: [color(0x5E9DB0), color(0x1D5470)]), startPoint: CGPoint(x: 0, y: h * 0.56), endPoint: CGPoint(x: 0, y: h)))
                for i in 0..<34 {
                    let u = TourArt.noise(Double(i) * 3.7), v = pow(Double(i) / 34, 1.5), long = 8 + 34 * v * TourArt.noise(Double(i) * 9.1 + 3)
                    g.fill(TourArt.bar(0, 0, 1, 1.4 + v).applying(CGAffineTransform(scaleX: long, y: 1).concatenating(CGAffineTransform(translationX: w * u * 1.1, y: h * (0.59 + 0.38 * v)))), with: .color(.white.opacity(0.28)))
                }
                var sail = Path()
                sail.move(to: CGPoint(x: w * 0.3, y: h * 0.36)); sail.addQuadCurve(to: CGPoint(x: w * 0.3 + h * 0.13, y: h * 0.55), control: CGPoint(x: w * 0.3 + h * 0.12, y: h * 0.44)); sail.addLine(to: CGPoint(x: w * 0.3, y: h * 0.55)); sail.closeSubpath()
                g.fill(sail, with: .color(color(0xFBF7EC)))
                var hull = Path()
                hull.move(to: CGPoint(x: w * 0.3 - h * 0.07, y: h * 0.57)); hull.addLine(to: CGPoint(x: w * 0.3 + h * 0.15, y: h * 0.57)); hull.addLine(to: CGPoint(x: w * 0.3 + h * 0.11, y: h * 0.62)); hull.addLine(to: CGPoint(x: w * 0.3 - h * 0.04, y: h * 0.62)); hull.closeSubpath()
                g.fill(hull, with: .color(color(0x7A3F32)))
            case .desert:
                sky([0x10182F, 0x2A2F55, 0x6B4A66])
                for i in 0..<40 { let k = Double(i); disc(TourArt.noise(k * 5.3), TourArt.noise(k * 7.9 + 2) * 0.55, 0.5 + TourArt.noise(k * 3.1), 0xFFFFFF, 0.65) }
                disc(0.24, 0.27, h * 0.07, 0xF4EBD3)
                land(0.78, 0.16, 3.3, 0, 0x8A5648); land(0.92, 0.26, 9.8, 0, 0x6A3F3B); land(1.08, 0.3, 15.2, 0, 0x43282E)
            case .wood:
                sky([0xC9D6CF, 0x9DB5AA, 0x7E9A8E])
                for (row, tone) in [0x7F9F92, 0x4F7466, 0x21443B].enumerated() {
                    let count = 17 - row * 4, foot = 0.86 + Double(row) * 0.11
                    for i in 0..<count {
                        let k = Double(i) + Double(row) * 31, x = w * ((Double(i) + 0.8 * TourArt.noise(k * 4.7)) / Double(count - 1)), tall = h * (0.34 + 0.2 * Double(row)) * (0.7 + 0.5 * TourArt.noise(k * 2.3))
                        var tree = Path()
                        tree.move(to: CGPoint(x: x, y: h * foot - tall))
                        for step in 1...5 { let s = Double(step) / 5; tree.addLine(to: CGPoint(x: x + tall * 0.2 * s, y: h * foot - tall * (1 - s))); if step < 5 { tree.addLine(to: CGPoint(x: x + tall * 0.11 * s, y: h * foot - tall * (1.01 - s))) } }
                        for step in (1...5).reversed() { let s = Double(step) / 5; tree.addLine(to: CGPoint(x: x - tall * 0.2 * s, y: h * foot - tall * (1 - s))); if step > 1 { let up = Double(step - 1) / 5; tree.addLine(to: CGPoint(x: x - tall * 0.11 * up, y: h * foot - tall * (1.01 - up))) } }
                        tree.closeSubpath()
                        g.fill(tree, with: .color(color(tone)))
                    }
                    g.fill(Path(CGRect(x: 0, y: h * (foot - 0.01), width: w, height: h)), with: .color(color(tone)))
                }
            }
        }.accessibilityHidden(true)
    }
}

/// Lines of sound come to rest and become the letter س. It takes `seconds`.
struct TourLetter: View {
    static let seconds = 3.0
    let start: Date
    /// The letter in the size of the first page, and places on its edge, beginning at its left end.
    private static let letter = Seen.shape.path(in: CGRect(x: -width / 2, y: -width / 2 * 10.5 / 21.4, width: width, height: width * 10.5 / 21.4))
    private static let edge: [CGPoint] = {
        let whole = letter, count = 200
        let points = (0..<count).map { whole.trimmedPath(from: 0, to: max(0.0005, Double($0) / Double(count))).currentPoint ?? .zero }
        let first = points.indices.min { points[$0].x < points[$1].x } ?? 0
        let turned = points.indices.map { points[($0 + first) % count] }
        // The upper side comes first, so that the lines do not cross while they bend.
        return turned[count / 4].y < turned[count * 3 / 4].y ? turned : [turned[0]] + turned.dropFirst().reversed()
    }()
    static let width = 216.0
    private static let tones = [0xFF6F9F, 0xF2B25C, 0xA58BF0, 0x4FC7AE, 0x7FD0F5].map { Theme.rgb($0) }

    var body: some View {
        TimelineView(.animation) { time in
            Canvas { g, size in
                let t = time.date.timeIntervalSince(start), mid = CGPoint(x: size.width / 2, y: size.height / 2), count = Self.edge.count, half = Double(count) / 2
                // A string that nobody touches any more: it swings less and less, and a little faster at the end.
                let swing = min(1, t / 0.35) * (t < 0.9 ? 1 : exp(-(t - 0.9) * 3.4)), filled = TourArt.soft((t - 2.45) / 0.4)
                // The letter fills while the lines are still there, and then lies exactly below the one that goes along.
                if filled > 0 { g.fill(Self.letter.applying(CGAffineTransform(translationX: mid.x, y: mid.y)), with: .color(.white.opacity(filled))) }
                guard t < Self.seconds else { return }
                for (line, tone) in Self.tones.enumerated() {
                    let l = Double(line)
                    var path = Path()
                    for i in 0...count {
                        let n = i % count, f = Double(n) < half ? Double(n) / half : 2 - Double(n) / half
                        let ends = sin(.pi * f), turn = TourArt.soft((t - 1.75 - 0.25 * abs(f - 0.5)) / 0.85)
                        let wave = sin(f * (8 + l * 2.3) + t * (6.1 + l * 0.9) + l * 2) * 62 + sin(f * (21 + l * 3.1) - t * (7.3 - l * 0.5)) * 24 * TourArt.noise(t * 2 + l * 9)
                        let from = CGPoint(x: -20 + f * (size.width + 40), y: mid.y + wave * ends * swing), to = CGPoint(x: mid.x + Self.edge[n].x, y: mid.y + Self.edge[n].y)
                        let p = CGPoint(x: from.x + (to.x - from.x) * turn, y: from.y + (to.y - from.y) * turn)
                        if i == 0 { path.move(to: p) } else { path.addLine(to: p) }
                    }
                    let white = TourArt.soft((t - 1.2) / 0.7)
                    g.stroke(path, with: .color(Color(uiColor: tone).mix(with: .white, by: white).opacity((line == 4 ? 1 : 1 - white * 0.6) * (1 - filled))), style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))
                }
            }
        }.accessibilityHidden(true)
    }
}

/// The sound of a video as a few smooth lines. Taking the music away begins in the middle, below the letter, and lays its lines flat.
struct TourSound: View {
    let clean: Bool, still: Bool
    @State private var hand = Hand()
    private final class Hand { var last: Date?, gone = 0.0 }

    var body: some View {
        TimelineView(.animation(paused: still)) { time in
            Canvas { g, size in
                let dt = min(0.05, max(0, hand.last.map { time.date.timeIntervalSince($0) } ?? 0)), t = still ? 0 : time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600)
                hand.last = time.date
                hand.gone = still ? (clean ? 1 : 0) : max(0, min(1, hand.gone + (clean ? dt / 1.5 : -dt / 0.9)))
                let gone = hand.gone, high = size.height / 2
                func left(_ at: Double) -> Double { 1 - TourArt.soft(gone * 1.9 - abs(at - 0.5) * 1.8) }
                if gone < 1 {
                    for (long, turn, tall, wide) in [(118.0, 0.4, 0.94, 2.4), (96.0, 2.5, 0.74, 1.6)] {
                        g.stroke(TourArt.line(size, long: long, turn: turn, time: t * 1.15) { high * tall * left($0) }, with: TourArt.ink(TourArt.music, size) { left($0) }, style: StrokeStyle(lineWidth: wide, lineCap: .round, lineJoin: .round))
                    }
                }
                g.stroke(TourArt.line(size, long: 260, turn: 1.2, time: t * 0.5) { _ in high * 0.3 }, with: TourArt.ink(TourArt.background.opacity(0.75), size), style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
                g.stroke(TourArt.line(size, long: 176, turn: 0, time: t * 0.8) { _ in high * (0.5 + 0.1 * sin(t * 0.9)) }, with: TourArt.ink(TourArt.voice, size), style: StrokeStyle(lineWidth: 2.8, lineCap: .round, lineJoin: .round))
            }
        }.environment(\.layoutDirection, .leftToRight).accessibilityHidden(true)
    }
}

/// One kind of sound as a line that swings as far as the chosen mode leaves it. Silence is a flat line.
struct TourTrack: View {
    enum Kind { case voice, background, music }
    let kind: Kind, level: Double, color: Color, still: Bool

    var body: some View {
        TimelineView(.animation(paused: still)) { time in
            Line(kind: kind, level: level, color: color, time: still ? 0 : time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600))
        }.environment(\.layoutDirection, .leftToRight).accessibilityHidden(true)
    }
    private struct Line: View, Animatable {
        let kind: Kind
        var level: Double
        let color: Color, time: Double
        var animatableData: Double { get { level } set { level = newValue } }
        var body: some View {
            Canvas { g, size in
                let (long, turn, pace, tall) = switch kind { case .voice: (92.0, 0.0, 0.9, 0.84); case .background: (150.0, 1.3, 0.5, 0.5); case .music: (62.0, 2.2, 1.2, 0.84) }
                g.stroke(TourArt.line(size, long: long, turn: turn, time: time * pace) { _ in size.height / 2 * tall * level }, with: TourArt.ink(color.opacity(0.3 + 0.7 * min(1, level * 3)), size), style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))
            }
        }
    }
}

/// The pieces of an ad that has just burst. They are cut from its own picture and fall down.
struct TourShards: View {
    let picture: UIImage, start: Date, rect: CGRect
    private struct Piece { let path: Path, middle: CGPoint, push: CGVector, spin: Double }
    private let pieces: [Piece]

    init(picture: UIImage, start: Date, rect: CGRect) {
        self.picture = picture; self.start = start; self.rect = rect
        let across = 8, down = 3, w = rect.width / Double(across), h = rect.height / Double(down)
        // A grid whose corners are moved, so every piece has its own shape and together they are the whole card.
        let corners = (0...down).map { y in (0...across).map { x in
            CGPoint(x: Double(x) * w + (x == 0 || x == across ? 0 : .random(in: -0.36...0.36) * w), y: Double(y) * h + (y == 0 || y == down ? 0 : .random(in: -0.36...0.36) * h))
        } }
        let hit = CGPoint(x: rect.width * .random(in: 0.35...0.65), y: rect.height * 0.55)
        var all: [Piece] = []
        for y in 0..<down { for x in 0..<across {
            let a = corners[y][x], b = corners[y][x + 1], c = corners[y + 1][x + 1], d = corners[y + 1][x]
            for three in Bool.random() ? [[a, b, c], [a, c, d]] : [[a, b, d], [b, c, d]] {
                let middle = CGPoint(x: three.map(\.x).reduce(0, +) / 3, y: three.map(\.y).reduce(0, +) / 3), dx = middle.x - hit.x, dy = middle.y - hit.y, far = max(24, hypot(dx, dy)), force = 7600 / (far + 34) + .random(in: 20...90)
                var path = Path()
                path.addLines(three); path.closeSubpath()
                all.append(Piece(path: path, middle: middle, push: CGVector(dx: dx / far * force * 1.5, dy: dy / far * force - .random(in: 60...210)), spin: .random(in: -5...5)))
            }
        } }
        pieces = all
    }

    var body: some View {
        TimelineView(.animation) { time in
            Canvas { g, _ in
                let t = time.date.timeIntervalSince(start)
                guard t >= 0, t < 1.3 else { return }
                let image = g.resolve(Image(uiImage: picture))
                for piece in pieces {
                    var one = g
                    one.opacity = 1 - TourArt.soft((t - 0.55) / 0.65)
                    let drag = (1 - exp(-t * 1.6)) / 1.6
                    one.translateBy(x: rect.minX + piece.middle.x + piece.push.dx * drag, y: rect.minY + piece.middle.y + piece.push.dy * drag + 620 * t * t)
                    one.rotate(by: .radians(piece.spin * drag))
                    one.translateBy(x: -piece.middle.x, y: -piece.middle.y)
                    one.clip(to: piece.path)
                    one.draw(image, in: CGRect(origin: .zero, size: rect.size))
                }
            }
        }.allowsHitTesting(false).accessibilityHidden(true)
    }
}
