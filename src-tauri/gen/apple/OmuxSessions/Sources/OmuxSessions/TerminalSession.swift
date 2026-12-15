import Foundation

public struct CommandPermissionReview: Codable, Sendable, Equatable {
    public let summary: String
    public let token: Data
}

public struct TerminalSessionInfo: Codable, Sendable, Equatable, Identifiable {
    public let id: UUID
    public let workspaceID: UUID
    public var title: String
    public var workspaceName: String?
    public var workspacePath: String?
    public var gitBranch: String?
    public var uploadLimitBytes: Int?
    public var directory: String
    public var columns: Int
    public var rows: Int
    public var isRunning: Bool
    public var activity: String?
    public var requiresMacReview: Bool?
    public var codexAction: String?
    public var attentionID: UUID?
    public var canApproveCodexPermission: Bool?
    public var supportsWorkspaceUploads: Bool?
    public var commandPermissionReview: CommandPermissionReview?

    public var needsMacReview: Bool {
        requiresMacReview == true || codexAction == "auth"
            || (codexAction == "permission" && canApproveCodexPermission != true)
    }

    public init(id: UUID, workspaceID: UUID, title: String, directory: String,
                columns: Int, rows: Int, isRunning: Bool) {
        self.id = id
        self.workspaceID = workspaceID
        self.title = title
        self.directory = directory
        self.columns = columns
        self.rows = rows
        self.isRunning = isRunning
    }
}

public struct TerminalSnapshot: Codable, Sendable {
    public let session: TerminalSessionInfo
    public let sequence: UInt64
    public let lines: [String]
    public let scrollback: [String]?
}
