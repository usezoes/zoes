import ChatModel
import DesignSystem
import Stores
import SwiftUI
import Wire

/// The agent's goal in full, with what can be done to it. It closes once the goal is over.
@MainActor
struct GoalSheet: View {
    let store: ChatStore
    /// The last one that stood, so the sheet keeps its height as it closes.
    @State private var goal: Goal
    @Environment(\.dismiss) private var dismiss

    init(store: ChatStore, goal: Goal) {
        self.store = store
        _goal = State(initialValue: goal)
    }

    var body: some View {
        FittedSheet {
            WorkSheetHeader(title: "Goal")
        } content: {
            VStack(alignment: .leading, spacing: 6) {
                if let state = GoalText.state(goal.status) {
                    Text(state).font(Typography.footnote.weight(.medium)).foregroundStyle(Palette.text2.color)
                }
                Text(goal.objective).font(Typography.callout).foregroundStyle(Palette.text.color).textSelection(.enabled)
                if let spent = GoalText.spent(goal) {
                    Text(spent).font(Typography.footnote.monospaced()).foregroundStyle(Palette.text2.color)
                }
            }
        } footer: {
            HStack(spacing: Space.s) {
                if store.adapter.pausesGoal {
                    let active = goal.status == "active"
                    Button(active ? "Pause" : "Resume") { send(active ? "pause" : "resume") }
                        .buttonStyle(.action(.secondary, size: .large, fullWidth: true))
                }
                Button("Clear the goal") { send("clear") }
                    .buttonStyle(.action(.destructive, size: .large, fullWidth: true))
            }
        }
        .onChange(of: store.summary?.goal) { _, now in
            if let now, GoalText.state(now.status) != nil { goal = now } else { dismiss() }
        }
    }

    private func send(_ action: String) {
        store.goal(action)
        dismiss()
    }
}

@MainActor
struct WorkSheetHeader: View {
    let title: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        HStack {
            Text(title).font(TextStyle.title.weight(.bold).font).foregroundStyle(Palette.text.color).accessibilityAddTraits(.isHeader)
            Spacer()
            CircleButton(.close, label: "Close", large: true) { dismiss() }
        }
    }
}
