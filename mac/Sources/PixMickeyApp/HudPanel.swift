import AppKit
import PixMickeyCore
import SwiftUI

@MainActor
@Observable
final class HudState {
    var isVisible = false
    var text = ""
    var pixelState: PixelState = .idle
    var mode: DictationMode = .hybrid
}

struct HudPillView: View {
    let state: HudState

    var body: some View {
        HStack(spacing: 10) {
            Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)

            Text(displayText)
                .font(.system(size: 13, weight: .regular))
                .foregroundStyle(PixMickeyTheme.textPrimary)
                .lineLimit(3)
                .multilineTextAlignment(.leading)

            Spacer(minLength: 8)

            Text(state.mode.shortLabel.uppercased())
                .font(.system(size: 10, weight: .regular, design: .monospaced))
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(PixMickeyTheme.bgSurface, in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm))
                .overlay(
                    RoundedRectangle(cornerRadius: PixMickeyTheme.radiusSm)
                        .strokeBorder(PixMickeyTheme.borderSubtle, lineWidth: 1)
                )
                .foregroundStyle(PixMickeyTheme.textSecondary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .frame(minWidth: 260, maxWidth: 560, alignment: .leading)
        .background(PixMickeyTheme.bgGlass, in: RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd))
        .overlay(
            RoundedRectangle(cornerRadius: PixMickeyTheme.radiusMd)
                .strokeBorder(PixMickeyTheme.borderFocus, lineWidth: 1)
        )
        .shadow(color: .black.opacity(0.45), radius: 14, y: 6)
        .padding(8)
    }

    private var dotColor: Color {
        switch state.pixelState {
        case .listening: return PixMickeyTheme.accentOrange
        case .finalizing, .polishing: return PixMickeyTheme.accentBlue
        case .ready, .idle: return PixMickeyTheme.accentGreen
        }
    }

    private var displayText: String {
        if !state.text.isEmpty {
            return state.text
        }
        switch state.pixelState {
        case .listening: return "Listening..."
        case .finalizing: return "Finalizing..."
        case .polishing: return "Polishing..."
        default: return "Ready"
        }
    }
}

@MainActor
final class HudPanelController {
    private var panel: NSPanel?
    private let hudState: HudState

    init(hudState: HudState) {
        self.hudState = hudState
    }

    /// The floating "Listening…" pill is switched off; HudState still drives the menu-bar icon.
    private let pillEnabled = false

    func show() {
        guard pillEnabled else { return }
        if panel == nil {
            let hosting = NSHostingView(rootView: HudPillView(state: hudState))
            let panel = NSPanel(
                contentRect: NSRect(x: 0, y: 0, width: 420, height: 64),
                styleMask: [.nonactivatingPanel, .borderless],
                backing: .buffered,
                defer: false
            )
            panel.isFloatingPanel = true
            panel.level = .floating
            panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
            panel.backgroundColor = .clear
            panel.isOpaque = false
            panel.hasShadow = false
            panel.ignoresMouseEvents = true
            panel.contentView = hosting
            self.panel = panel
        }
        positionPanel()
        panel?.orderFrontRegardless()
    }

    func hide() {
        panel?.orderOut(nil)
    }

    private func positionPanel() {
        guard let panel, let screen = NSScreen.main ?? NSScreen.screens.first else { return }
        let frame = screen.visibleFrame
        let size = panel.contentView?.fittingSize ?? NSSize(width: 420, height: 64)
        let x = frame.midX - size.width / 2
        let y = frame.minY + 48
        panel.setFrame(NSRect(x: x, y: y, width: size.width, height: size.height), display: true)
    }
}
