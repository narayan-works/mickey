import SwiftUI

/// Design tokens adapted from /Users/narayan/Documents/GitHub/portfolio/src/styles/global.css
enum PixMickeyTheme {
    static let bgPrimary = Color(red: 10/255, green: 10/255, blue: 10/255)          // #0a0a0a
    static let bgSurface = Color(red: 51/255, green: 51/255, blue: 51/255)          // #333333
    static let bgSurfaceHover = Color(red: 61/255, green: 61/255, blue: 61/255)     // #3d3d3d
    static let bgGlass = Color(red: 40/255, green: 40/255, blue: 40/255).opacity(0.9)

    static let textPrimary = Color(red: 218/255, green: 221/255, blue: 208/255)     // #DADDD0
    static let textSecondary = Color(red: 160/255, green: 160/255, blue: 160/255)   // #A0A0A0
    static let textMuted = Color(red: 110/255, green: 110/255, blue: 110/255)       // #6e6e6e

    static let borderSubtle = Color(red: 218/255, green: 221/255, blue: 208/255).opacity(0.12)
    static let borderFocus = Color(red: 218/255, green: 221/255, blue: 208/255).opacity(0.25)

    static let accentBlue = Color(red: 54/255, green: 76/255, blue: 228/255)        // #364CE4
    static let accentGreen = Color(red: 66/255, green: 189/255, blue: 73/255)       // #42BD49
    static let accentOrange = Color(red: 246/255, green: 99/255, blue: 26/255)      // #F6631A
    static let accentSky = Color(red: 104/255, green: 181/255, blue: 237/255)       // #68B5ED

    static let radiusSm: CGFloat = 4
    static let radiusMd: CGFloat = 8
}
