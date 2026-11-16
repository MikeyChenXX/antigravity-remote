import Foundation
import TunnelCore

struct TunnelConfigModel: Codable {
    var endpoint: String
    var clientPrivateKey: String
    var serverPublicKey: String
    var clientAddress: String
    var targetURL: String?
    var preferredPort: Int?
    var mtu: Int?
}

@MainActor
final class TunnelController: ObservableObject {
    @Published private(set) var socksPort: Int = 0
    @Published private(set) var isRunning: Bool = false
    @Published private(set) var targetURL: URL = URL(string: "https://10.8.0.1")!
    @Published private(set) var lastError: String?
    @Published private(set) var hasConfig: Bool = false

    private var manager: TunnelcoreManager?

    init() {
        if let saved = KeychainHelper.loadConfig() {
            hasConfig = true
            startFromJSON(saved)
        }
    }

    func applyAndStart(configJSON: String) -> Bool {
        let trimmed = configJSON.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            lastError = "Configuration JSON cannot be empty."
            return false
        }

        do {
            let parsed = try JSONDecoder().decode(TunnelConfigModel.self, from: Data(trimmed.utf8))
            let resolvedURL = URL(string: parsed.targetURL ?? "https://10.8.0.1") ?? URL(string: "https://10.8.0.1")!

            let mgr = manager ?? TunnelcoreNewEmptyManager()
            guard let mgr else {
                lastError = "Failed to initialize TunnelCore manager."
                return false
            }
            try mgr.configure(trimmed)
            var port: Int = 0
            try mgr.start(&port)
            guard port > 0 && port <= 65535 else {
                lastError = "Invalid local SOCKS5 port: \(port)"
                return false
            }

            try KeychainHelper.saveConfig(trimmed)
            self.manager = mgr
            self.targetURL = resolvedURL
            self.socksPort = port
            self.isRunning = true
            self.hasConfig = true
            self.lastError = nil
            return true
        } catch {
            self.lastError = error.localizedDescription
            self.isRunning = false
            return false
        }
    }

    func startFromJSON(_ rawJSON: String) {
        _ = applyAndStart(configJSON: rawJSON)
    }

    func refreshOnForeground() {
        guard let mgr = manager, hasConfig else { return }
        do {
            var port: Int = 0
            try mgr.refresh(onForeground: &port)
            if port > 0 {
                socksPort = port
            }
            isRunning = true
            lastError = nil
        } catch {
            isRunning = false
            lastError = error.localizedDescription
        }
    }

    func pauseForBackground() {
        guard let mgr = manager else { return }
        mgr.pauseForBackground()
        isRunning = false
    }

    func clearConfigAndStop() {
        manager?.stop()
        KeychainHelper.clearConfig()
        socksPort = 0
        isRunning = false
        hasConfig = false
        lastError = nil
    }
}
