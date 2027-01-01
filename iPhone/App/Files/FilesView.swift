import SwiftUI
import UniformTypeIdentifiers

/// "0:10" or "1:02:03". `exact` adds the tenth of a second when there is one.
func fileTime(_ seconds: Double, exact: Bool = false) -> String {
    let tenths = max(0, Int((seconds * 10).rounded())), n = exact ? tenths / 10 : max(0, Int(seconds))
    let part = exact && tenths % 10 > 0 ? ".\(tenths % 10)" : ""
    return isolated((n >= 3600 ? String(format: "%d:%02d:%02d", n / 3600, n / 60 % 60, n % 60) : String(format: "%d:%02d", n / 60, n % 60)) + part)
}
func spokenTime(_ seconds: Double) -> String {
    Duration.seconds(seconds.rounded()).formatted(.units(allowed: [.hours, .minutes, .seconds], width: .wide).locale(shownLocale))
}

@MainActor @Observable final class FilesRoute { var path: [UUID] = [] }

/// The page "Filter a file" with everything UIKit does for it: choosing videos and files, and sharing copies.
final class FilesController: UIHostingController<FilesView>, UIDocumentPickerDelegate {
    let list = FileList.shared, route = FilesRoute()
    /// One file is open, with buttons of its own at the bottom.
    var showsOne: Bool { !route.path.isEmpty }

    /// As a place of the bar, or above a video or a sheet that must not get lost.
    init(embedded: Bool) {
        super.init(rootView: FilesView(list: .shared, route: route, embedded: embedded))
        modalPresentationStyle = .fullScreen
        rootView.screen = self
    }
    @MainActor required dynamic init?(coder: NSCoder) { nil }

    func show(_ item: FileItem?) { route.path = item.map { [$0.id] } ?? [] }

    func chooseFiles() {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.movie, .audio], asCopy: true)
        picker.allowsMultipleSelection = true
        picker.delegate = self
        present(picker, animated: true)
    }
    func documentPicker(_ picker: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) { add(urls.map { .file($0) }) }

    @discardableResult func chooseVideos() -> GalleryController {
        let gallery = GalleryController { [weak self] videos in self?.add(videos.map { .photos($0) }) }
        let navigation = UINavigationController(rootViewController: gallery)
        navigation.modalPresentationStyle = .fullScreen
        present(navigation, animated: true)
        return gallery
    }

    /// One file alone opens at once, so its settings are in view.
    func add(_ sources: [FileItem.Source]) {
        let empty = list.items.isEmpty, new = list.add(sources)
        if empty, new.count == 1 { show(new.first) }
    }

    private static var handed: Date?
    /// A copy may be on its way from the share sheet back to Sukut.
    static var handsOver: Bool { handed.map { $0 > Date() } ?? false }

    func share(_ items: [FileItem]) {
        let copies = items.compactMap(\.copy)
        guard !copies.isEmpty, presentedViewController == nil else { return }
        let sheet = UIActivityViewController(activityItems: copies, applicationActivities: nil)
        sheet.popoverPresentationController?.sourceView = view
        sheet.completionWithItemsHandler = { type, done, _, error in
            Self.handed = type?.rawValue.contains("OpenInApplication") == true ? Date(timeIntervalSinceNow: 10) : nil
            if done, error == nil, type?.savesFiles == true { items.forEach { $0.pass() } }
        }
        Self.handed = .distantFuture
        present(sheet, animated: true)
    }
}

extension UIActivity.ActivityType {
    /// The file is certainly saved or sent. Of other apps and shortcuts, iOS only says that they are finished, so the copy stays.
    var savesFiles: Bool { [.saveToCameraRoll, .airDrop, .mail, .message, Self(rawValue: "com.apple.DocumentManagerUICore.SaveToFiles")].contains(self) }
}

struct FilesView: View {
    let list: FileList
    @Bindable var route: FilesRoute
    let embedded: Bool
    weak var screen: FilesController?
    @Environment(\.dynamicTypeSize) private var type
    @State private var losing: [FileItem]?

    var body: some View {
        NavigationStack(path: $route.path) {
            Group {
                if list.items.isEmpty { FilesStart(screen: screen, title: title) } else { rows }
            }
            .background(embedded ? Color.clear : .page)
            .navigationTitle(L("Files", "الملفات")).toolbar(.hidden, for: .navigationBar).containerBackground(.clear, for: .navigation)
            .navigationDestination(for: UUID.self) { id in
                if let item = list.items.first(where: { $0.id == id }) { FileEditor(item: item, list: list, screen: screen, drop: { drop([item]) }).id(id) }  // another file must not inherit the player
            }
        }
        .tint(.sukut)
        .onChange(of: route.path) { if embedded { (screen?.parent as? BrowserController)?.hideBar(!route.path.isEmpty) } }
        .confirmationDialog(L("Delete copies you haven’t saved?", "هل تريد حذف نسخ لم تحفظها؟"), isPresented: Binding { losing != nil } set: { if !$0 { losing = nil } }, titleVisibility: .visible, presenting: losing) { items in
            Button(L("Delete", "حذف"), role: .destructive) { remove(items) }
            Button(L("Cancel", "إلغاء"), role: .cancel) {}
        } message: { _ in Text(L("Your originals stay as they are.", "تبقى ملفاتك الأصلية كما هي.")) }
    }

    private func drop(_ items: [FileItem]) {
        if items.contains(where: { $0.copy != nil && !$0.shared || $0.busy }) { losing = items } else { remove(items) }
    }
    private var title: some View {
        PageTitle(L("Filter a file", "ترشيح ملف")) {
            if !list.items.isEmpty {
                Menu {
                    Button(L("From Gallery", "من المعرض"), systemImage: "photo.on.rectangle") { screen?.chooseVideos() }
                    Button(L("From Files", "من «الملفات»"), systemImage: "folder") { screen?.chooseFiles() }
                } label: { RoundLabel(symbol: "plus") }.buttonStyle(.plain).accessibilityLabel(L("Add files", "إضافة ملفات")).accessibilityIdentifier("add-files")
            }
            if !embedded { RoundButton(symbol: "xmark", label: L("Close", "إغلاق")) { screen?.dismiss(animated: true) }.accessibilityIdentifier("close-files") }
        }
    }
    private func remove(_ items: [FileItem]) {
        route.path.removeAll { id in items.contains { $0.id == id } }
        withAnimation { if items.count == list.items.count { list.clear() } else { items.forEach(list.remove) } }
    }

    private var rows: some View {
        List {
            Section {
                ForEach(list.items) { item in
                    FileRow(item: item, open: { route.path = [item.id] }, share: { screen?.share([item]) })
                        .contextMenu { Button(L("Remove from the list", "إزالة من القائمة"), systemImage: "trash", role: .destructive) { drop([item]) } }
                        .swipeActions(allowsFullSwipe: false) { Button(L("Remove", "إزالة"), systemImage: "trash") { drop([item]) }.tint(.red) }
                        .listRowInsets(EdgeInsets()).listRowBackground(Color.card).listRowSeparatorTint(Color.line)
                        .alignmentGuide(.listRowSeparatorLeading) { _ in type.isAccessibilitySize ? 16 : 98 }
                }
            } header: {
                VStack(alignment: .leading, spacing: 0) {
                    title
                    HStack {
                        SectionTitle(L("Your files (\(list.items.count))", "ملفاتك (\(list.items.count))"))
                        Spacer(minLength: 8)
                        Button { drop(list.items) } label: { Image(systemName: "trash").font(.system(size: 17)).foregroundStyle(Color.detail).frame(width: 44, height: 44).contentShape(.rect) }
                            .buttonStyle(.plain).accessibilityLabel(L("Clear the list", "مسح القائمة")).accessibilityIdentifier("clear-files")
                    }
                }.textCase(nil).foregroundStyle(Color.primary).listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 6, trailing: 0))
            }
        }
        .listStyle(.insetGrouped).contentMargins(.horizontal, Theme.margin, for: .scrollContent).contentMargins(.top, 0, for: .scrollContent).scrollContentBackground(.hidden).accessibilityIdentifier("file-list")
        .safeAreaInset(edge: .bottom) { CopyBar(list: list, items: list.items, share: { screen?.share($0) }) }
    }
}

/// The page before the first file is chosen.
private struct FilesStart<Title: View>: View {
    weak var screen: FilesController?
    let title: Title
    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                title
                Pillars(mode: .music, state: .idle).frame(width: 52, height: 46).foregroundStyle(Color.sukut).frame(width: 104, height: 104).background(Color.sukut.opacity(0.14), in: .circle).accessibilityHidden(true)
                VStack(spacing: 8) {
                    Text(L("Choose videos or recordings", "اختر مقاطع أو تسجيلات")).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                    Text(L("Sukut removes the music and makes a new copy.", "يزيل سُكوت الموسيقى ويُعدّ لك نسخة جديدة.")).foregroundStyle(Color.detail)
                }.multilineTextAlignment(.center)
                VStack(spacing: 10) {
                    Button { screen?.chooseVideos() } label: { Label(L("Choose from Gallery", "اختيار من المعرض"), systemImage: "photo.on.rectangle") }
                        .buttonStyle(MainButtonStyle()).accessibilityIdentifier("files-gallery")
                    Button { screen?.chooseFiles() } label: { Label(L("Choose from Files", "اختيار من «الملفات»"), systemImage: "folder") }
                        .buttonStyle(SecondButtonStyle()).accessibilityIdentifier("files-choose")
                }
                Card {
                    VStack(alignment: .leading, spacing: 16) {
                        fact("square.stack", L("One file or many", "ملف واحد أو عدة ملفات"), L("Add them to a list and filter them in one go.", "أضفها إلى قائمة ورشّحها دفعة واحدة."))
                        fact("ear", L("Listen first", "استمع أولًا"), L("Compare the original with the filtered sound.", "قارن الصوت الأصلي بالصوت بعد الترشيح."))
                        fact("checkmark.shield", L("Your originals are safe", "ملفاتك الأصلية محفوظة"), L("Sukut works on this iPhone and makes separate copies.", "يعمل سُكوت على هذا الـ iPhone ويُعدّ نسخًا منفصلة."))
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .padding(.horizontal, Theme.margin).padding(.bottom, 20).frame(maxWidth: 620).frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
    }
    private func fact(_ symbol: String, _ title: String, _ text: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 14) {
            Image(systemName: symbol).foregroundStyle(Color.sukut).frame(minWidth: 26).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.headline)
                Text(text).font(.subheadline).foregroundStyle(Color.detail)
            }
        }.accessibilityElement(children: .combine)
    }
}

private struct FileRow: View {
    @Environment(\.dynamicTypeSize) private var type
    let item: FileItem
    let open: () -> Void, share: () -> Void

    var body: some View {
        HStack(spacing: 0) {
                Button { if item.source == nil { share() } else { open() } } label: {
                    HStack(spacing: 14) {
                        if !type.isAccessibilitySize { thumbnail }
                        VStack(alignment: .leading, spacing: 4) {
                            Text(isolated(item.name)).font(.subheadline.weight(.semibold)).foregroundStyle(Color.primary).lineLimit(2).truncationMode(.middle)
                            if item.source != nil, !item.unreadable { Text(settings).font(.footnote).foregroundStyle(Color.detail) }
                            if let status { Text(status).font(.footnote.weight(.semibold)).foregroundStyle(item.state == .failed ? Color.caution : .sukut).monospacedDigit() }
                            if item.state == .saving { ProgressView(value: item.progress).tint(.sukut).padding(.top, 2).accessibilityHidden(true) }
                        }.multilineTextAlignment(.leading)
                        Spacer(minLength: 0)
                    }
                    .padding(.leading, 16).padding(.vertical, 11).contentShape(.rect)
                }
                .buttonStyle(PressStyle()).accessibilityElement(children: .combine).accessibilityIdentifier("file-row")
                if !item.busy, item.copy != nil {
                    Button(action: share) { Image(systemName: "square.and.arrow.up").font(.title3).foregroundStyle(Color.sukut).frame(width: 52, height: 52).contentShape(.rect) }
                        .buttonStyle(PressStyle()).accessibilityLabel(L("Share or save", "مشاركة أو حفظ")).accessibilityIdentifier("share-row")
                } else {
                    Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).foregroundStyle(Color.detail).frame(width: 34).accessibilityHidden(true)
                }
        }
    }

    private var thumbnail: some View {
        ZStack {
            Color.inset
            if let picture = item.picture { Image(uiImage: picture).resizable().scaledToFill() } else { Image(systemName: item.hasPicture ? "film" : "waveform").font(.title3).foregroundStyle(Color.sukut) }
        }.frame(width: 68, height: 54).clipShape(.rect(cornerRadius: 14, style: .continuous)).accessibilityHidden(true)
    }

    private var settings: String {
        var parts = [item.choice.mode.title]
        if item.choice.mode == .custom { parts[0] += " " + decibels(item.choice.background) }
        if item.choice.louder { parts.append(L("Louder ", "تضخيم ") + decibels(item.choice.amplification)) }
        if item.length > 0 { parts.append(item.whole ? fileTime(item.length) : fileTime(item.start) + "–" + fileTime(item.end)) }
        if item.hasPicture && item.choice.soundOnly { parts.append(L("Sound only", "الصوت فقط")) }
        return parts.joined(separator: " · ")
    }
    private var status: String? {
        if let part = item.fetching { return L("Loading from iCloud… ", "جارٍ التحميل من iCloud… ") + percent(part) }
        switch item.state {
        case .ready: return item.copy == nil ? nil : L("An earlier copy is ready", "لديك نسخة سابقة جاهزة")
        case .waiting: return L("Waiting", "في الانتظار")
        case .saving: return L("Filtering… ", "جارٍ الترشيح… ") + percent(item.progress)
        case .saved: return item.shared ? L("Saved or shared", "حُفظت أو شُوركت") : L("Your copy is ready", "نسختك جاهزة")
        case .failed: return item.problem
        }
    }
}

func percent(_ part: Double) -> String { part.formatted(.percent.precision(.fractionLength(0)).locale(shownLocale)) }

/// The bar at the bottom of the list and of one file: filter, progress with Stop, and passing the copies on.
struct CopyBar: View {
    let list: FileList, items: [FileItem]
    let share: ([FileItem]) -> Void
    @State private var replacing: [FileItem]?

    var body: some View {
        let open = items.filter(\.open), ready = items.filter { $0.state == .saved && $0.copy != nil }, busy = items.contains(where: \.busy)
        VStack(spacing: 10) {
            if busy { progress }
            if !open.isEmpty {
                let title = items.count == 1 ? L("Filter this file", "ترشيح هذا الملف") : L("Filter all (\(open.count))", "ترشيح الكل (\(open.count))")
                // Files that were added meanwhile can join the line.
                if busy { Button(title) { filter(open) }.buttonStyle(SecondButtonStyle()).accessibilityIdentifier("filter-files") }
                else { Button(title) { filter(open) }.buttonStyle(MainButtonStyle()).accessibilityIdentifier("filter-files") }
            }
            if items.count == 1, let one = items.first, one.state != .saved, !one.busy, one.copy != nil {
                button(L("Share the earlier copy", "مشاركة النسخة السابقة"), [one]).buttonStyle(SecondButtonStyle())
            }
            if !ready.isEmpty {
                let title = ready.count == 1 ? L("Share or save", "مشاركة أو حفظ") : L("Share or save (\(ready.count))", "مشاركة أو حفظ (\(ready.count))")
                if !busy && open.isEmpty { button(title, ready).buttonStyle(MainButtonStyle()) } else { button(title, ready).buttonStyle(SecondButtonStyle()) }
            }
        }
        .padding(.horizontal, Theme.margin).padding(.vertical, 12).frame(maxWidth: 620).frame(maxWidth: .infinity)
        .sensoryFeedback(.success, trigger: ready.count) { $1 > $0 }
        .confirmationDialog(L("Replace copies you haven’t saved?", "هل تريد استبدال نسخ لم تحفظها؟"), isPresented: Binding { replacing != nil } set: { if !$0 { replacing = nil } }, titleVisibility: .visible, presenting: replacing) { items in
            Button(L("Replace", "استبدال"), role: .destructive) { list.filter(items) }
            Button(L("Cancel", "إلغاء"), role: .cancel) {}
        }
    }
    private func filter(_ open: [FileItem]) {
        if open.contains(where: { $0.copy != nil && !$0.shared }) { replacing = open } else { list.filter(open) }
    }
    private func button(_ title: String, _ ready: [FileItem]) -> some View {
        Button { share(ready) } label: { Label(title, systemImage: "square.and.arrow.up") }.accessibilityIdentifier("share-files")
    }

    private var progress: some View {
        let many = list.lined > 1 && items.count > 1
        let part = many ? list.share : items.first { $0.state == .saving }?.progress ?? 0, waits = !items.contains { $0.state == .saving }
        return HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 7) {
                HStack {
                    Text(waits ? L("Waiting", "في الانتظار") : L("Filtering…", "جارٍ الترشيح…")).font(.subheadline.weight(.semibold))
                    Spacer(minLength: 8)
                    Text(many ? L("\(min(list.through + 1, list.lined)) of \(list.lined)", "\(min(list.through + 1, list.lined)) من \(list.lined)") : percent(part)).font(.subheadline).monospacedDigit().foregroundStyle(Color.detail)
                }
                ProgressView(value: part).tint(.sukut)
            }.accessibilityElement(children: .combine).accessibilityValue(percent(part))
            Button(L("Stop", "إيقاف")) { list.stop(items) }.font(.headline).foregroundStyle(Color.sukut).padding(.horizontal, 16).frame(minHeight: 48)
                .background(Color.fill, in: .capsule).buttonStyle(PressStyle()).accessibilityIdentifier("stop-files")
        }.padding(.leading, 18).padding(.trailing, 8).padding(.vertical, 8).glassEffect(.regular, in: .rect(cornerRadius: 30, style: .continuous))
    }
}
