import SwiftUI

/// The icon of an app on Home: its logo, or the first letter of its name.
struct AppLogo: View {
    let site: Site
    var side: CGFloat = 63

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: side * 0.245, style: .continuous)
        Group {
            if let known = site.known { Image("App-" + known).resizable() } else {
                LinearGradient(colors: [Color(uiColor: Theme.rgb(0x9AA3AF)), Color(uiColor: Theme.rgb(0x565E6B))], startPoint: .top, endPoint: .bottom)
                    .overlay { Text(String(site.name.first(where: \.isLetter) ?? site.name.first ?? "•").uppercased()).font(.system(size: side * 0.46, weight: .semibold, design: .rounded)).foregroundStyle(.white) }
            }
        }
        .frame(width: side, height: side).clipShape(shape)
        .overlay { shape.strokeBorder(Color.primary.opacity(0.14), lineWidth: 0.7) }
        .accessibilityHidden(true)
    }
    /// The same picture for UIKit, while an app grows out of its icon.
    @MainActor static func picture(_ site: Site) -> UIImage? {
        let render = ImageRenderer(content: AppLogo(site: site, side: 128).environment(\.layoutDirection, .leftToRight))
        render.scale = 3
        return render.uiImage
    }
}
