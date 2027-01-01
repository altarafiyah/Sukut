import SwiftUI

/// The apps, on a see-through card above the glow. Holding one arranges them.
struct HomeView: View {
    let browser: BrowserController
    @State private var sites = Sites.shared
    @State private var renaming: Site?
    @State private var adding = false
    @State private var arriving = false
    @State private var slots: [UUID: CGRect] = [:]
    @State private var dragged: UUID?
    @State private var finger = CGPoint.zero
    @State private var hold = CGSize.zero
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var still
    private var bar: BarModel { browser.bar }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                PageTitle(L("Sukut", "سُكوت")) {
                    if bar.editing {
                        pill(L("Done", "تم"), "done-editing") { bar.editing = false }
                    } else if !browser.sukut.isOn {
                        pill(L("Turn on", "تشغيل"), "turn-on", mark: true) { browser.sukut.isOn = true; bar.say("waveform", L("Sukut is on", "سُكوت يعمل")) }
                    }
                }
                apps
                if bar.editing { Text(L("Drag to move. Tap an app to rename it.", "اسحب التطبيق لنقله. اضغط عليه لتغيير اسمه.")).font(.footnote).foregroundStyle(Color.detail).padding(.horizontal, 10).padding(.top, 12).transition(.opacity) }
            }
            .padding(.horizontal, Theme.margin).padding(.bottom, 24).frame(maxWidth: 620).frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize).scrollDisabled(dragged != nil)
        .animation(still ? .easeInOut(duration: 0.15) : .snappy, value: bar.editing).animation(.snappy, value: browser.sukut.isOn)
        .contentShape(.rect).onTapGesture { bar.editing = false }
        .tint(.sukut)
        .sheet(isPresented: $adding) { AddSheet(browser: browser) }
        .sheet(item: $renaming) { SiteEditor(site: $0, browser: browser) }
        .onChange(of: bar.arrivals) {
            guard !still else { return }
            arriving = true
            Task { try? await Task.sleep(for: .milliseconds(120)); arriving = false }
        }
        .sensoryFeedback(.impact(weight: .medium), trigger: bar.editing) { $1 }
    }

    private func pill(_ title: String, _ id: String, mark: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                if mark { SukutMark(state: .off, mode: browser.sukut.mode, width: 27) }
                Text(title).font(.headline)
            }.padding(.horizontal, 18).frame(minHeight: 48).contentShape(.capsule)
        }.buttonStyle(.plain).glassEffect(.regular.interactive(), in: .capsule).accessibilityIdentifier(id)
    }

    private var apps: some View {
        let size = Preferences.shared.appSize, large = type.isAccessibilitySize, shape = RoundedRectangle(cornerRadius: 34, style: .continuous)
        return LazyVGrid(columns: [GridItem(.adaptive(minimum: large ? max(130, size.column) : size.column), spacing: 6, alignment: .top)], spacing: size == .small ? 16 : 20) {
            ForEach(Array(sites.all.enumerated()), id: \.element.id) { place, site in app(site, place, size) }
            Button { bar.editing = false; adding = true } label: { AppTile(name: L("Add", "إضافة"), size: size) { AddLogo(side: size.side) } }
                .buttonStyle(PressStyle()).accessibilityLabel(L("Add an app", "إضافة تطبيق")).accessibilityIdentifier("add-website")
        }
        .coordinateSpace(.named("apps"))
        .padding(.top, 20).padding(.bottom, 18).padding(.horizontal, 12)
        .background {
            shape.fill(Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor.white.withAlphaComponent(0.08) : UIColor.white.withAlphaComponent(0.66) }))
                .shadow(color: .black.opacity(scheme == .dark ? 0 : 0.07), radius: 18, y: 8)
            shape.strokeBorder(Color.white.opacity(scheme == .dark ? 0.12 : 0.9), lineWidth: 0.8)
        }
    }

    private func app(_ site: Site, _ place: Int, _ size: Preferences.AppSize) -> some View {
        let lifted = dragged == site.id, slot = slots[site.id] ?? .zero
        return AppTile(name: site.name, size: size) {
            AppLogo(site: site, side: size.side)
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { IconPlaces.set(site.id, $0) }
                .overlay(alignment: .topLeading) { if bar.editing { minus(site) } }
        }
        .modifier(Jiggle(on: bar.editing && !lifted && !still, place: place))
        .modifier(Pressing(open: { if bar.editing { renaming = site } else { browser.open(site) } }, held: { bar.editing = true }))
        .scaleEffect(lifted ? 1.12 : arriving ? 0.2 : 1).opacity(arriving ? 0 : 1)
        .animation(still || arriving ? nil : .thrown.delay(Double(place) * 0.06), value: arriving)
        .offset(lifted ? CGSize(width: finger.x - slot.midX - hold.width, height: finger.y - slot.midY - hold.height) : .zero)
        .zIndex(lifted ? 1 : 0)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("apps")) } action: { slots[site.id] = $0 }
        .gesture(bar.editing ? drag(site) : nil)
        .accessibilityElement(children: .ignore).accessibilityLabel(site.name).accessibilityAddTraits(.isButton)
        .accessibilityHint(bar.editing ? L("Changes the name", "يغيّر الاسم") : "").accessibilityIdentifier("app-" + (site.known ?? site.host))
        .accessibilityAction { if bar.editing { renaming = site } else { browser.open(site) } }
        .accessibilityActions {
            if place > 0 { Button(L("Move earlier", "نقل إلى الأمام")) { move(site, -1) } }
            if place < sites.all.count - 1 { Button(L("Move later", "نقل إلى الخلف")) { move(site, 1) } }
            Button(L("Rename", "تغيير الاسم")) { renaming = site }
            Button(L("Remove", "إزالة")) { remove(site) }
        }
    }
    private func move(_ site: Site, _ step: Int) {
        withAnimation(.snappy) { sites.move(site.id, by: step) }
        if let place = sites.all.firstIndex(where: { $0.id == site.id }) { AccessibilityNotification.Announcement(L("Place \(place + 1) of \(sites.all.count)", "الموضع \(place + 1) من \(sites.all.count)")).post() }
    }
    private func remove(_ site: Site) { withAnimation(.snappy) { browser.remove(site) } }

    private func minus(_ site: Site) -> some View {
        Button { remove(site) } label: {
            Image(systemName: "minus").font(.system(size: 13, weight: .heavy)).foregroundStyle(.white).frame(width: 26, height: 26).background(Color.danger, in: .circle).frame(width: 44, height: 44).contentShape(.circle)
        }.buttonStyle(.plain).offset(x: -18, y: -18).transition(.scale).accessibilityIdentifier("remove-" + (site.known ?? site.host))
    }

    /// A short hold lifts the app, so that a swipe still scrolls.
    private func drag(_ site: Site) -> some Gesture {
        LongPressGesture(minimumDuration: 0.12).sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named("apps")))
            .onChanged { step in
                guard case .second(true, let move?) = step else { return }
                if dragged != site.id, let slot = slots[site.id] {
                    hold = CGSize(width: move.startLocation.x - slot.midX, height: move.startLocation.y - slot.midY)
                    dragged = site.id
                }
                finger = move.location
                if let other = slots.first(where: { $0.key != site.id && $0.value.insetBy(dx: 8, dy: 8).contains(move.location) && sites[$0.key] != nil })?.key {
                    withAnimation(still ? nil : .snappy(duration: 0.3)) { sites.move(site.id, to: other) }
                }
            }
            .onEnded { _ in withAnimation(still ? nil : .thrown) { dragged = nil } }
    }
}

/// An icon with its name.
struct AppTile<Logo: View>: View {
    let name: String, size: Preferences.AppSize
    @ViewBuilder var logo: Logo
    var body: some View {
        VStack(spacing: 8) {
            logo.frame(width: size.side, height: size.side)
            Text(name).font(size == .small ? .caption2 : size == .medium ? .caption : .subheadline).fontWeight(.medium).foregroundStyle(Color.primary).lineLimit(2).minimumScaleFactor(0.8).multilineTextAlignment(.center)
        }.frame(maxWidth: .infinity).contentShape(.rect)
    }
}

struct AddLogo: View {
    let side: CGFloat
    var symbol = "plus"
    var body: some View {
        let shape = RoundedRectangle(cornerRadius: side * 0.245, style: .continuous)
        Image(systemName: symbol).font(.system(size: side * 0.36, weight: .medium)).foregroundStyle(Color.primary)
            .frame(width: side, height: side).background(Color.fill, in: shape).overlay { shape.strokeBorder(Color.primary.opacity(0.1), lineWidth: 0.7) }
    }
}

/// A tap opens, a hold does something else. A button would do both.
private struct Pressing: ViewModifier {
    let open: () -> Void, held: () -> Void
    @State private var down = false
    func body(content: Content) -> some View {
        content.scaleEffect(down ? 0.94 : 1).opacity(down ? 0.8 : 1).animation(.easeOut(duration: 0.18), value: down)
            .onTapGesture(perform: open)
            .onLongPressGesture(minimumDuration: 0.45, maximumDistance: 12, perform: held) { down = $0 }
    }
}

private struct Jiggle: ViewModifier {
    let on: Bool, place: Int
    func body(content: Content) -> some View {
        TimelineView(.animation(minimumInterval: 1 / 60, paused: !on)) { time in
            let t = time.date.timeIntervalSinceReferenceDate * 21 + Double(place) * 1.9
            content.rotationEffect(.degrees(on ? sin(t) * 1.7 : 0)).offset(y: on ? cos(t * 0.8) * 0.6 : 0)
        }
    }
}
