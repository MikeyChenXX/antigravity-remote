import SwiftUI
import UIKit

struct SettingsSheetView: View {
    @ObservedObject var tunnel: TunnelController
    @Environment(\.dismiss) private var dismiss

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
                Section("WireGuard Tunnel JSON (from ios-tunnel-config.json)") {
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

                Section("Status") {
                    LabeledContent("Tunnel", value: tunnel.isRunning ? "Connected" : "Stopped")
                    LabeledContent("Local SOCKS5", value: tunnel.socksPort > 0 ? "127.0.0.1:\(tunnel.socksPort)" : "-")
                    LabeledContent("Target", value: tunnel.targetURL.absoluteString)
                    if let err = tunnel.lastError {
                        Text(err)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Button("Save & Connect") {
                        if tunnel.applyAndStart(configJSON: configText) {
                            dismiss()
                        }
                    }
                    .fontWeight(.semibold)

                    if tunnel.hasConfig {
                        Button("Disconnect & Clear Keychain", role: .destructive) {
                            tunnel.clearConfigAndStop()
                        }
                    }
                }

                Section("Certificate Note") {
                    Text("Make sure you have installed Caddy's root.crt on this iPhone and enabled full trust in Settings > General > About > Certificate Trust Settings.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Antigravity Tunnel")
            .toolbar {
                if tunnel.hasConfig {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("Done") { dismiss() }
                    }
                }
            }
        }
    }
}
