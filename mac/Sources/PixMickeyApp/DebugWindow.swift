import PixMickeyCore
import SwiftUI

struct DebugInspectorView: View {
    @Bindable var controller: AppController

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            headerSection
            connectionSection
            controlsSection
            logSection
        }
        .padding(16)
        .frame(minWidth: 660, minHeight: 500)
        .background(PixMickeyTheme.bgPrimary)
        .foregroundStyle(PixMickeyTheme.textPrimary)
        .preferredColorScheme(.dark)
    }

    private var headerSection: some View {
        HStack {
            VStack(alignment: .leading, spacing: 4) {
                Text("PixMickey Debug Inspector")
                    .font(.system(size: 16, weight: .regular))
                    .tracking(-0.4)
                Text("\(controller.connectionStatus.label)  ·  \(controller.lastLatencySummary)")
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(PixMickeyTheme.textSecondary)
            }
            Spacer()
            HStack(spacing: 6) {
                Circle()
                    .fill(controller.accessibilityGranted ? PixMickeyTheme.accentGreen : PixMickeyTheme.accentOrange)
                    .frame(width: 7, height: 7)
                Text(controller.accessibilityGranted ? "ACCESSIBILITY OK" : "ACCESSIBILITY NEEDED")
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(PixMickeyTheme.textSecondary)
                if !controller.accessibilityGranted {
                    Button("Grant") {
                        controller.refreshAccessibility(prompt: true)
                    }
                    .buttonStyle(BentoButtonStyle(accent: true))
                }
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 5)
            .background(PixMickeyTheme.bgSurface, in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm))
            .overlay(
                RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm)
                    .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
            )
        }
    }

    private var connectionSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                TextField("Pixel IP or 127.0.0.1", text: $controller.manualHost)
                    .textFieldStyle(.plain)
                    .font(.system(size: 12, design: .monospaced))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 6)
                    .background(PixMickeyTheme.bgSurface, in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm))
                    .overlay(
                        RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm)
                            .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
                    )
                    .frame(maxWidth: 210)

                Button("Connect IP") { controller.connectManual() }
                    .buttonStyle(BentoButtonStyle())
                Button("USB (127.0.0.1)") { controller.connectUSB() }
                    .buttonStyle(BentoButtonStyle(accent: true))
                if controller.connectionStatus.isConnected {
                    Button("Disconnect") { controller.disconnect() }
                        .buttonStyle(BentoButtonStyle())
                }
            }

            HStack(spacing: 8) {
                Text("BONJOUR (_pixmickey._tcp)")
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(PixMickeyTheme.textMuted)
                if controller.discoveredPixels.isEmpty {
                    Text("No devices advertising yet")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(PixMickeyTheme.textSecondary)
                } else {
                    ForEach(controller.discoveredPixels) { pixel in
                        Button(pixel.name) { controller.connect(to: pixel) }
                            .buttonStyle(BentoButtonStyle())
                    }
                }
            }
        }
        .padding(10)
        .background(PixMickeyTheme.bgSurface.opacity(0.35), in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd))
        .overlay(
            RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd)
                .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
        )
    }

    private var controlsSection: some View {
        HStack(spacing: 12) {
            Picker("Mode", selection: $controller.selectedMode) {
                ForEach(DictationMode.allCases, id: \.self) { mode in
                    Text(mode.shortLabel).tag(mode)
                }
            }
            .frame(maxWidth: 190)

            Picker("Trigger", selection: $controller.triggerType) {
                ForEach(TriggerType.allCases, id: \.self) { trigger in
                    Text(trigger.shortName).tag(trigger)
                }
            }
            .frame(maxWidth: 195)

            Toggle("Nano Polish", isOn: $controller.polishEnabled)
                .font(.system(size: 12))

            Spacer()

            Button("Test Start") { controller.beginDictation() }
                .buttonStyle(BentoButtonStyle(accent: true))
                .disabled(!controller.connectionStatus.isConnected)
            Button("Test Stop") { controller.endDictation() }
                .buttonStyle(BentoButtonStyle())
                .disabled(!controller.connectionStatus.isConnected)
        }
        .padding(10)
        .background(PixMickeyTheme.bgSurface.opacity(0.35), in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd))
        .overlay(
            RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd)
                .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
        )
    }

    private var logSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("PROTOCOL & EVENT LOG")
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(PixMickeyTheme.textMuted)
                Spacer()
                Button("Clear") { controller.logs.removeAll() }
                    .buttonStyle(BentoButtonStyle())
            }

            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(controller.logs) { entry in
                            HStack(alignment: .top, spacing: 8) {
                                Text(entry.timestamp, format: .dateTime.hour().minute().second().secondFraction(.fractional(2)))
                                    .foregroundStyle(PixMickeyTheme.textMuted)
                                Text(entry.direction)
                                    .foregroundStyle(directionColor(entry.direction))
                                    .frame(width: 66, alignment: .leading)
                                Text(entry.message)
                                    .foregroundStyle(PixMickeyTheme.textPrimary)
                                    .textSelection(.enabled)
                            }
                            .font(.system(size: 11, design: .monospaced))
                            .id(entry.id)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(10)
                }
                .background(PixMickeyTheme.bgSurface.opacity(0.25), in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd))
                .overlay(
                    RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd)
                        .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
                )
                .onChange(of: controller.logs.count) { _, _ in
                    if let last = controller.logs.last {
                        proxy.scrollTo(last.id, anchor: .bottom)
                    }
                }
            }
        }
    }

    private func directionColor(_ dir: String) -> Color {
        switch dir {
        case "-> Pixel": return PixMickeyTheme.accentSky
        case "<- Pixel": return PixMickeyTheme.accentGreen
        case "ERR": return PixMickeyTheme.accentOrange
        case "PASTE": return PixMickeyTheme.accentBlue
        default: return PixMickeyTheme.textSecondary
        }
    }
}

private struct BentoButtonStyle: ButtonStyle {
    var accent: Bool = false

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 11, weight: .regular))
            .padding(.horizontal, 8)
            .padding(.vertical, 5)
            .background(
                accent ? PixMickeyTheme.accentBlue : (configuration.isPressed ? PixMickeyTheme.bgSurfaceHover : PixMickeyTheme.bgSurface),
                in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm)
            )
            .overlay(
                RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm)
                    .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
            )
            .foregroundStyle(PixMickeyTheme.textPrimary)
            .opacity(configuration.isPressed ? 0.85 : 1.0)
    }
}

private extension TriggerType {
    var shortName: String {
        switch self {
        case .ptt: return "Hold ⌥Space"
        case .toggle: return "Toggle ⌥Space"
        }
    }
}
