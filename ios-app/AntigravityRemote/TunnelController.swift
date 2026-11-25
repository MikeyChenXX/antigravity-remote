import Foundation
import TunnelCore
import UIKit

struct TunnelConfigModel: Codable {
    var endpoint: String
    var clientPrivateKey: String
    var serverPublicKey: String
    var clientAddress: String
    var targetURL: String?
    var preferredPort: Int?
    var mtu: Int?
    var mode: String?
    var serverAddr: String?
    var username: String?
    var deviceId: String?
    var deviceToken: String?
    var selectedPcId: String?
    var pinnedSPKI: String?
}

struct PCNodeInfo: Codable, Identifiable, Equatable {
    var id: String
    var name: String
    var ip: String
    var online: Bool
    var lsReady: Bool
    var lastSeenSec: Int64
}

private struct PCListResponse: Codable {
    var username: String?
    var selectedPcId: String?
    var pcs: [PCNodeInfo]?
}

@MainActor
final class TunnelController: ObservableObject {
    @Published private(set) var socksPort: Int = 0
    @Published private(set) var isRunning: Bool = false
    @Published private(set) var targetURL: URL = URL(string: "https://10.8.0.1")!
    @Published private(set) var initialLoadURL: URL = URL(string: "https://10.8.0.1/")!
    @Published private(set) var lastError: String?
    @Published private(set) var hasConfig: Bool = false
    @Published private(set) var isAccountMode: Bool = false
    @Published private(set) var username: String = ""
    @Published private(set) var assignedIP: String = ""
    @Published private(set) var selectedPCID: String = ""
    @Published private(set) var pcs: [PCNodeInfo] = []
    @Published var savedServerAddr: String {
        didSet {
            UserDefaults.standard.set(savedServerAddr, forKey: "agy_last_coord_server")
        }
    }

    private var manager: TunnelcoreManager?

    init() {
        self.savedServerAddr = UserDefaults.standard.string(forKey: "agy_last_coord_server") ?? ""
        if let saved = KeychainHelper.loadConfig() {
            hasConfig = true
            startFromJSON(saved)
        }
    }

    func signInAccount(serverAddr: String, username: String, password: String) async -> Bool {
        let cleanServer = serverAddr.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanUser = username.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanServer.isEmpty, !cleanUser.isEmpty, !password.isEmpty else {
            lastError = "Please enter server address, username, and password."
            return false
        }

        savedServerAddr = cleanServer

        var existingDeviceId = ""
        var pinnedSPKI = ""
        if let prevJSON = KeychainHelper.loadConfig(),
           let prevData = prevJSON.data(using: .utf8),
           let prev = try? JSONDecoder().decode(TunnelConfigModel.self, from: prevData),
           prev.mode == "account",
           prev.serverAddr == cleanServer {
            existingDeviceId = prev.deviceId ?? ""
            pinnedSPKI = prev.pinnedSPKI ?? ""
        }

        let deviceName = UIDevice.current.name
        let payload: [String: Any] = [
            "serverAddr": cleanServer,
            "username": cleanUser,
            "password": password,
            "deviceType": "ios",
            "deviceName": deviceName,
            "existingDeviceId": existingDeviceId,
            "pinnedSPKI": pinnedSPKI,
        ]

        do {
            let reqData = try JSONSerialization.data(withJSONObject: payload)
            let reqStr = String(decoding: reqData, as: UTF8.self)
            let enrolledConfig: String = try await Task.detached(priority: .userInitiated) {
                var err: NSError?
                let out = TunnelcoreEnrollAccount(reqStr, &err)
                if let err { throw err }
                return out
            }.value

            let ok = applyAndStart(configJSON: enrolledConfig)
            if ok {
                await refreshPCList()
            }
            return ok
        } catch {
            self.lastError = error.localizedDescription
            self.isRunning = false
            return false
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

            var launchErr: NSError?
            let launchStr = mgr.buildLaunchURL("", error: &launchErr)
            let launchURL = (launchErr == nil && !launchStr.isEmpty) ? (URL(string: launchStr) ?? resolvedURL) : resolvedURL

            try KeychainHelper.saveConfig(trimmed)
            self.manager = mgr
            self.targetURL = resolvedURL
            self.initialLoadURL = launchURL
            self.socksPort = port
            self.isRunning = true
            self.hasConfig = true
            self.isAccountMode = (parsed.mode == "account")
            self.username = parsed.username ?? ""
            self.assignedIP = parsed.clientAddress
            self.selectedPCID = parsed.selectedPcId ?? ""
            self.lastError = nil

            if self.isAccountMode {
                Task { await self.refreshPCList() }
            }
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

    func refreshPCList() async {
        guard let mgr = manager, isAccountMode, isRunning else { return }
        do {
            let raw: String = try await Task.detached(priority: .utility) {
                var err: NSError?
                let res = mgr.queryPCs(&err)
                if let err { throw err }
                return res
            }.value
            if let data = raw.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(PCListResponse.self, from: data) {
                self.pcs = decoded.pcs ?? []
                if let sel = decoded.selectedPcId, !sel.isEmpty {
                    self.selectedPCID = sel
                }
            }
            let updatedJSON = mgr.exportConfigJSON()
            if !updatedJSON.isEmpty {
                try? KeychainHelper.saveConfig(updatedJSON)
            }
        } catch {
            // Non-fatal; keep existing cached list
        }
    }

    func switchTargetPC(pcID: String) async -> Bool {
        guard let mgr = manager, isAccountMode else { return false }
        do {
            let ssoStr: String = try await Task.detached(priority: .userInitiated) {
                var err: NSError?
                let out = mgr.switchPC(pcID, error: &err)
                if let err { throw err }
                return out
            }.value

            if let ssoURL = URL(string: ssoStr) {
                self.initialLoadURL = ssoURL
            }
            self.selectedPCID = pcID
            let updatedJSON = mgr.exportConfigJSON()
            if !updatedJSON.isEmpty {
                try? KeychainHelper.saveConfig(updatedJSON)
            }
            await refreshPCList()
            self.lastError = nil
            return true
        } catch {
            self.lastError = error.localizedDescription
            return false
        }
    }

    func refreshOnForeground() {
        guard let mgr = manager, hasConfig else { return }
        do {
            var port: Int = 0
            try mgr.refresh(onForeground: &port)
            if port > 0 {
                socksPort = port
            }
            if isAccountMode {
                var launchErr: NSError?
                let ssoStr = mgr.buildLaunchURL("", error: &launchErr)
                if launchErr == nil, !ssoStr.isEmpty, let u = URL(string: ssoStr) {
                    initialLoadURL = u
                }
            }
            isRunning = true
            lastError = nil
            if isAccountMode {
                Task { await self.refreshPCList() }
            }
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
        let mgr = manager
        let acct = isAccountMode
        manager = nil
        if acct, let mgr {
            Task.detached(priority: .utility) {
                try? mgr.logoutAccount()
            }
        } else {
            mgr?.stop()
        }
        KeychainHelper.clearConfig()
        socksPort = 0
        isRunning = false
        hasConfig = false
        isAccountMode = false
        username = ""
        assignedIP = ""
        selectedPCID = ""
        pcs = []
        initialLoadURL = URL(string: "https://10.8.0.1/")!
        lastError = nil
    }
}
