// Makes the DMG window background from the designed picture, mac/dmg.png.
// Usage: swift background.swift <scale> <out.png>   (922 x 518 points: the design, then 60 spare points)
//
// The design includes the two icons. Finder draws the real ones on top, so the painted ones are
// removed here. Finder writes the icon names in black, so each gets a light grey card behind it.
import AppKit

let scale = CGFloat(Double(CommandLine.arguments[1])!)
let source = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../dmg.png")
let design = NSBitmapImageRep(data: try Data(contentsOf: source))!.cgImage!
let dw = design.width, dh = design.height
let space = CGColorSpace(name: CGColorSpace.sRGB)!

func canvas(_ w: Int, _ h: Int) -> CGContext {
    CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
              space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
}

// Work at the design's own size. Rectangles below are in its pixels, measured from the top.
let work = canvas(dw, dh)
work.draw(design, in: CGRect(x: 0, y: 0, width: dw, height: dh))
let pixels = work.data!.bindMemory(to: UInt8.self, capacity: dw * dh * 4)

// Each row of a painted icon is filled by blending from the pixel on its left to the one on its
// right, which keeps the background and carries the line on behind the real icon.
for icon in [(x: 334..<628, y: 480..<776), (x: 1608..<1918, y: 492..<758),
             (x: 395..<565, y: 795..<868), (x: 1630..<1895, y: 795..<868)] {
    for y in icon.y {
        let left = (y * dw + icon.x.lowerBound - 1) * 4, right = (y * dw + icon.x.upperBound) * 4
        for x in icon.x {
            let t = Double(x - icon.x.lowerBound + 1) / Double(icon.x.count + 1)
            for c in 0..<4 {
                pixels[(y * dw + x) * 4 + c] = UInt8((Double(pixels[left + c]) * (1 - t) + Double(pixels[right + c]) * t).rounded())
            }
        }
    }
}

// The spare space below keeps the bottom line visible when Finder adds its tab and path bars.
let corner = ((dh - 12) * dw + 40) * 4
let edge = CGColor(colorSpace: space, components: [0, 1, 2].map { CGFloat(pixels[corner + $0]) / 255 } + [1])!
let out = canvas(Int(922 * scale), Int(518 * scale))
out.setFillColor(edge)
out.fill(CGRect(x: 0, y: 0, width: out.width, height: out.height))
out.interpolationQuality = .high
out.draw(work.makeImage()!, in: CGRect(x: 0, y: 60 * scale, width: 922 * scale, height: 458 * scale))
// Cards sit where Finder puts the names: centred under each icon, 349.5 points from the top.
out.scaleBy(x: scale, y: scale)
out.setFillColor(CGColor(colorSpace: space, components: [0.80, 0.80, 0.82, 1])!)
for (name, x) in [("Mickey", CGFloat(197)), ("Applications", CGFloat(725))] {
    let text = (name as NSString).size(withAttributes: [.font: NSFont.systemFont(ofSize: 14)])
    let width = (text.width + 8).rounded(), height: CGFloat = 19   // the size of Finder's blue highlight
    let card = CGRect(x: x - width / 2, y: 518 - 349.5 - height / 2, width: width, height: height)
    out.addPath(CGPath(roundedRect: card, cornerWidth: 5, cornerHeight: 5, transform: nil))
    out.fillPath()
}

let png = NSBitmapImageRep(cgImage: out.makeImage()!)
png.size = NSSize(width: 922, height: 518)
try png.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: CommandLine.arguments[2]))
