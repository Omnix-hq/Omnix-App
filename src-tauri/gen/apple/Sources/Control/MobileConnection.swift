import Foundation
import Observation
import OmuxSessions
import Security
import LocalAuthentication

struct MobileTerminalNotification: Codable, Identifiable {
    let id: UUID
    let terminal: UUID
    let title: String
    let activity: String
    let action: String?
    let date: Date
    var read = false

    var detail: String {
        switch (activity, action) {
        case ("blocked", "permission"): "Codex is waiting for permission."
        case ("blocked", "question"): "Codex is waiting for your answer."
        case ("blocked", "auth"): "Codex needs you to sign in on your Mac."
        case ("blocked", _): "The terminal is waiting for input."
        case ("done", _): "The task finished."
        default: "The task reported an error."
        }
    }
}

@MainActor @Observable
final class MobileConnection {
    enum State {
        case disconnected, connecting, connected
    }

    var pairingLink: String
    private(set) var state: State = .disconnected
    private(set) var terminals: [TerminalSessionInfo] = []
    private(set) var screen: TerminalSnapshot?
    private(set) var confirmationCode: String?
    private(set) var isViewOnly = true
    private(set) var accessNotice: String?
    @ObservationIgnored private var unlockedGrant: UUID?
    @ObservationIgnored private var unlockUntil = ContinuousClock.now
    private(set) var outputError: String?
    private(set) var sending = false
    private(set) var connectionError: String?
    private(set) var inputError: String?
    private(set) var remembersMac: Bool
    private(set) var notifications: [MobileTerminalNotification] = []

    @ObservationIgnored private let client = RemoteTerminalClient()
    @ObservationIgnored private var refreshTask: Task<Void, Never>?
    @ObservationIgnored private var generation = UUID()
    @ObservationIgnored private(set) var selected: UUID?
    @ObservationIgnored private var inputRequest: UUID?
    @ObservationIgnored private var deviceID: String?
    @ObservationIgnored private var drafts: [DraftKey: String] = [:]
    @ObservationIgnored private var notificationKey: String?
    @ObservationIgnored private var deletedNotifications: [UUID] = []
    private let notificationAccount: UUID?

    private struct NotificationHistory: Codable {
        let events: [MobileTerminalNotification]
        let deleted: [UUID]
    }

    private struct DraftKey: Hashable {
        let device: String
        let session: UUID
    }

    init(notificationAccount: UUID?) {
        self.notificationAccount = notificationAccount
        let saved = PairingKeychain.load()
        pairingLink = saved ?? ""
        remembersMac = saved != nil
        client.onDisconnect = { [weak self] error in
            if self?.state == .connected { self?.reset(error: error.localizedDescription) }
        }
        loadNotifications(for: saved.flatMap { try? SessionPairing(link: $0) }?.pairingFingerprint)
    }

    func connect() {
        guard state == .disconnected else { return }
        guard let pairing = try? SessionPairing(link: pairingLink) else {
            connectionError = RemoteSessionError.invalidPairing.localizedDescription
            return
        }
        state = .connecting
        connectionError = nil
        let attempt = generation
        refreshTask = Task { [weak self, client] in
            do {
                let credential = try await client.connect(to: pairing) { [weak self] code in
                    guard self?.generation == attempt else { return }
                    self?.confirmationCode = code
                }
                guard self?.generation == attempt else { return }
                self?.confirmationCode = nil
                self?.isViewOnly = client.isViewOnly
                guard let self, generation == attempt, !Task.isCancelled else { return }
                deviceID = credential.pairingFingerprint
                loadNotifications(for: deviceID)
                pairingLink = credential.link
                if PairingKeychain.save(credential.link) { remembersMac = true }
                while !Task.isCancelled, generation == attempt {
                    try await refresh(on: attempt)
                    try await Task.sleep(for: .milliseconds(750))
                }
            } catch {
                guard let self, generation == attempt, !Task.isCancelled else { return }
                reset(error: error.localizedDescription)
            }
        }
    }

    func reconnectToSavedMac() {
        guard state == .disconnected, let saved = PairingKeychain.load(),
              let pairing = try? SessionPairing(link: saved), !pairing.isInvitation else { return }
        pairingLink = saved
        remembersMac = true
        connect()
    }

    func disconnect() {
        reset(error: nil)
    }

    func resetAccount() {
        disconnect()
        drafts.removeAll()
    }

    func forgetMac() {
        guard state == .disconnected else { return }
        if PairingKeychain.remove() {
            drafts.removeAll()
            loadNotifications(for: nil)
            pairingLink = ""
            remembersMac = false
            connectionError = nil
        } else {
            connectionError = "The saved pairing could not be removed."
        }
    }

    func select(_ id: UUID?) {
        guard selected != id else { return }
        selected = id
        screen = nil
        outputError = nil
        inputError = nil
    }

    func draft(for id: UUID) -> String {
        guard let deviceID else { return "" }
        return drafts[DraftKey(device: deviceID, session: id)] ?? ""
    }

    func updateDraft(_ text: String, for id: UUID) {
        guard let deviceID, selected == id else { return }
        drafts[DraftKey(device: deviceID, session: id)] = text.isEmpty ? nil : text
    }

    private func unlockControl() async throws {
        guard let grant = client.trustedSession else { return }
        let attempt = generation
        if unlockedGrant != grant || ContinuousClock.now >= unlockUntil {
            guard try await LAContext().evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics,
                localizedReason: "Unlock Omux terminal control and enabled agent decisions."),
                attempt == generation, client.trustedSession == grant, !client.isViewOnly else {
                throw RemoteSessionError.rejected("Access changed. Verify again.")
            }
            unlockedGrant = grant
        }
        unlockUntil = .now.advanced(by: .seconds(300))
    }

    func send(_ bytes: Data, to id: UUID) async -> Bool {
        guard state == .connected, !isViewOnly, selected == id, !sending,
              let terminal = terminals.first(where: { $0.id == id && $0.isRunning }),
              !terminal.needsMacReview, terminal.codexAction != "permission" else { return false }
        let request = UUID()
        inputRequest = request
        sending = true
        inputError = nil
        defer {
            if inputRequest == request {
                sending = false
                inputRequest = nil
            }
        }
        do {
            try await unlockControl()
            guard inputRequest == request, selected == id else { return false }
            try await client.send(bytes, to: id, attention: terminal.codexAction == "question" ? terminal.attentionID : nil)
            return inputRequest == request
        } catch {
            if inputRequest == request, selected == id {
                if error is LAError {
                    inputError = "Verify with Face ID or Touch ID to continue."
                } else if case RemoteSessionError.rejected(let reason) = error {
                    inputError = reason
                } else {
                    inputError = "Delivery could not be confirmed. Check the terminal before retrying."
                }
            }
            return false
        }
    }

    func upload(_ file: URL, named name: String, to id: UUID, folder: String,
                conflict: RemoteTerminalClient.UploadConflict, progress: @escaping (Int) -> Void) async throws -> String? {
        guard state == .connected, !sending, !client.isViewOnly, selected == id,
              terminals.contains(where: { $0.id == id && $0.isRunning && $0.supportsWorkspaceUploads == true }) else {
            throw RemoteSessionError.rejected("Open a writable terminal on the connected Mac to upload files.")
        }
        let attempt = generation
        sending = true
        defer { if generation == attempt { sending = false } }
        let bytes = terminals.first { $0.id == id }?.uploadLimitBytes ?? 0
        try await unlockControl()
        guard generation == attempt, selected == id else { throw RemoteSessionError.disconnected }
        return try await client.upload(file, named: name, to: id, folder: folder, conflict: conflict,
                                       limitMB: bytes >= 64 * 1024 * 1024 ? 64 : 16) { bytes in
            if self.generation == attempt { progress(bytes) }
        }
    }

    func markNotificationRead(_ id: UUID) {
        guard let index = notifications.firstIndex(where: { $0.id == id }), !notifications[index].read else { return }
        notifications[index].read = true
        saveNotifications()
    }

    func markAllNotificationsRead() {
        for index in notifications.indices {
            notifications[index].read = true
        }
        saveNotifications()
    }

    func deleteNotifications(_ id: UUID? = nil) {
        deletedNotifications += notifications.filter { id == nil || $0.id == id }.map(\.id)
        deletedNotifications = Array(deletedNotifications.suffix(500))
        notifications.removeAll { id == nil || $0.id == id }
        saveNotifications()
    }

    func currentPermission(for event: MobileTerminalNotification) -> CommandPermissionReview? {
        terminals.first { $0.id == event.terminal && $0.attentionID == event.id && $0.canApproveCodexPermission == true }?
            .commandPermissionReview
    }

    func decidePermission(for event: MobileTerminalNotification, review: CommandPermissionReview, approve: Bool) async throws {
        try await decidePermission(in: event.terminal, attention: event.id, review: review, approve: approve)
    }

    func decidePermission(in id: UUID, attention: UUID, review: CommandPermissionReview, approve: Bool) async throws {
        func current() -> Bool {
            terminals.contains { $0.id == id && $0.attentionID == attention && $0.canApproveCodexPermission == true
                && $0.commandPermissionReview == review }
        }
        guard !sending, !isViewOnly, current() else {
            throw RemoteSessionError.rejected("This request changed. Review the command again.")
        }
        let attempt = generation
        sending = true
        defer { if generation == attempt { sending = false } }
        try await unlockControl()
        guard generation == attempt, current() else { throw RemoteSessionError.disconnected }
        try await client.decideCommandPermission(to: id, attention: attention, review: review, approve: approve)
    }

    private func loadNotifications(for device: String?) {
        notificationKey = device.map { "omux.notifications.\(notificationAccount?.uuidString ?? "paired").\($0)" }
        let history = notificationKey.flatMap { UserDefaults.standard.data(forKey: $0) }
            .flatMap { try? JSONDecoder().decode(NotificationHistory.self, from: $0) }
        notifications = history?.events ?? []
        deletedNotifications = history?.deleted ?? []
    }

    private func saveNotifications() {
        guard let notificationKey,
              let data = try? JSONEncoder().encode(NotificationHistory(events: notifications, deleted: deletedNotifications)) else { return }
        UserDefaults.standard.set(data, forKey: notificationKey)
    }

    private func captureNotifications(_ sessions: [TerminalSessionInfo]) {
        var seen = Set(notifications.map(\.id) + deletedNotifications)
        let additions = sessions.compactMap { terminal -> MobileTerminalNotification? in
            guard terminal.isRunning, let id = terminal.attentionID, let activity = terminal.activity,
                  ["blocked", "done", "error"].contains(activity), seen.insert(id).inserted else { return nil }
            return MobileTerminalNotification(id: id, terminal: terminal.id, title: terminal.title,
                                              activity: activity, action: terminal.codexAction, date: .now)
        }
        if !additions.isEmpty {
            notifications = Array((additions + notifications).prefix(100))
            saveNotifications()
        }
    }

    private func refresh(on attempt: UUID) async throws {
        var sessions = try await client.sessions()
        var ordinals: [UUID: Int] = [:]
        for index in sessions.indices {
            let item = sessions[index]
            let folder = (item.directory as NSString).lastPathComponent
            let name = item.workspaceName ?? (folder.isEmpty ? "Workspace" : folder)
            ordinals[item.workspaceID, default: 0] += 1
            let number = ordinals[item.workspaceID] ?? 1
            sessions[index].title = number == 1 ? name : "\(name) · \(number)"
        }
        guard generation == attempt else { return }
        isViewOnly = client.isViewOnly
        accessNotice = client.accessNotice
        terminals = sessions
        captureNotifications(sessions)
        state = .connected
        guard let id = selected, let terminal = sessions.first(where: { $0.id == id }) else {
            screen = nil
            outputError = nil
            return
        }
        if terminal.needsMacReview {
            screen = nil
            outputError = "Review this request in Omux on your Mac."
            return
        }
        do {
            let snapshot = try await client.screen(for: id)
            guard generation == attempt, selected == id else { return }
            screen = snapshot
            outputError = nil
        } catch RemoteSessionError.rejected(let message) {
            guard generation == attempt, selected == id else { return }
            screen = nil
            outputError = message
        }
    }

    private func reset(error: String?) {
        generation = UUID()
        refreshTask?.cancel()
        refreshTask = nil
        client.disconnect()
        select(nil)
        terminals = []
        sending = false
        inputRequest = nil
        deviceID = nil
        confirmationCode = nil
        unlockedGrant = nil
        isViewOnly = true
        state = .disconnected
        connectionError = error
    }
}

private enum PairingKeychain {
    private static var query: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "app.omux.mobile",
            kSecAttrAccount as String: "paired-mac"
        ]
    }

    static func load() -> String? {
        var request = query
        request[kSecReturnData as String] = true
        var result: CFTypeRef?
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func save(_ link: String) -> Bool {
        let data = Data(link.utf8)
        let update = [kSecValueData as String: data]
        let status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        if status == errSecSuccess { return true }
        guard status == errSecItemNotFound else { return false }

        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    static func remove() -> Bool {
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }
}
