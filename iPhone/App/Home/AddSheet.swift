import SwiftUI

/// Adds apps to Home. The well-known ones need one tap each, and any other website can be searched for or typed.
struct AddSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    let browser: BrowserController
    @State private var sites = Sites.shared
    /// What was missing when the sheet opened. It stays, so a tap too much can be taken back.
    @State private var offers = Sites.shared.missing
    @State private var words = ""
    @State private var wrong = false
    @FocusState private var typing: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    if !offers.isEmpty {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: type.isAccessibilitySize ? 130 : 74), spacing: 6, alignment: .top)], spacing: 18) {
                            ForEach(offers) { site in offer(site) }
                        }
                    }
                    VStack(alignment: .leading, spacing: 10) {
                        SectionTitle(L("Another website", "موقع آخر"))
                        HStack(spacing: 10) {
                            Image(systemName: "magnifyingglass").foregroundStyle(Color.detail).accessibilityHidden(true)
                            TextField(L("Search or type an address", "ابحث أو اكتب عنوانًا"), text: $words)
                                .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.webSearch).submitLabel(.go).focused($typing).onSubmit(go).accessibilityIdentifier("website-field")
                        }.padding(.horizontal, 18).frame(minHeight: 52).background(Color.card, in: .rect(cornerRadius: 26, style: .continuous)).contentShape(.rect).onTapGesture { typing = true }
                        if wrong { Text(L("Check the address and try again.", "تحقّق من العنوان وأعد المحاولة.")).font(.footnote).foregroundStyle(Color.caution).padding(.horizontal, 6) }
                        if !words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            Button(action: go) { Text(Address.url(words) == nil ? L("Search with Google", "البحث في Google") : L("Open", "فتح")) }.buttonStyle(MainButtonStyle()).accessibilityIdentifier("website-go")
                        } else {
                            Text(L("Open a website, then add it with one tap.", "افتح موقعًا ثم أضفه بلمسة واحدة.")).font(.footnote).foregroundStyle(Color.detail).padding(.horizontal, 6)
                        }
                    }
                }
                .padding(Theme.margin).frame(maxWidth: 620).frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle(L("Add to Home", "إضافة إلى الرئيسية")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("Done", "تم"), systemImage: "checkmark", role: .confirm) { dismiss() } } }
            .onChange(of: words) { wrong = false }
        }
        .tint(.sukut).presentationDetents([.medium, .large])
    }

    private func offer(_ site: Site) -> some View {
        let there = sites.all.contains { $0.id == site.id }
        return Button { withAnimation(.snappy) { if there { sites.remove(site) } else { sites.add(site) } } } label: {
            AppTile(name: site.name, size: .medium) {
                AppLogo(site: site).opacity(there ? 0.55 : 1)
                    .overlay(alignment: .bottomTrailing) {
                        Image(systemName: there ? "checkmark.circle.fill" : "plus.circle.fill").font(.system(size: 22)).symbolRenderingMode(.palette).foregroundStyle(Color.ink, Color.sukut).contentTransition(.symbolEffect(.replace)).offset(x: 7, y: 7)
                    }
            }
        }
        .buttonStyle(PressStyle()).sensoryFeedback(.selection, trigger: there)
        .accessibilityElement(children: .ignore).accessibilityLabel(site.name).accessibilityAddTraits(there ? [.isButton, .isSelected] : .isButton)
        .accessibilityHint(there ? L("Removes it from Home", "يزيله من الرئيسية") : L("Adds it to Home", "يضيفه إلى الرئيسية")).accessibilityIdentifier("offer-" + (site.known ?? ""))
    }
    private func go() {
        let text = words.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        guard let url = Address.destination(text) else { wrong = true; return }
        dismiss()
        browser.visit(url)
    }
}
