import SwiftUI
import UIKit

struct SettingsSheetView: View {
    @ObservedObject var tunnel: TunnelController
    var onReloadWeb: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var serverAddr: String = ""
    @State private var username: String = ""
    @State private var password: String = ""
    @State private var isSigningIn: Bool = false
    @State private var showManualJSON: Bool = false
    @State private var configText: String = KeychainHelper.loadConfig() ?? """
    {
      "endpoint": "REPLACE_ECS_IP:51820",
      "clientPrivateKey": "REPLACE_IOS_PRIVATE_KEY",
      "serverPublicKey": "REPLACE_SERVER_PUBLIC_KEY",
      "clientAddress": "10.8.0.3",
      "targetURL": "https://10.8.0.1",
      "preferredPort": 10808,
      "mtu": 1280
    }
    """

    var body: some View {
        NavigationStack {
            Form {
                if tunnel.hasConfig {
                    Section("Connection Status") {
                        if tunnel.isAccountMode {
                            LabeledContent("Account", value: tunnel.username)
                            LabeledContent("Tunnel IP", value: tunnel.assignedIP)
                        }
                        LabeledContent("Tunnel", value: tunnel.isRunning ? "Connected" : "Stopped")
                        LabeledContent("Local SOCKS5", value: tunnel.socksPort > 0 ? "127.0.0.1:\(tunnel.socksPort)" : "-")
                        if let err = tunnel.lastError {
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }

                    if tunnel.isAccountMode {
                        Section("Target Computer") {
                            if tunnel.pcs.isEmpty {
                                Text("Waiting for a desktop PC signed in to \(tunnel.username)…")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            } else {
                                ForEach(tunnel.pcs) { pc in
                                    let isSelected = pc.id == tunnel.selectedPCID || (tunnel.selectedPCID.isEmpty && tunnel.pcs.count == 1)
                                    Button {
                                        Task {
                                            if await tunnel.switchTargetPC(pcID: pc.id) {
                                                onReloadWeb()
                                                dismiss()
                                            }
                                        }
                                    } label: {
                                        HStack {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(pc.name)
                                                    .foregroundStyle(.primary)
                                                Text("\(pc.ip) · \(pc.online ? "Online" : "Offline")")
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                            }
                                            Spacer()
                                            if isSelected {
                                                Image(systemName: "checkmark.circle.fill")
                                                    .foregroundStyle(.blue)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Section {
                        Button("Refresh Status & Reload") {
                            Task {
                                tunnel.refreshOnForeground()
                                await tunnel.refreshPCList()
                                onReloadWeb()
                                dismiss()
                            }
                        }
                        Button(tunnel.isAccountMode ? "Sign Out" : "Disconnect & Clear Keychain", role: .destructive) {
                            WebContainerView.clearSessionCookies()
                            tunnel.clearConfigAndStop()
                        }
                    }
                } else if !showManualJSON {
                    Section("Account Sign In") {
                        TextField("Username", text: $username)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                        SecureField("Password", text: $password)
                    }

                    Section {
                        DisclosureGroup("Server & Advanced") {
                            TextField("Coord Server (IP:51821)", text: $serverAddr)
                                .autocorrectionDisabled()
                                .textInputAutocapitalization(.never)
                                .keyboardType(.URL)

                            if let caURL = buildCAInstallURL() {
                                Button("Install ECS Root Certificate in Safari") {
                                    UIApplication.shared.open(caURL)
                                }
                            }

                            Button("Use Manual WireGuard JSON Instead") {
                                showManualJSON = true
                            }
                        }
                    }

                    if let err = tunnel.lastError {
                        Section {
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }

                    Section {
                        Button {
                            isSigningIn = true
                            Task {
                                let ok = await tunnel.signInAccount(
                                    serverAddr: serverAddr,
                                    username: username,
                                    password: password
                                )
                                isSigningIn = false
                                if ok {
                                    password = ""
                                    onReloadWeb()
                                    dismiss()
                                }
                            }
                        } label: {
                            HStack {
                                Spacer()
                                if isSigningIn {
                                    ProgressView()
                                        .padding(.trailing, 6)
                                }
                                Text(isSigningIn ? "Connecting…" : "Sign In & Connect")
                                    .fontWeight(.semibold)
                                Spacer()
                            }
                        }
                        .disabled(isSigningIn)
                    }

                    Section("iOS Certificate Note") {
                        Text("On iPhone, install the ECS root certificate once via Safari above (or AirDrop root.crt) and enable Full Trust in Settings > General > About > Certificate Trust Settings.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                } else {
                    Section("WireGuard Tunnel JSON") {
                        TextEditor(text: $configText)
                            .font(.system(.caption, design: .monospaced))
                            .frame(minHeight: 200)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)

                        Button("Paste from Clipboard") {
                            if let paste = UIPasteboard.general.string {
                                configText = paste
                            }
                        }
                    }

                    if let err = tunnel.lastError {
                        Section {
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }

                    Section {
                        Button("Save & Connect") {
                            if tunnel.applyAndStart(configJSON: configText) {
                                onReloadWeb()
                                dismiss()
                            }
                        }
                        .fontWeight(.semibold)

                        Button("Back to Account Sign In") {
                            showManualJSON = false
                        }
                    }
                }
            }
            .navigationTitle("Antigravity Remote")
            .onAppear {
                if serverAddr.isEmpty {
                    serverAddr = tunnel.savedServerAddr
                }
                if tunnel.hasConfig && tunnel.isAccountMode {
                    Task { await tunnel.refreshPCList() }
                }
            }
            .toolbar {
                if tunnel.hasConfig {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("Done") { dismiss() }
                    }
                }
            }
        }
    }

    private func buildCAInstallURL() -> URL? {
        var clean = serverAddr.trimmingCharacters(in: .whitespacesAndNewlines)
        clean = clean.replacingOccurrences(of: "https://", with: "")
        clean = clean.replacingOccurrences(of: "http://", with: "")
        if clean.isEmpty { return nil }
        if !clean.contains(":") {
            clean += ":51821"
        }
        return URL(string: "https://\(clean)/api/v1/ca.crt")
    }
}
