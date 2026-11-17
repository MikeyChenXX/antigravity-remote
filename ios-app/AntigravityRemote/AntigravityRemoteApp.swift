import SwiftUI

@main
struct AntigravityRemoteApp: App {
    @StateObject private var tunnel = TunnelController()
    @Environment(\.scenePhase) private var scenePhase

    @State private var showSettings: Bool = false
    @State private var pendingDeepLinkPath: String?
    @State private var webError: String?
    @State private var webReloadID = UUID()

    var body: some Scene {
        WindowGroup {
            ZStack(alignment: .topTrailing) {
                Color(red: 0x11 / 255.0, green: 0x11 / 255.0, blue: 0x11 / 255.0)
                    .ignoresSafeArea()

                if tunnel.hasConfig && tunnel.socksPort > 0 {
                    WebContainerView(
                        baseURL: tunnel.targetURL,
                        initialLoadURL: tunnel.initialLoadURL,
                        socksPort: tunnel.socksPort,
                        pendingDeepLinkPath: $pendingDeepLinkPath,
                        onError: { err in
                            webError = err
                        }
                    )
                    .id("\(tunnel.socksPort)-\(webReloadID)")
                    .ignoresSafeArea(.container, edges: [.top, .bottom])
                } else {
                    VStack(spacing: 16) {
                        Image(systemName: "person.badge.key.fill")
                            .font(.system(size: 44))
                            .foregroundStyle(.secondary)
                        Text("Sign In to Antigravity")
                            .font(.headline)
                            .foregroundStyle(.white)
                        if let err = tunnel.lastError {
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.red)
                                .multilineTextAlignment(.center)
                                .padding(.horizontal)
                        }
                        Button("Sign In / Tunnel Settings") {
                            showSettings = true
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }

                if let webError {
                    VStack(spacing: 10) {
                        Text(webError)
                            .font(.caption)
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.center)
                        HStack {
                            Button("Retry") {
                                self.webError = nil
                                tunnel.refreshOnForeground()
                                webReloadID = UUID()
                            }
                            .buttonStyle(.borderedProminent)
                            Button("Settings") {
                                showSettings = true
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                    .padding()
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12))
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
                    .padding()
                }

                // Subtle corner trigger for account & tunnel settings
                Button {
                    showSettings = true
                } label: {
                    Image(systemName: "gearshape.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(.white.opacity(0.65))
                        .padding(8)
                        .background(.black.opacity(0.35), in: Circle())
                }
                .padding(.top, 4)
                .padding(.trailing, 8)
            }
            .onAppear {
                if !tunnel.hasConfig {
                    showSettings = true
                }
            }
            .onChange(of: scenePhase) { _, phase in
                switch phase {
                case .active:
                    tunnel.refreshOnForeground()
                case .background:
                    tunnel.pauseForBackground()
                default:
                    break
                }
            }
            .onOpenURL { url in
                guard url.scheme?.lowercased() == "agy" else { return }
                let host = url.host?.lowercased() ?? ""
                if host == "settings" {
                    showSettings = true
                } else {
                    let combined = "/" + ([host] + url.pathComponents.filter { $0 != "/" }).filter { !$0.isEmpty }.joined(separator: "/")
                    if combined != "/" {
                        pendingDeepLinkPath = combined
                    }
                }
            }
            .sheet(isPresented: $showSettings) {
                SettingsSheetView(tunnel: tunnel, onReloadWeb: {
                    webError = nil
                    webReloadID = UUID()
                })
            }
            .preferredColorScheme(.dark)
        }
    }
}
