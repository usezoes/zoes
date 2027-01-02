import Darwin

/// A Mac's addresses on its local network, dialed before its Tailscale host while this phone shares a subnet with one.
/// They speak TLS pinned to the Mac's key: unlike the tailnet, the local network doesn't encrypt.
public struct LanRoute: Hashable, Sendable {
    public private(set) var addresses: [String]
    public private(set) var pin: String
    /// How many addresses failed on `triedOn`.
    private var next = 0
    private var triedOn: [Subnet]?
    /// The subnets where no address answered though the Mac was up, as on another network numbered like the Mac's.
    private var silentOn: [Subnet]?

    /// `addresses` are `a.b.c.d:port`; repeats and anything else are dropped.
    public init(addresses: [String], pin: String) {
        var seen: Set<String> = []
        self.addresses = addresses.filter { PairingLink.isHost($0) && Self.ipv4($0) != nil && seen.insert($0).inserted }
        self.pin = pin
    }

    /// A Mac that named no pin serves no LAN address.
    public init?(addresses: [String]?, pin: String?) {
        guard let pin else { return nil }
        self.init(addresses: addresses ?? [], pin: pin)
    }

    /// The address to dial now, or nil once every one on these subnets had its turn and the Tailscale host's has come.
    public func current(on subnets: [Subnet]) -> String? {
        guard subnets != silentOn else { return nil }
        let near = addresses.filter { address in Self.ipv4(address).map { ip in subnets.contains { $0.contains(ip) } } ?? false }
        let next = subnets == triedOn ? next : 0
        return next < near.count ? near[next] : nil
    }

    public mutating func failed(on subnets: [Subnet]) {
        next = subnets == triedOn ? next + 1 : 1
        triedOn = subnets
    }

    /// `afresh` also tries again where no address answered, as the Mac is out of reach elsewhere too.
    public mutating func restart(afresh: Bool = false) {
        next = 0
        if afresh { silentOn = nil }
    }

    /// Leaving the network where no address answered earns them a new try on the way back.
    mutating func moved(to subnets: [Subnet]) {
        if subnets != silentOn { silentOn = nil }
    }

    /// This route as a Mac just named it, skipping its addresses where `old` tried the same ones in vain. `unanswered` is
    /// the phone's subnets when the Mac answered elsewhere.
    func learning(from old: LanRoute?, unanswered subnets: [Subnet]?) -> LanRoute {
        guard let old, let subnets, old.addresses == addresses, old.pin == pin else { return self }
        var route = self
        if old.next > 0 && old.triedOn == subnets || old.silentOn == subnets { route.silentOn = subnets }
        return route
    }

    static func ipv4(_ host: String) -> UInt32? {
        let name = host.split(separator: ":", omittingEmptySubsequences: false).first ?? ""
        let parts = name.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return nil }
        var ip: UInt32 = 0
        for part in parts {
            guard (1...3).contains(part.count), part.allSatisfy({ $0.isASCII && $0.isNumber }), let n = UInt32(part), n <= 255 else { return nil }
            ip = ip << 8 | n
        }
        return ip
    }
}

public struct Subnet: Hashable, Sendable {
    let address: UInt32
    let mask: UInt32

    init?(address: String, mask: String) {
        guard let address = LanRoute.ipv4(address), let mask = LanRoute.ipv4(mask) else { return nil }
        self.address = address
        self.mask = mask
    }

    init(address: UInt32, mask: UInt32) {
        self.address = address
        self.mask = mask
    }

    func contains(_ ip: UInt32) -> Bool {
        mask != 0 && ip & mask == address & mask
    }

    /// The subnets of this phone's Wi-Fi and Ethernet (`en*`). Cellular and VPN tunnels don't make a local network.
    public static func local() -> [Subnet] {
        var head: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&head) == 0 else { return [] }
        defer { freeifaddrs(head) }
        var out: [Subnet] = []
        var at = head
        while let ifa = at?.pointee {
            defer { at = ifa.ifa_next }
            guard ifa.ifa_flags & UInt32(IFF_UP) != 0, String(cString: ifa.ifa_name).hasPrefix("en"),
                let addr = ifa.ifa_addr, addr.pointee.sa_family == sa_family_t(AF_INET), let mask = ifa.ifa_netmask
            else { continue }
            let ip = addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
            let bits = mask.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
            out.append(Subnet(address: ip, mask: bits))
        }
        return out
    }
}
