import Foundation

/// One change to the settings the desktop app keeps, or a list of them. Only the desktop answers it.
public struct SettingRequest: Codable, Hashable, Sendable {
    /// `list`, `set` or `reset`.
    public var op: String
    public var key: String?
    public var value: String?
    /// Set by pocketd when an agent asked.
    public var byAgent: Bool?
}

public struct SettingRange: Codable, Hashable, Sendable {
    public var min: Int
    public var max: Int
    public var step: Int
    public var unit: String?
}

/// One row of the desktop's Settings.
public struct Setting: Codable, Hashable, Sendable {
    public var key: String
    public var section: String
    public var group: String
    public var label: String
    public var hint: String?
    public var kind: String
    public var value: String
    public var `default`: String
    public var options: [String]?
    public var range: SettingRange?
    public var userOnly: Bool?
}

/// The reply to `setting.request`: every setting for a list, the changed one for a set or reset.
public struct SettingResult: Codable, Hashable, Sendable {
    public var settings: [Setting]?
    public var error: String?
}
