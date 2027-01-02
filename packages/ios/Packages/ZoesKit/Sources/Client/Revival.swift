/// What to do with a link when the network changes or the app comes back to the front.
public enum Revival: Sendable, Equatable {
    case none
    /// Ping a link that looks up.
    case verify
    /// Dial now if the link is waiting out a backoff.
    case reconnect
    /// Drop the socket and dial a fresh one at once: it may be dead, and waiting on it would stall every request.
    case redial

    /// How long in the background before an online socket is presumed dead: pocketd closes one whose ping goes
    /// unanswered for 20s plus 10s, and a suspended app answers none.
    public static let awayLimit = Duration.seconds(30)

    /// `carrierGone`: the interface the socket runs over left. Others come and go without touching it, and a Tailscale
    /// tunnel outlives the network under it.
    public static func onPath(online: Bool, satisfied: Bool, carrierGone: Bool) -> Revival {
        guard satisfied else { return .none }
        guard online else { return .reconnect }
        return carrierGone ? .redial : .verify
    }

    /// `quiet` is how long the socket has heard nothing: one that came up since the app returned isn't the one it left with.
    public static func onForeground(online: Bool, away: Duration, quiet: Duration, limit: Duration = awayLimit) -> Revival {
        guard online else { return .reconnect }
        return min(away, quiet) > limit ? .redial : .verify
    }
}
