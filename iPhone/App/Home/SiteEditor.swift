import SwiftUI

/// Changes the name of an app on Home, and the address of a website.
struct SiteEditor: View {
    @Environment(\.dismiss) private var dismiss
    let site: Site, browser: BrowserController
    @State private var address: String
    @State private var name: String

    init(site: Site, browser: BrowserController) { self.site = site; self.browser = browser; _address = State(initialValue: site.url); _name = State(initialValue: site.name) }

    var body: some View {
        let url = Address.url(address), twice = url.map { Sites.shared.has($0, besides: site) } ?? false
        NavigationStack {
            Form {
                Section {
                    TextField(L("Name", "الاسم"), text: $name).submitLabel(.done).onSubmit(save).accessibilityIdentifier("site-name")
                    if !site.isGallery {
                        TextField(text: $address, prompt: Text(verbatim: "example.com")) { Text(L("Address", "العنوان")) }
                            .keyboardType(.URL).textContentType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().submitLabel(.done).onSubmit(save).accessibilityLabel(L("Address", "العنوان")).accessibilityIdentifier("site-address")
                    }
                } footer: {
                    if !site.isGallery, url == nil { Text(L("Enter an address such as example.com.", "أدخل عنوانًا مثل \(isolated("example.com")).")).foregroundStyle(Color.caution) }
                    if twice { Text(L("This website is already on Home.", "هذا الموقع موجود في الرئيسية.")).foregroundStyle(Color.caution) }
                }.listRowBackground(Color.card)
                Section { Button(L("Remove from Home", "إزالة من الرئيسية"), systemImage: "trash", role: .destructive) { dismiss(); browser.remove(site) }.foregroundStyle(Color.danger).accessibilityIdentifier("site-remove") }.listRowBackground(Color.card)
            }
            .scrollContentBackground(.hidden).background(Color.page)
            .navigationTitle(isolated(site.name)).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("Cancel", "إلغاء"), systemImage: "xmark", role: .cancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button(L("Save", "حفظ"), systemImage: "checkmark", role: .confirm, action: save).disabled(!valid) }
            }
        }.tint(.sukut).presentationDetents([.medium, .large])
    }
    private var valid: Bool { site.isGallery || Address.url(address).map { !Sites.shared.has($0, besides: site) } ?? false }
    private func save() {
        guard valid else { return }
        if site.isGallery { Sites.shared.rename(site, to: name) } else if let url = Address.url(address) {
            if url.absoluteString != site.url { browser.forget(site) }  // the app begins at its new address
            Sites.shared.change(site, name: name, url: url)
        }
        dismiss()
    }
}
