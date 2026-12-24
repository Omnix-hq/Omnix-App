import OmuxSessions
import SwiftUI
#if os(iOS)
import CoreTransferable
import PhotosUI
import Vision
import UIKit
import UIKit.UIGestureRecognizerSubclass
import UniformTypeIdentifiers
#endif

private typealias ViewState<Value> = SwiftUI.State<Value>

private let controlAccent = Color(uiColor: UIColor { traits in
    traits.userInterfaceStyle == .dark
        ? UIColor(red: 205 / 255, green: 223 / 255, blue: 243 / 255, alpha: 1)
        : UIColor(red: 40 / 255, green: 73 / 255, blue: 110 / 255, alpha: 1)
})
private let terminalBackground = Color(red: 23 / 255, green: 35 / 255, blue: 51 / 255)

@MainActor
struct ControlView: View {
    private struct ResumeTerminal {
        let account: UUID?
        let device: String
        let id: UUID
    }

    private static var terminalToResume: ResumeTerminal?
    @ViewState private var connection: MobileConnection
    @ViewState private var account: PhoneAccount
    @ViewState private var showInbox: Bool
    @ViewState private var reconnectTo: ResumeTerminal?
    @ViewState private var restoredTerminal: UUID?
    @ViewState private var showsNotifications = false
    @Environment(\.scenePhase) private var scenePhase

    private let workspaceUser: UUID?
    private let close: () -> Void

    init(identity: WorkspaceIdentity?, showInbox: Bool,
         refreshIdentity: @escaping @MainActor () async -> WorkspaceIdentity?, close: @escaping () -> Void) {
        _account = ViewState(initialValue: PhoneAccount(workspaceIdentity: identity, refreshIdentity: refreshIdentity))
        _connection = ViewState(initialValue: MobileConnection(notificationAccount: identity?.userID))
        _showInbox = ViewState(initialValue: showInbox)
        workspaceUser = identity?.userID
        if !showInbox {
            if let target = Self.terminalToResume, target.account == identity?.userID {
                _reconnectTo = ViewState(initialValue: target)
            }
            Self.terminalToResume = nil
        }
        self.close = close
    }

    var body: some View {
        NavigationStack {
            Group {
                if connection.state == .connected {
                    TerminalList(connection: connection, account: account, showInbox: $showInbox,
                                 close: close, switchFromTerminal: switchFromTerminal)
                        .navigationDestination(item: $restoredTerminal) { id in
                            TerminalDetail(connection: connection, terminalID: id, title: "Terminal") {
                                switchFromTerminal(id)
                            }
                        }
                } else {
                    DevicesView(connection: connection, account: account, close: close)
                }
            }
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        showsNotifications = true
                    } label: {
                        Label("Omux notifications", systemImage: connection.notifications.contains { !$0.read } ? "bell.badge" : "bell")
                    }
                }
            }
        }
        .id(connection.state == .connected)
        .tint(controlAccent)
        .sheet(isPresented: $showsNotifications) {
            MobileNotificationsView(connection: connection) { terminal in
                showsNotifications = false
                restoredTerminal = terminal
            }
        }
        .onChange(of: connection.state) { _, state in
            if state == .disconnected {
                restoredTerminal = nil
            } else if state == .connected, let target = reconnectTo {
                reconnectTo = nil
                if target.device == pairingFingerprint, connection.terminals.contains(where: { $0.id == target.id }) {
                    restoredTerminal = target.id
                }
            }
        }
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            connection.reconnectToSavedMac()
            while !Task.isCancelled {
                if connection.state == .disconnected {
                    await account.refreshDevices()
                }
                try? await Task.sleep(for: .seconds(8))
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background {
                if let id = connection.selected, let device = pairingFingerprint, connection.remembersMac {
                    reconnectTo = ResumeTerminal(account: workspaceUser, device: device, id: id)
                }
                connection.disconnect()
            }
        }
        .onDisappear { connection.disconnect() }
    }

    private var pairingFingerprint: String? {
        (try? SessionPairing(link: connection.pairingLink))?.pairingFingerprint
    }

    private func switchFromTerminal(_ id: UUID) {
        if connection.remembersMac, let device = pairingFingerprint,
           connection.terminals.contains(where: { $0.id == id }) {
            Self.terminalToResume = ResumeTerminal(account: workspaceUser, device: device, id: id)
        }
        close()
    }
}

private struct MobileNotificationsView: View {
    private struct Request {
        let event: MobileTerminalNotification
        let review: CommandPermissionReview
    }

    let connection: MobileConnection
    let openTerminal: (UUID) -> Void
    @Environment(\.dismiss) private var dismiss
    @ViewState private var clearsHistory = false
    @ViewState private var request: Request?
    @ViewState private var showsRequest = false
    @ViewState private var notice: String?
    @ViewState private var showsNotice = false

    @ViewState private var unreadOnly = false

    private var unreadCount: Int { connection.notifications.filter { !$0.read }.count }

    private func group(_ event: MobileTerminalNotification) -> String {
        let calendar = Calendar.current
        if calendar.isDateInToday(event.date) { return "Today" }
        if calendar.isDateInYesterday(event.date) { return "Yesterday" }
        return "Earlier"
    }

    private func row(_ event: MobileTerminalNotification) -> some View {
        Button {
            connection.markNotificationRead(event.id)
            open(event)
        } label: {
            VStack(alignment: .leading, spacing: 5) {
                HStack {
                    if !event.read {
                        Circle().fill(Color.accentColor).frame(width: 8, height: 8)
                    }
                    Text(event.title.isEmpty ? "Mac terminal" : event.title)
                        .fontWeight(event.read ? .regular : .semibold)
                        .lineLimit(2)
                    Spacer(minLength: 6)
                    Text(event.date, style: Calendar.current.isDateInToday(event.date) ? .time : .date)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Text(event.detail)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityValue(event.read ? "Read" : "Unread")
        .swipeActions {
            Button("Delete", role: .destructive) { connection.deleteNotifications(event.id) }
            if !event.read { Button("Mark as read") { connection.markNotificationRead(event.id) } }
        }
    }

    var body: some View {
        let entries = connection.notifications.filter { !unreadOnly || !$0.read }.sorted { $0.date > $1.date }
        NavigationStack {
            VStack(spacing: 0) {
                Picker("Show notifications", selection: $unreadOnly) {
                    Text("All (\(connection.notifications.count))").tag(false)
                    Text("Unread (\(unreadCount))").tag(true)
                }
                .pickerStyle(.segmented)
                .padding()
                if entries.isEmpty {
                    ContentUnavailableView(unreadOnly ? "You’re caught up" : "No notifications yet",
                        systemImage: "bell",
                        description: Text(unreadOnly ? "Switch to All to see earlier updates." : "Updates from your Mac will appear here."))
                } else {
                    List {
                        ForEach(["Today", "Yesterday", "Earlier"], id: \.self) { section in
                            let items = entries.filter { group($0) == section }
                            if !items.isEmpty {
                                Section(section) {
                                    ForEach(items) { event in row(event) }
                                }
                            }
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("Notifications")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        Button("Mark all as read") { connection.markAllNotificationsRead() }
                            .disabled(unreadCount == 0)
                        Button("Clear all", role: .destructive) { clearsHistory = true }
                            .disabled(connection.notifications.isEmpty)
                    } label: {
                        Label("Notification options", systemImage: "ellipsis.circle")
                    }
                    .disabled(connection.notifications.isEmpty)
                }
            }
            .confirmationDialog("Clear all Omux notifications?", isPresented: $clearsHistory, titleVisibility: .visible) {
                Button("Clear all", role: .destructive) { connection.deleteNotifications() }
            }
            .alert("Codex permission request", isPresented: $showsRequest, presenting: request) { request in
                Button("Allow") { decide(request, approve: true) }
                Button("Disallow", role: .destructive) { decide(request, approve: false) }
                Button("Cancel", role: .cancel) {}
            } message: { request in
                Text(request.review.summary)
            }
            .alert("Omux notification", isPresented: $showsNotice) {
                Button("Done", role: .cancel) {}
            } message: {
                Text(notice ?? "")
            }
        }
    }

    private func open(_ event: MobileTerminalNotification) {
        if event.action == "permission" {
            guard let review = connection.currentPermission(for: event) else {
                display("Review this permission request in Omux on your Mac.")
                return
            }
            request = Request(event: event, review: review)
            showsRequest = true
        } else if connection.terminals.contains(where: { $0.id == event.terminal }) {
            openTerminal(event.terminal)
        } else {
            display(event.detail)
        }
    }

    private func decide(_ request: Request, approve: Bool) {
        Task {
            do {
                try await connection.decidePermission(for: request.event, review: request.review, approve: approve)
                display(approve ? "Permission allowed." : "Permission disallowed.")
            } catch {
                display(error.localizedDescription)
            }
        }
    }

    private func display(_ message: String) {
        notice = message
        showsNotice = true
    }
}

private struct ReturnToOmnix: View {
    let close: () -> Void

    var body: some View {
        Button(action: close) {
            Label("Omnix", systemImage: "chevron.backward")
                .labelStyle(.titleAndIcon)
                .frame(minHeight: 44)
        }
        .accessibilityLabel("Return to Omnix")
    }
}

private struct OmuxAccountAvatar: View {
    let account: PhoneAccount

    private var initials: String {
        let name = account.workspaceProfile?.name ?? ""
        return String(name.split(whereSeparator: \.isWhitespace).prefix(2).compactMap(\.first)).uppercased()
    }

    var body: some View {
        ZStack {
            Circle().fill(controlAccent.opacity(0.14))
            Text(initials.isEmpty ? "O" : initials)
                .font(.caption.weight(.bold))
            #if os(iOS)
            if let data = account.workspaceProfile?.photoData, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill()
            } else if let url = account.workspaceProfile?.photoURL {
                AsyncImage(url: url) { phase in
                    phase.image?.resizable().scaledToFill()
                }
            }
            #endif
        }
        .frame(width: 34, height: 34)
        .clipShape(Circle())
        .frame(minWidth: 44, minHeight: 44)
        .contentShape(Rectangle())
        .accessibilityLabel("Account")
    }
}

private struct DevicesView: View {
    let connection: MobileConnection
    let account: PhoneAccount
    let close: () -> Void

    var body: some View {
        List {
            if connection.remembersMac && connection.state != .connecting {
                Section {
                    Button {
                        connection.connect()
                    } label: {
                        Label("Reconnect to saved Mac", systemImage: "desktopcomputer")
                    }
                }
            }
            Section("Pair a Mac") {
                PairingForm(connection: connection)
                    .padding(.vertical, 8)
            }
            Section("Your Macs") {
                if account.checking {
                    ProgressView("Checking for Macs…")
                }
                if account.needsAuthorization || !account.isSignedIn {
                    Button("Sign in with Omnix to find Macs", action: close)
                }
                ForEach(account.devices) { device in
                    Label(device.name, systemImage: "desktopcomputer")
                }
                if account.isSignedIn && account.devices.isEmpty && !account.checking && account.error == nil {
                    Text("Enable Mobile Access on a Mac signed in to this account.")
                        .foregroundStyle(.secondary)
                }
                if let error = account.error {
                    Text(error).foregroundStyle(.secondary)
                }
            }
        }
        .navigationTitle("Omux")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await account.refreshDevices() }
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                ReturnToOmnix(close: close)
            }
            ToolbarItem(placement: .primaryAction) {
                NavigationLink {
                    MobileAccountView(account: account, close: close)
                } label: {
                    OmuxAccountAvatar(account: account)
                }
            }
        }
    }
}

private struct MobileAccountView: View {
    let account: PhoneAccount
    let close: () -> Void
    @AppStorage("terminalTextSize") private var textSize = 14
    @AppStorage("followTerminalOutput") private var followOutput = true

    var body: some View {
        Form {
            Section("Omnix") {
                if account.isSignedIn {
                    Label(account.workspaceProfile?.name ?? "Signed in with Omnix", systemImage: "person.crop.circle")
                    Button("Manage in Omnix", action: close)
                } else {
                    Button("Back to Omnix", action: close)
                }
                if let error = account.error {
                    Text(error).foregroundStyle(.secondary)
                }
            }
            Section("Terminal") {
                Stepper("Text Size · \(textSize)", value: $textSize, in: 11...22)
                Toggle("Follow New Output", isOn: $followOutput)
            }
            Section("Remote Access") {
                Link("Set Up Tailscale", destination: URL(string: "https://tailscale.com/download/ios")!)
                Link("Connect Tailscale When Omnix Opens",
                     destination: URL(string: "https://tailscale.com/docs/features/mac-ios-shortcuts/#tailnet-management")!)
            }
        }
        .navigationTitle("Account")
    }
}

private struct PairingForm: View {
    @Bindable var connection: MobileConnection
    @ViewState private var showsScanner = false
    @ViewState private var scannerError: String?
    #if os(iOS)
    @ViewState private var pairingPhoto: PhotosPickerItem?
    #endif

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("On your Mac, open Omux → Mobile Access and create a pairing invitation.")
                .foregroundStyle(.secondary)

            #if os(iOS)
            Button {
                showsScanner = true
            } label: {
                Label("Scan QR Code", systemImage: "qrcode.viewfinder")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .controlSize(.large)
            .disabled(connection.state == .connecting)
            .sheet(isPresented: $showsScanner) {
                NavigationStack {
                    PairingScanner { result in
                        showsScanner = false
                        switch result {
                        case .success(let link):
                            scannerError = nil
                            connection.pairingLink = link
                            connection.connect()
                        case .failure(let error):
                            scannerError = error.localizedDescription
                        }
                    }
                    .navigationTitle("Scan Pairing Code")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel") { showsScanner = false }
                        }
                    }
                }
            }
            PhotosPicker(selection: $pairingPhoto, matching: .images) {
                Label("Choose a QR photo", systemImage: "photo").frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .controlSize(.large)
            .disabled(connection.state == .connecting)
            .task(id: pairingPhoto) {
                guard let photo = pairingPhoto else { return }
                let data = try? await photo.loadTransferable(type: Data.self)
                let link = await Task.detached(priority: .userInitiated) { () -> String? in
                    guard let data else { return nil }
                    let scan = VNDetectBarcodesRequest()
                    scan.symbologies = [.qr]
                    try? VNImageRequestHandler(data: data, options: [:]).perform([scan])
                    return scan.results?.compactMap { $0.payloadStringValue }.first { (try? SessionPairing(link: $0)) != nil }
                }.value
                guard !Task.isCancelled, connection.state != .connecting, !showsScanner else { return }
                pairingPhoto = nil
                guard let link else {
                    scannerError = "Choose a clear photo of the QR code in Mobile Access."
                    return
                }
                connection.pairingLink = link
                connection.connect()
            }
            #endif

            SecureField("Pairing link", text: $connection.pairingLink)
                #if os(iOS)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled(true)
                #endif
                .textFieldStyle(.roundedBorder)
                .disabled(connection.state == .connecting)
                .onChange(of: connection.pairingLink) { _, _ in scannerError = nil }
                .onSubmit { connection.connect() }

            if let error = scannerError ?? connection.connectionError {
                Label(error, systemImage: "exclamationmark.circle")
                    .font(.footnote)
                    .accessibilityAddTraits(.updatesFrequently)
            }

            if connection.state == .connecting {
                VStack(alignment: .leading, spacing: 8) {
                    if let code = connection.confirmationCode {
                        Text("Enter this code in Mobile Access on your Mac.")
                        Text(code)
                            .font(.title.monospacedDigit().weight(.semibold))
                            .accessibilityLabel(code.map(String.init).joined(separator: " "))
                    } else {
                        ProgressView("Connecting to Mac…")
                    }
                    Button("Cancel") { connection.disconnect() }
                        .frame(minHeight: 44)
                }
                .accessibilityElement(children: .contain)
            } else {
                Button {
                    scannerError = nil
                    connection.connect()
                } label: {
                    Text("Connect")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .disabled(connection.pairingLink.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                if connection.remembersMac {
                    Button("Forget Mac", role: .destructive) { connection.forgetMac() }
                        .font(.footnote)
                }
            }
        }
        .buttonStyle(.borderless)
    }
}

private struct TerminalList: View {
    let connection: MobileConnection
    let account: PhoneAccount
    @Binding var showInbox: Bool
    let close: () -> Void
    let switchFromTerminal: (UUID) -> Void
    @ViewState private var search = ""

    private var matchingTerminals: [TerminalSessionInfo] {
        let terminals = showInbox ? connection.terminals.filter { inboxStatus($0) != nil } : connection.terminals
        guard !search.isEmpty else { return terminals }
        return terminals.filter {
            $0.title.localizedCaseInsensitiveContains(search)
            || $0.gitBranch?.localizedCaseInsensitiveContains(search) == true
            || $0.workspacePath?.localizedCaseInsensitiveContains(search) == true
            || $0.directory.localizedCaseInsensitiveContains(search)
        }
    }

    private func inboxStatus(_ terminal: TerminalSessionInfo) -> String? {
        guard terminal.isRunning else { return nil }
        switch terminal.activity {
        case "blocked": return "Needs input"
        case "done": return "Done"
        case "error": return "Failed"
        default: return nil
        }
    }

    var body: some View {
        List {
            Picker("Terminal view", selection: $showInbox) {
                Text("All terminals").tag(false)
                Text("Agent inbox").tag(true)
            }
            .pickerStyle(.segmented)
            .onChange(of: showInbox) { _, _ in search = "" }

            if matchingTerminals.isEmpty {
                ContentUnavailableView(
                    showInbox ? "No Agent Updates" : "No Terminals", systemImage: showInbox ? "tray" : "terminal",
                    description: Text(search.isEmpty
                        ? (showInbox ? "Sessions that need input, finish, or fail appear here." : "Open a terminal in omux on your Mac.")
                        : "Try searching for a different title or folder.")
                )
            }

            ForEach(matchingTerminals) { terminal in
                terminalRow(terminal)
            }
        }
        .navigationTitle(showInbox ? "Agent Inbox" : "Terminals")
        .searchable(text: $search, prompt: "Find a terminal")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                ReturnToOmnix(close: close)
            }
            ToolbarItemGroup(placement: .primaryAction) {
                NavigationLink {
                    MobileAccountView(account: account, close: close)
                } label: {
                    OmuxAccountAvatar(account: account)
                }
                Button("Devices") { connection.disconnect() }
            }
        }
    }

    private func terminalRow(_ terminal: TerminalSessionInfo) -> some View {
        NavigationLink {
            TerminalDetail(connection: connection, terminalID: terminal.id, title: terminal.title) {
                switchFromTerminal(terminal.id)
            }
        } label: {
            VStack(alignment: .leading, spacing: 5) {
                Label(terminal.title.isEmpty ? "Terminal" : terminal.title, systemImage: "terminal")
                    .font(.headline)
                    .lineLimit(1)
                if let branch = terminal.gitBranch {
                    Label(branch, systemImage: "arrow.triangle.branch").font(.caption.monospaced())
                }
                if let root = terminal.workspacePath, root != terminal.directory {
                    Text(root).font(.caption.monospaced()).foregroundStyle(.secondary)
                }
                Text(terminal.directory).font(.caption.monospaced()).foregroundStyle(.secondary)
                let status = inboxStatus(terminal) ?? (!terminal.isRunning ? "Exited" :
                    (terminal.activity == "idle" ? "Idle" : "Running"))
                Text(status).font(.caption.weight(.medium))
                    .padding(.horizontal, 9).padding(.vertical, 4)
                    .background(.secondary.opacity(0.12), in: Capsule())
            }
            .padding(.vertical, 5)
        }
    }
}

private struct TerminalOutputEnd: PreferenceKey {
    static let defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

private struct TerminalDetail: View {
    let connection: MobileConnection
    let terminalID: UUID
    let title: String
    let switchMode: () -> Void
    @ViewState private var input = ""
    @ViewState private var inputExpanded = false
    @ViewState private var confirmsOmnixCli = false
    @ViewState private var showsWorkspaceUpload = false
    @AppStorage("terminalTextSize") private var textSize = 14
    @ScaledMetric(relativeTo: .body) private var fontScale = 1.0
    @AppStorage("followTerminalOutput") private var followOutput = true
    @ViewState private var atLatestOutput = true

    private var terminal: TerminalSessionInfo? {
        connection.terminals.first { $0.id == terminalID }
    }

    private var canSend: Bool {
        terminal?.isRunning == true && !connection.sending && !connection.isViewOnly && connection.outputError == nil
    }

    private var canStartOmnixCli: Bool {
        canSend && terminal?.activity != "working" && terminal?.activity != "blocked"
    }

    var body: some View {
        VStack(spacing: 0) {
            if let screen = connection.screen, screen.session.id == terminalID {
                let visibleLines = screen.lines.reversed().drop(while: \.isEmpty).reversed()
                let output = ((screen.scrollback ?? []) + visibleLines).joined(separator: "\n")
                GeometryReader { viewport in
                    ScrollViewReader { proxy in
                        TerminalOutputScrollView(width: viewport.size.width) {
                            VStack(alignment: .leading, spacing: 0) {
                                Text(verbatim: output)
                                    .font(.system(size: Double(textSize) * fontScale, design: .monospaced))
                                    .lineSpacing(2)
                                    .fixedSize(horizontal: true, vertical: true)
                                    .textSelection(.enabled)
                                Color.clear.frame(width: 1, height: 1).id("latest")
                                    .background {
                                        GeometryReader { marker in
                                            Color.clear.preference(key: TerminalOutputEnd.self,
                                                                   value: marker.frame(in: .named("terminal-output")).maxY)
                                        }
                                    }
                            }
                            .padding(16)
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                        .background(terminalBackground)
                        .foregroundStyle(.white)
                        .coordinateSpace(name: "terminal-output")
                        .onChange(of: output, initial: true) { _, _ in
                            if followOutput && atLatestOutput { proxy.scrollTo("latest", anchor: .bottomLeading) }
                        }
                        .onPreferenceChange(TerminalOutputEnd.self) { bottom in
                            atLatestOutput = bottom <= viewport.size.height + 16
                        }
                        .toolbar {
                            Menu {
                                Button("Start Omnix CLI", systemImage: "terminal") { confirmsOmnixCli = true }
                                    .disabled(!canStartOmnixCli)
                                #if os(iOS)
                                if screen.session.supportsWorkspaceUploads == true {
                                    Button("Upload to Mac", systemImage: "square.and.arrow.up") { showsWorkspaceUpload = true }
                                        .disabled(!canSend)
                                }
                                Button("Copy Output") { UIPasteboard.general.string = output }
                                #endif
                                Button("Jump to Latest") {
                                    atLatestOutput = true
                                    proxy.scrollTo("latest", anchor: .bottomLeading)
                                }
                                Button("Increase Text Size") { textSize = min(22, textSize + 1) }
                                Button("Decrease Text Size") { textSize = max(11, textSize - 1) }
                                Toggle("Follow New Output", isOn: $followOutput)
                            } label: {
                                Label("Terminal Options", systemImage: "ellipsis.circle")
                            }
                        }
                    }
                }
            } else if let reason = connection.outputError {
                ContentUnavailableView("Output Unavailable", systemImage: "lock", description: Text(reason))
            } else if terminal != nil {
                ProgressView("Loading terminal…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ContentUnavailableView("Terminal Closed", systemImage: "terminal")
            }

            if let terminal {
                Divider()
                if connection.isViewOnly {
                    Label(connection.accessNotice ?? "View-only access", systemImage: "eye")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(12)
                } else if terminal.isRunning && terminal.codexAction == "permission" && terminal.canApproveCodexPermission == true {
                    approvalControls
                } else if terminal.isRunning && connection.outputError == nil && !terminal.needsMacReview {
                    controls
                } else if terminal.isRunning {
                    EmptyView()
                } else {
                    Text("Shell exited")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding()
                }
            }
        }
        .navigationTitle(terminal?.title ?? title)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showsWorkspaceUpload) {
            if let terminal {
                PhoneWorkspaceUpload(connection: connection, terminal: terminal)
            }
        }
        #endif
        .toolbar {
            ToolbarItem(placement: .primaryAction) { ReturnToOmnix(close: switchMode) }
        }
        .alert("Start Omnix CLI", isPresented: $confirmsOmnixCli) {
            Button("Cancel", role: .cancel) {}
            Button("Run omnix") {
                guard canStartOmnixCli else { return }
                Task { _ = await connection.send(Data("omnix\r".utf8), to: terminalID) }
            }
        } message: {
            Text("Run omnix in this Mac terminal. Make sure it’s at a shell prompt.")
        }
        .onAppear {
            connection.select(terminalID)
            input = connection.draft(for: terminalID)
        }
        .onChange(of: input) { _, value in
            connection.updateDraft(value, for: terminalID)
        }
        .onDisappear { connection.select(nil) }
    }

    @ViewState private var decisionError: String?

    private var approvalControls: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let attention = terminal?.attentionID, let review = terminal?.commandPermissionReview,
               connection.screen?.session.attentionID == attention,
               connection.screen?.session.commandPermissionReview == review {
                Text(review.summary).font(.footnote)
                if let decisionError { Text(decisionError).font(.footnote).foregroundStyle(.secondary) }
                HStack {
                    Button("Disallow") { decide(false, attention, review) }
                    Button("Allow Once") { decide(true, attention, review) }
                }
                .disabled(!canSend)
                .buttonStyle(.bordered)
                .onChange(of: review) { _, _ in decisionError = nil }
            } else {
                Text("Review this request on your Mac.").font(.footnote)
            }
        }
        .padding(12)
    }

    private func decide(_ allow: Bool, _ attention: UUID, _ review: CommandPermissionReview) {
        decisionError = nil
        Task {
            do {
                try await connection.decidePermission(in: terminalID, attention: attention, review: review, approve: allow)
            } catch { decisionError = error.localizedDescription }
        }
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let error = connection.inputError {
                Text(error)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            ScrollView(.horizontal) {
                HStack {
                    terminalKey("Return", "\r")
                    terminalKey("Ctrl-C", "\u{03}")
                    terminalKey("Esc", "\u{1B}")
                    terminalKey("↑", "\u{1B}[A").accessibilityLabel("Up arrow")
                    terminalKey("↓", "\u{1B}[B").accessibilityLabel("Down arrow")
                    terminalKey("Tab", "\t")
                    terminalKey("Left", "\u{1B}[D")
                    terminalKey("Right", "\u{1B}[C")
                    terminalKey("Ctrl-L", "\u{0C}")
                }
            }
            .font(.system(.footnote, design: .monospaced))
            .buttonStyle(.bordered)
            .disabled(!canSend)

            HStack(alignment: inputExpanded ? .top : .center) {
                TextField("Command or reply", text: $input, axis: inputExpanded ? .vertical : .horizontal)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled(true)
                    .submitLabel(.send)
                    #endif
                    .textFieldStyle(.roundedBorder)
                    .lineLimit(inputExpanded ? 4...8 : 1...1)
                    .onSubmit(sendInput)
                Button {
                    inputExpanded.toggle()
                } label: {
                    Label(inputExpanded ? "Collapse command editor" : "Expand command editor",
                          systemImage: inputExpanded
                          ? "arrow.down.right.and.arrow.up.left"
                          : "arrow.up.left.and.arrow.down.right")
                        .labelStyle(.iconOnly)
                        .frame(minWidth: 28, minHeight: 32)
                }
                .buttonStyle(.bordered)
                Button(action: sendInput) {
                    Label("Send", systemImage: "arrow.up")
                        .labelStyle(.iconOnly)
                    .frame(minWidth: 28, minHeight: 32)
                }
                .buttonStyle(.borderedProminent)
                .disabled(!canSend || input.isEmpty)
            }
        }
        .padding(12)
    }

    private func terminalKey(_ label: String, _ value: String) -> some View {
        Button(label) {
            Task { _ = await connection.send(Data(value.utf8), to: terminalID) }
        }
    }

    private func sendInput() {
        guard canSend, !input.isEmpty else { return }
        let submitted = input
        Task {
            if await connection.send(Data((submitted + "\r").utf8), to: terminalID), input == submitted {
                input = ""
            }
        }
    }
}

private struct TerminalOutputScrollView<Content: View>: View {
    let width: CGFloat
    @ViewBuilder let content: () -> Content

    var body: some View {
        #if os(iOS)
        ScrollView(.horizontal) {
            ScrollView(.vertical) {
                content().background(TerminalScrollGesture())
            }
            .frame(minWidth: width)
        }
        #else
        ScrollView([.vertical, .horizontal], content: content)
        #endif
    }
}

#if os(iOS)
private struct PhoneWorkspaceUpload: View {
    private enum Source {
        case document(URL)
        case photo(PhotosPickerItem, Int)

        var label: String {
            switch self {
            case .document(let url): url.lastPathComponent
            case .photo(_, let index): "Media \(index)"
            }
        }

        func open() async throws -> (url: URL, name: String, cleanup: URL?) {
            switch self {
            case .document(let url):
                return (url, url.lastPathComponent, nil)
            case .photo(let item, _):
                guard let photo = try await item.loadTransferable(type: UploadPhoto.self) else {
                    throw RemoteSessionError.rejected("Your phone couldn’t open this photo or video.")
                }
                return (photo.url, photo.url.lastPathComponent, photo.url.deletingLastPathComponent())
            }
        }
    }

    private struct UploadPhoto: Transferable {
        let url: URL

        static var transferRepresentation: some TransferRepresentation {
            FileRepresentation(importedContentType: .image) { try copyMedia($0) }
            FileRepresentation(importedContentType: .movie) { try copyMedia($0) }
        }

        private static func copyMedia(_ received: ReceivedTransferredFile) throws -> Self {
            if let size = try received.file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
               size > 64 * 1024 * 1024 {
                throw RemoteSessionError.rejected("Choose a photo or video up to 64 MB.")
            }
            let directory = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
            let destination = directory.appending(component: received.file.lastPathComponent)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
            do {
                try FileManager.default.copyItem(at: received.file, to: destination)
            } catch {
                try? FileManager.default.removeItem(at: directory)
                throw error
            }
            return Self(url: destination)
        }
    }

    let connection: MobileConnection
    let terminal: TerminalSessionInfo
    @Environment(\.dismiss) private var dismiss
    @ViewState private var photos: [PhotosPickerItem] = []
    @ViewState private var documents = false
    @ViewState private var sources: [Source] = []
    @ViewState private var index = 0
    @ViewState private var folder = ""
    @ViewState private var working = false
    @ViewState private var bytes = 0
    @ViewState private var conflictName: String?
    @ViewState private var revealsConflict = false
    @ViewState private var error: String?
    @ViewState private var message: String?
    @ViewState private var retryConflict: RemoteTerminalClient.UploadConflict = .ask

    var body: some View {
        NavigationStack {
            Form {
                Section("Destination on Mac") {
                    Text(terminal.directory).font(.footnote.monospaced())
                    TextField("Subfolder (optional)", text: $folder)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .disabled(working || index > 0)
                }
                Section {
                    PhotosPicker(selection: $photos, matching: .any(of: [.images, .videos])) {
                        Label("Photos and Videos", systemImage: "photo")
                    }
                    Button("Choose Files", systemImage: "folder") { documents = true }
                }
                .disabled(working)
                if sources.indices.contains(index) {
                    Section("\(index + 1) of \(sources.count)") {
                        Text(sources[index].label)
                        if working {
                            ProgressView(bytes == 0 ? "Preparing…" : "\((bytes + 1023) / 1024) KB sent")
                        } else if let error {
                            Text(error).foregroundStyle(.secondary)
                            Button("Retry") { send(retryConflict) }
                            Button("Skip") { advance() }
                        } else {
                            Button("Upload") { send(.ask) }
                        }
                    }
                }
                if let message { Text(message) }
            }
            .navigationTitle("Upload to Mac")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { dismiss() }.disabled(working)
                }
            }
            .interactiveDismissDisabled(working)
            .onChange(of: photos) { _, items in
                guard !items.isEmpty else { return }
                select(items.enumerated().map { .photo($0.element, $0.offset + 1) })
                photos = []
            }
            .fileImporter(isPresented: $documents, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
                do { select(try result.get().map(Source.document)) }
                catch { message = error.localizedDescription }
            }
            .confirmationDialog("A file named \(conflictName ?? "") already exists",
                                isPresented: $revealsConflict, titleVisibility: .visible) {
                Button("Keep both") { send(.keepBoth) }
                Button("Replace", role: .destructive) { send(.replace) }
                Button("Skip", role: .cancel) { advance() }
            }
        }
    }

    private func select(_ items: [Source]) {
        sources = items
        index = 0
        error = nil
        message = nil
    }

    private func advance() {
        index += 1
        error = nil
        if sources.indices.contains(index) { send(.ask) }
    }

    private func send(_ policy: RemoteTerminalClient.UploadConflict) {
        guard !working, sources.indices.contains(index) else { return }
        let source = sources[index]
        let subfolder = folder
        working = true
        bytes = 0
        error = nil
        retryConflict = policy
        Task {
            do {
                let file = try await source.open()
                defer { if let cleanup = file.cleanup { try? FileManager.default.removeItem(at: cleanup) } }
                let uploaded = try await connection.upload(file.url, named: file.name, to: terminal.id,
                                                           folder: subfolder, conflict: policy) { bytes = $0 }
                working = false
                if let uploaded {
                    message = "Uploaded \(uploaded)"
                    advance()
                } else {
                    conflictName = file.name
                    revealsConflict = true
                }
            } catch {
                working = false
                if case RemoteSessionError.rejected(let reason) = error {
                    self.error = reason
                } else {
                    retryConflict = .ask
                    self.error = "Delivery couldn’t be confirmed. Check the folder on your Mac before retrying."
                }
            }
        }
    }
}

private struct TerminalScrollGesture: UIViewRepresentable {
    func makeUIView(context: Context) -> ScrollContent {
        let content = ScrollContent()
        content.isUserInteractionEnabled = false
        return content
    }

    func updateUIView(_ content: ScrollContent, context: Context) {
        content.configureScrollView()
    }

    static func dismantleUIView(_ content: ScrollContent, coordinator: ()) {
        content.restoreScrollView()
    }

    final class ScrollContent: UIView {
        private weak var scrollView: UIScrollView?
        private weak var horizontalPan: UIPanGestureRecognizer?
        private var previousHorizontalLimit = Int.max
        private var previousTouchTypes: [NSNumber] = []
        private lazy var fingerPan: UIPanGestureRecognizer = {
            let pan = TwoFingerPan(target: self, action: #selector(scrollOutput))
            pan.minimumNumberOfTouches = 2
            pan.maximumNumberOfTouches = 2
            pan.allowedTouchTypes = [NSNumber(value: UITouch.TouchType.direct.rawValue)]
            return pan
        }()

        override func didMoveToWindow() {
            super.didMoveToWindow()
            configureScrollView()
        }

        func configureScrollView() {
            var parent = superview
            while let view = parent, !(view is UIScrollView) {
                parent = view.superview
            }
            guard let scroll = parent as? UIScrollView, scrollView !== scroll else { return }
            restoreScrollView()
            scrollView = scroll
            previousTouchTypes = scroll.panGestureRecognizer.allowedTouchTypes
            // The built-in pan still handles trackpad input and the scroll view remains accessible.
            scroll.panGestureRecognizer.allowedTouchTypes = previousTouchTypes.filter {
                $0.intValue != UITouch.TouchType.direct.rawValue
            }
            scroll.addGestureRecognizer(fingerPan)
            parent = scroll.superview
            while let view = parent, !(view is UIScrollView) {
                parent = view.superview
            }
            if let horizontal = (parent as? UIScrollView)?.panGestureRecognizer {
                horizontalPan = horizontal
                previousHorizontalLimit = horizontal.maximumNumberOfTouches
                horizontal.maximumNumberOfTouches = 1
            }
        }

        func restoreScrollView() {
            if let scrollView {
                scrollView.removeGestureRecognizer(fingerPan)
                scrollView.panGestureRecognizer.allowedTouchTypes = previousTouchTypes
            }
            horizontalPan?.maximumNumberOfTouches = previousHorizontalLimit
            scrollView = nil
            horizontalPan = nil
        }

        @objc private func scrollOutput(_ pan: UIPanGestureRecognizer) {
            guard let scroll = scrollView, pan.numberOfTouches == 2,
                  pan.state == .began || pan.state == .changed else { return }
            let delta = pan.translation(in: scroll.superview).y
            pan.setTranslation(.zero, in: scroll.superview)
            let top = -scroll.adjustedContentInset.top
            let bottom = max(top, scroll.contentSize.height + scroll.adjustedContentInset.bottom - scroll.bounds.height)
            var offset = scroll.contentOffset
            offset.y = min(bottom, max(top, offset.y - delta))
            scroll.setContentOffset(offset, animated: false)
        }
    }

    private final class TwoFingerPan: UIPanGestureRecognizer {
        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
            if state == .began || state == .changed {
                state = .cancelled
            } else {
                super.touchesEnded(touches, with: event)
            }
        }
    }
}
#endif
