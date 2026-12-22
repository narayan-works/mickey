import AppKit
import PixMickeyCore
import QuartzCore

/// The animated PixMickey menu bar mark: three dots and a cursor bar.
/// Port of the Motion tab in tools/ui-preview (MotionLab.tsx). One set of shapes, every state is a
/// target for springs, so any state morphs smoothly into any other.
enum IconState: Equatable {
    case disconnected, connecting, readyIdle, readyFocused, listening, finishing, attention
}

@MainActor
final class StatusIconAnimator {
    // indices into the flat vector (same layout as the web preview)
    private enum I {
        static let dx = 0, dr = 3, dop = 6, dc = 9
        static let bx = 18, by = 19, bw = 20, bh = 21, bop = 22, bc = 23
        static let dy = 28, ring = 31, theta = 32, done = 33, dst = 34
        static let count = 37
    }

    private typealias RGB = [Double]
    private static let green: RGB = [66, 189, 73], amber: RGB = [224, 159, 62]
    private static let idleGray: RGB = [104, 112, 123], dim: RGB = [110, 116, 126]

    // geometry (viewBox 36 x 20)
    private static let barW = 2.5, barX = 32.75
    private static let RF = 5.7
    private static let tickA = (RF * cos(Double.pi - 0.1), RF * sin(Double.pi - 0.1))
    private static let tickB = (tickA.0 + 3.4, tickA.1 + 3.4)
    private static let tickC = (tickB.0 + 6.8, tickB.1 - 6.8)
    private static let l1 = hypot(tickB.0 - tickA.0, tickB.1 - tickA.1)
    private static let l2 = hypot(tickC.0 - tickB.0, tickC.1 - tickB.1)
    private static let SF = l1 + l2
    private static let A0 = 3 * Double.pi - 0.1
    private static let ringLen = 2 * Double.pi * RF

    private let button: NSStatusBarButton
    private let controller: AppController
    private var timer: Timer?

    private var cur: [Double]
    private var vel = [Double](repeating: 0, count: I.count)
    private var state: IconState = .readyFocused
    private var enter = CACurrentMediaTime()
    private var pastedAt: Double?
    private var finishingHold: Double?       // time the tick completed, to hold it briefly
    private var suppressFinishing = false   // set after the safety timeout so a stuck state can't restart the loader

    init(button: NSStatusBarButton, controller: AppController) {
        self.button = button
        self.controller = controller
        self.cur = StatusIconAnimator.target(.readyFocused, dark: true)
        button.imagePosition = .imageOnly
        timer = Timer.scheduledTimer(withTimeInterval: 1.0 / 30.0, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.tick() }
        }
        RunLoop.main.add(timer!, forMode: .common)
    }

    // MARK: state

    private var processingSince: Double?
    private var midTick = false
    private let loaderBuffer = 0.0         // show the loader as soon as finalizing starts (finalizing is often <0.35s, which hid the loader and tick entirely)

    private func baseState(now: Double) -> IconState {
        if !controller.accessibilityGranted { return .attention }
        switch controller.connectionStatus {
        case .disconnected, .failed: return .disconnected
        case .connecting, .pairing: return .connecting
        case .connected:
            let focused = controller.lastSentTarget?.focused == true
            let idle: IconState = focused ? .readyFocused : .readyIdle
            switch controller.hudState.pixelState {
            case .listening:
                processingSince = nil
                return focused ? .listening : .readyIdle          // no text box: stay inactive
            case .finalizing, .polishing:
                // loader only when text was really being typed, and only after a short buffer
                // Nothing left to paste means no loader.
                guard controller.sessionTyped, !suppressFinishing, controller.hasUnsettledText || controller.selectedMode != .hybrid else { return idle }
                if processingSince == nil { processingSince = now }
                return now - (processingSince ?? now) >= loaderBuffer ? .finishing : (state == .listening ? .listening : idle)
            default:
                processingSince = nil
                return idle
            }
        }
    }

    private func updateState(now: Double) {
        var base = baseState(now: now)
        // once the Pixel is no longer refining AND the Mac has finished typing, the work is done
        if base != .finishing { suppressFinishing = false }
        // While you talk the icon stays on the waves, whatever is being processed behind it.
        if controller.speaking {
            controller.chunkStarted = false
            if state == .finishing, midTick, base == .listening {
                go(base, now)
                return
            }
        }
        // Once you pause: loader while the chunk is transcribed, tick once its text is typed.
        if state == .listening, base == .listening, !controller.speaking,
           controller.chunkStarted || (controller.chunkProcessing && (controller.hasUnsettledText || controller.selectedMode == .parakeet)) {
            controller.chunkStarted = false
            go(.finishing, now)
            midTick = true
            return
        }
        // The chunk came out blank: nothing was pasted, so no tick.
        if state == .finishing, midTick, pastedAt == nil, base == .listening,
           !controller.chunkProcessing, !controller.chunkDelivered {
            go(base, now)
            return
        }
        if state == .finishing {
            let chunkWorking = controller.chunkProcessing && controller.dictationActive
            let stillWorking = base == .finishing || chunkWorking || controller.pasteManager.isBusy
            if !stillWorking, pastedAt == nil { pastedAt = now }               // text is in -> run into the tick
            if stillWorking, pastedAt == nil, now - enter > 12 {               // safety: never spin forever
                pastedAt = now; suppressFinishing = true; controller.chunkProcessing = false
            }
            if let h = finishingHold, now - h > 0.7 {                           // tick shown, return to normal
                if base == .finishing { base = controller.lastSentTarget?.focused == true ? .readyFocused : .readyIdle }
                go(base, now)
            }
            return
        }
        controller.chunkStarted = false
        if base != state { go(base, now) }
    }

    private func go(_ s: IconState, _ now: Double) {
        PasteManager.trace("icon \(state) -> \(s) pixel=\(controller.hudState.pixelState) typed=\(controller.sessionTyped) focused=\(controller.lastSentTarget?.focused == true) suppress=\(suppressFinishing)")
        state = s
        enter = now
        pastedAt = nil
        finishingHold = nil
        midTick = false
    }

    // MARK: targets

    private static func logo(dark: Bool) -> [Double] {
        var v = [Double](repeating: 0, count: I.count)
        let dots: [RGB] = dark ? [[90, 98, 112], [191, 191, 191], [255, 255, 255]]
                               : [[180, 186, 194], [125, 132, 142], [30, 34, 40]]
        for i in 0..<3 {
            v[I.dx + i] = [4, 14.5, 25][i]; v[I.dr + i] = 4; v[I.dop + i] = 1
            for c in 0..<3 { v[I.dc + i * 3 + c] = dots[i][c] }
        }
        v[I.bx] = barX; v[I.by] = 10; v[I.bw] = barW; v[I.bh] = 20; v[I.bop] = 1
        for c in 0..<3 { v[I.bc + c] = green[c] }
        return v
    }

    private static func target(_ s: IconState, dark: Bool) -> [Double] {
        var v = logo(dark: dark)
        func bar(_ c: RGB) { for k in 0..<3 { v[I.bc + k] = c[k] } }
        switch s {
        case .disconnected:
            for i in 0..<3 { v[I.dop + i] = 0.3; for k in 0..<3 { v[I.dc + i * 3 + k] = dim[k] } }
            v[I.bop] = 0.3; v[I.bh] = 10; bar(dim)
        case .connecting: v[I.bh] = 14
        case .readyIdle: bar(idleGray)
        case .readyFocused, .listening: break
        case .finishing:
            for i in 0..<3 { v[I.dx + i] = barX; v[I.dr + i] = 0 }
            v[I.bw] = 2.6; v[I.ring] = 1; v[I.theta] = 1; v[I.done] = 1
        case .attention:
            bar(amber)
            for i in 0..<3 { v[I.dop + i] = 0.55 }
        }
        return v
    }

    // MARK: animation

    private func ease(_ z: Double) -> Double {
        let c = max(0, min(1, z))
        return c < 0.5 ? 4 * c * c * c : 1 - pow(-2 * c + 2, 3) / 2
    }

    private func blink(_ t: Double) -> Double {
        let ph = (t.truncatingRemainder(dividingBy: 1.06)) / 1.06, e = 0.06
        return ph < e ? ph / e : ph < 0.5 ? 1 : ph < 0.5 + e ? 1 - (ph - 0.5) / e : 0
    }

    private var spin = 0.0
    private var snake: Double?
    private var shake = 0.0

    private func tick() {
        let now = CACurrentMediaTime()
        let dark = NSApp.effectiveAppearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
        updateState(now: now)
        overlay.setVisible(controller.dictationActive || state == .listening || state == .finishing)
        if state == .finishing { overlay.setCircle(true) } else if state == .listening { overlay.setCircle(false) }
        let since = now - enter
        var tg = StatusIconAnimator.target(state, dark: dark)

        let lvl = 0.5 + 0.5 * sin(now * 3.1) * sin(now * 1.3 + 1)
        switch state {
        case .connecting:
            for i in 0..<3 {
                tg[I.dop + i] = 0.25 + 0.75 * (0.5 + 0.5 * sin(now * 4 - Double(i) * 0.9))
                tg[I.dy + i] = -abs(sin(now * 3.6 - Double(i) * 0.9)) * 3
            }
            tg[I.bop] = blink(now)
        case .readyFocused: tg[I.bop] = blink(now)
        case .listening:
            for i in 0..<3 {
                let wave = 0.5 + 0.5 * sin(now * 8 - Double(i) * 1.2)
                tg[I.dst + i] = 1 + min(1, lvl) * (4 + 10 * wave)
            }
            tg[I.bop] = blink(now)
        default: break
        }

        let k = 14.0 * 14.0, zeta = 1 - 0.35 * 0.7, c = 2 * sqrt(k) * zeta
        let dt = 1.0 / 30.0
        for _ in 0..<2 {
            let h = dt / 2
            for i in 0..<I.count {
                vel[i] += (k * (tg[i] - cur[i]) - c * vel[i]) * h
                cur[i] += vel[i] * h
            }
        }
        if state == .readyFocused || state == .connecting || state == .listening { cur[I.bop] = tg[I.bop]; vel[I.bop] = 0 }

        spin = 0; snake = nil; shake = 0
        if state == .attention { let s = since.truncatingRemainder(dividingBy: 2.6); shake = 1.2 * sin(s * 38) * exp(-s * 3) }
        if state == .finishing { finishingFrame(since: since, now: now, dark: dark) }

        // Redrawing the menu-bar image is the expensive part (~all of the idle CPU). Only do it when the
        // picture would visibly differ from the last one drawn; sub-threshold drift keeps accumulating
        // against the last *drawn* values, so springs still settle exactly.
        if needsRender(dark: dark) {
            render(dark: dark)
            lastDrawn = cur; lastDrawnSpin = spin; lastDrawnSnake = snake; lastDrawnShake = shake; lastDrawnDark = dark
        }
    }

    private var lastDrawn: [Double] = []
    private var lastDrawnSpin = 0.0
    private var lastDrawnSnake: Double?
    private var lastDrawnShake = 0.0
    private var lastDrawnDark: Bool?

    private func needsRender(dark: Bool) -> Bool {
        guard lastDrawn.count == cur.count, lastDrawnDark == dark else { return true }
        if abs(spin - lastDrawnSpin) > 0.05 || abs(shake - lastDrawnShake) > 0.005 { return true }
        if (snake == nil) != (lastDrawnSnake == nil) { return true }
        if let a = snake, let b = lastDrawnSnake, abs(a - b) > 0.005 { return true }
        for i in 0..<cur.count where abs(cur[i] - lastDrawn[i]) > 0.01 { return true }
        return false
    }

    /// How long the pill takes to shrink into a circle. The dots merge and the ring forms inside that window
    /// (so nothing pokes out of the shrinking shape); the spinning loader only starts once the circle is done.
    static let morphDuration = 0.6

    private func finishingFrame(since raw: Double, now: Double, dark: Bool) {
        let T = 0.7
        let D = Self.morphDuration
        // Formation timeline: stretched over the morph window, then real time. Same pose at the junction.
        let since = raw < D ? raw / D * T : T + (raw - D)
        let L = StatusIconAnimator.logo(dark: dark)
        let p = ease(since / T)
        for i in 0..<3 {
            let d = ease((since - Double(2 - i) * 0.1) / 0.35)
            cur[I.dx + i] = L[I.dx + i] + (StatusIconAnimator.barX - L[I.dx + i]) * d
            cur[I.dr + i] = 4 * (1 - d * d)
            cur[I.dop + i] = 1
            vel[I.dx + i] = 0; vel[I.dr + i] = 0; vel[I.dop + i] = 0
        }
        cur[I.bw] = StatusIconAnimator.barW + (2.6 - StatusIconAnimator.barW) * p
        cur[I.ring] = p; cur[I.theta] = p
        for i in [I.bw, I.ring, I.theta] { vel[i] = 0 }
        func spinU(_ z: Double) -> Double { (z < T ? 420 * z * z / (2 * T) : 420 * (z - T / 2)) * Double.pi / 180 }
        // During the morph: angle(u) = a u^2 + b u, chosen so angle (147 deg) and speed (420 deg/s) meet the loader's at the end.
        let sa = 420 * D - 147, sb = 294 - 420 * D, su = raw / D
        let spinDeg = raw < D ? sa * su * su + sb * su : spinU(since) * 180 / Double.pi
        spin = spinDeg.truncatingRemainder(dividingBy: 360)
        cur[I.done] = 0
        guard let pasted = pastedAt else { return }
        let sinceD = T + max(0, pasted - enter - D)
        let RF = StatusIconAnimator.RF, SF = StatusIconAnimator.SF, ringLen = StatusIconAnimator.ringLen
        let sD = RF * (StatusIconAnimator.A0 + (SF / RF) / 2) + RF * spinU(sinceD)
        let n = floor(sD / ringLen)
        let sEnd = (n + 1) * ringLen + SF
        if since > sinceD {
            let sHead = min(sEnd, sD + RF * (420 * Double.pi / 180) * (since - sinceD))
            snake = sHead - n * ringLen
            cur[I.done] = max(0, min(1, (sHead - sD) / (sEnd - sD)))
            if sHead >= sEnd, finishingHold == nil { finishingHold = now }
        }
    }

    // MARK: drawing

    private static func pathPoint(_ sp: Double) -> (Double, Double) {
        let RF = StatusIconAnimator.RF
        if sp <= StatusIconAnimator.ringLen {
            let a = StatusIconAnimator.A0 - sp / RF
            return (RF * cos(a), RF * sin(a))
        }
        let m = min(StatusIconAnimator.SF, sp - StatusIconAnimator.ringLen)
        let A = StatusIconAnimator.tickA, B = StatusIconAnimator.tickB, C = StatusIconAnimator.tickC
        let l1 = StatusIconAnimator.l1, l2 = StatusIconAnimator.l2
        return m <= l1
            ? (A.0 + (B.0 - A.0) * m / l1, A.1 + (B.1 - A.1) * m / l1)
            : (B.0 + (C.0 - B.0) * (m - l1) / l2, B.1 + (C.1 - B.1) * (m - l1) / l2)
    }

    private static func color(_ v: [Double], _ i: Int, alpha: Double) -> NSColor {
        func ch(_ j: Int) -> CGFloat { CGFloat(max(0, min(255, v[i + j])) / 255) }
        return NSColor(srgbRed: ch(0), green: ch(1), blue: ch(2), alpha: CGFloat(max(0, min(1, alpha))))
    }

    private func render(dark: Bool) {
        let v = cur
        let shakeX = shake, spin = self.spin, snake = self.snake
        let h: CGFloat = 18, u = h / 20
        let size = NSSize(width: 36 * u, height: h)
        let image = NSImage(size: size, flipped: true) { _ in
            let g = NSAffineTransform()
            g.translateX(by: CGFloat(shakeX) * u, yBy: 0)
            g.scale(by: u)
            g.concat()

            // ring track
            let ringA = 0.22 * max(0, min(1, v[I.ring])) * (1 - max(0, min(1, v[I.done])))
            if ringA > 0.005 {
                let rc = NSBezierPath(ovalIn: NSRect(x: ((v[I.bx] - StatusIconAnimator.RF) + (17.0 - (v[I.bx] - StatusIconAnimator.RF)) * max(0, min(1, v[I.theta]))) - 5.7, y: v[I.by] - 5.7, width: 11.4, height: 11.4))
                rc.lineWidth = 2.6
                NSColor(srgbRed: 66 / 255, green: 189 / 255, blue: 73 / 255, alpha: CGFloat(ringA)).setStroke()
                rc.stroke()
            }

            // dots (circles that can stretch into pills)
            for i in 0..<3 {
                let r = max(0, v[I.dr + i]), st = max(0, v[I.dst + i])
                if r < 0.05 { continue }
                let rect = NSRect(x: v[I.dx + i] - r, y: 10 + v[I.dy + i] - r - st / 2, width: r * 2, height: r * 2 + st)
                StatusIconAnimator.color(v, I.dc + i * 3, alpha: v[I.dop + i]).setFill()
                NSBezierPath(roundedRect: rect, xRadius: r, yRadius: r).fill()
            }

            // the bar: one line that bends into the loader ring, then runs on into the tick
            let RF = StatusIconAnimator.RF, SF = StatusIconAnimator.SF
            let bend = max(0, min(1, v[I.theta]))
            let psi = -(spin * Double.pi / 180) * bend
            let w = max(0.01, v[I.bw]), S0 = max(0.01, v[I.bh] - w)
            // the donut (and the tick) slide to the middle of the logo as the line bends into it
            let cx = (v[I.bx] - RF) + (17.0 - (v[I.bx] - RF)) * bend, N = 32
            let path = NSBezierPath()
            for k in 0...N {
                let uu = Double(k) / Double(N) - 0.5
                var pt: (Double, Double)
                if let sn = snake {
                    let q = StatusIconAnimator.pathPoint(sn - Double(k) / Double(N) * SF)
                    pt = (cx + q.0, v[I.by] + q.1)
                } else {
                    let sL = uu * S0, sR = uu * SF
                    let aL = atan2(sL, RF), rL = hypot(RF, sL), aR = sR / RF
                    let ang = aL + (aR - aL) * bend + psi, rad = rL + (RF - rL) * bend
                    pt = (cx + rad * cos(ang), v[I.by] + rad * sin(ang))
                }
                let p = NSPoint(x: pt.0, y: pt.1)
                if k == 0 { path.move(to: p) } else { path.line(to: p) }
            }
            path.lineWidth = w
            path.lineCapStyle = .round
            path.lineJoinStyle = .round
            StatusIconAnimator.color(v, I.bc, alpha: v[I.bop]).setStroke()
            path.stroke()
            return true
        }
        image.isTemplate = false
        button.image = image
        overlay.setImage(image)
    }

    private let overlay = DictationOverlay.shared
}

/// The menu-bar icon, enlarged, floating at the bottom-centre of the screen (where the old pill was)
/// while dictating. Same image, same animation; it just mirrors what the menu-bar button shows.
/// A fixed pill: 8 pt above/below the icon, 16 pt at the sides.
@MainActor
final class DictationOverlay {
    static let shared = DictationOverlay()

    private static let padY: CGFloat = 8
    private static let padX: CGFloat = 16
    private static let iconHeight: CGFloat = 22

    private var panel: NSPanel?
    private let imageView = DraggableImageView()
    private var shown = false

    private func makePanel() -> NSPanel {
        // The icon's content (dots + bar) spans 34 of the canvas's 36 units, so size the pill to 34:20;
        // the padding is then measured from the real content edges.
        let size = Self.pillSize
        let panel = NSPanel(contentRect: NSRect(origin: .zero, size: size),
                            styleMask: [.nonactivatingPanel, .borderless], backing: .buffered, defer: false)
        panel.isFloatingPanel = true
        panel.level = .floating
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        panel.backgroundColor = .clear
        panel.isOpaque = false
        panel.hasShadow = true
        // Draggable by its body. Non-activating, so grabbing it never takes focus from the text box you dictate into.
        panel.ignoresMouseEvents = false
        panel.isMovableByWindowBackground = true
        NotificationCenter.default.addObserver(forName: NSWindow.didMoveNotification, object: panel, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.panelDidMove() }
        }

        let bg = DraggableEffectView(frame: NSRect(origin: .zero, size: size))
        bg.material = .hudWindow
        bg.state = .active
        bg.wantsLayer = true
        bg.layer?.cornerRadius = size.height / 2
        bg.layer?.masksToBounds = true
        bg.layer?.borderWidth = 1
        bg.layer?.borderColor = NSColor.white.withAlphaComponent(0.12).cgColor

        imageView.imageScaling = .scaleAxesIndependently
        bg.addSubview(imageView)
        panel.contentView = bg
        return panel
    }

    private static var iconWidth: CGFloat { iconHeight * 1.7 }
    private static var pillSize: NSSize { NSSize(width: iconWidth + padX * 2, height: iconHeight + padY * 2) }
    /// While finishing the pill shrinks into a circle around the loader/tick.
    private var isCircle = false

    // Where the user dragged the pill (its centre), remembered across morphs, sessions and launches.
    private static let centerKey = "indicatorCenter"
    private var programmaticMove = false
    private var savedCenter: NSPoint? {
        get {
            guard let a = UserDefaults.standard.array(forKey: Self.centerKey) as? [Double], a.count == 2 else { return nil }
            let p = NSPoint(x: a[0], y: a[1])
            return NSScreen.screens.contains(where: { $0.frame.contains(p) }) ? p : nil     // ignore if that display is gone
        }
        set {
            if let p = newValue { UserDefaults.standard.set([Double(p.x), Double(p.y)], forKey: Self.centerKey) }
            else { UserDefaults.standard.removeObject(forKey: Self.centerKey) }
        }
    }

    private func panelDidMove() {
        guard !programmaticMove, let panel, shown else { return }
        savedCenter = NSPoint(x: panel.frame.midX, y: panel.frame.midY)
    }

    private func targetFrames(screen f: NSRect) -> (panel: NSRect, image: NSRect) {
        let pill = Self.pillSize
        let w = isCircle ? pill.height : pill.width
        // The image is the full 36:20 canvas (its last 2 units are empty). The loader ring sits at canvas x=17,
        // which is the middle of the 34-unit content, so centring the content centres the ring.
        let imgW = Self.iconWidth * 36 / 34
        let imgX = isCircle ? w / 2 - imgW * 17 / 36 : Self.padX
        let center = savedCenter ?? NSPoint(x: f.midX, y: f.minY + 48 + pill.height / 2)
        return (NSRect(x: center.x - w / 2, y: center.y - pill.height / 2, width: w, height: pill.height),
                NSRect(x: imgX, y: Self.padY, width: imgW, height: Self.iconHeight))
    }

    func setCircle(_ circle: Bool) {
        guard circle != isCircle, shown, let panel, let screen = NSScreen.main ?? NSScreen.screens.first else { return }
        isCircle = circle
        let t = targetFrames(screen: screen.visibleFrame)
        programmaticMove = true
        NSAnimationContext.runAnimationGroup({ ctx in
            ctx.duration = StatusIconAnimator.morphDuration
            ctx.timingFunction = CAMediaTimingFunction(controlPoints: 0.65, 0, 0.35, 1)
            panel.animator().setFrame(t.panel, display: true)
            imageView.animator().frame = t.image
        }, completionHandler: { [weak self] in
            MainActor.assumeIsolated { self?.programmaticMove = false }
        })
    }

    func setImage(_ image: NSImage) {
        imageView.image = image
    }

    func setVisible(_ visible: Bool) {
        guard visible != shown else { return }
        shown = visible
        if !visible { isCircle = false }      // next show starts as a pill (the fading panel keeps its shape)
        if visible {
            let panel = self.panel ?? makePanel()
            self.panel = panel
            if let screen = NSScreen.main ?? NSScreen.screens.first {
                let t = targetFrames(screen: screen.visibleFrame)
                programmaticMove = true
                panel.setFrame(t.panel, display: true)
                programmaticMove = false
                imageView.frame = t.image
            }
            panel.alphaValue = 0
            panel.orderFrontRegardless()
            NSAnimationContext.runAnimationGroup { $0.duration = 0.15; panel.animator().alphaValue = 1 }
        } else {
            guard let panel else { return }
            NSAnimationContext.runAnimationGroup({ $0.duration = 0.2; panel.animator().alphaValue = 0 },
                                                 completionHandler: { [weak self] in
                MainActor.assumeIsolated { if self?.shown == false { panel.orderOut(nil) } }
            })
        }
    }
}

/// Views that let a click-drag move the (non-activating) pill window.
final class DraggableEffectView: NSVisualEffectView {
    override var mouseDownCanMoveWindow: Bool { true }
    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }
}

final class DraggableImageView: NSImageView {
    override var mouseDownCanMoveWindow: Bool { true }
    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }
}
