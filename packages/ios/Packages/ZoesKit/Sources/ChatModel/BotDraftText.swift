import Domain
import Wire

/// What a bot would be changed to, in words, for the card that asks for it.
public enum BotDraftText {
    public struct Line: Hashable, Sendable, Identifiable {
        public let label: String
        public let was: String
        public let now: String

        public var id: String { label }
    }

    /// The settings that change.
    public static func lines(_ bot: BotDraft) -> [Line] {
        zip(settings(bot.was ?? bot.now), settings(bot.now)).filter { $0.1 != $1.1 }.map { Line(label: $1.0, was: $0.1, now: $1.1) }
    }

    private static func settings(_ s: BotDraft.Settings) -> [(String, String)] {
        let runs = [AgentName.full(s.provider) ?? s.provider, s.model.map(modelName), s.effort.map(ModelPill.effortLabel)].compactMap { $0 }
        return [("Name", s.name), ("Agent", runs.joined(separator: ", ")), ("Access", AccessPill.label(s.access)), ("Project", s.project.map(FileText.baseName) ?? "None")]
    }
}
