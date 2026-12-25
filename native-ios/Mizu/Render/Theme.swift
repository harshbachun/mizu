import Foundation

/// Scene palettes for the system appearance. Dark is the blue hour before
/// dawn; light is the same road just after sunrise. The car's dash and the cup
/// stay the same, only the world outside and the trim change.
struct Theme {
    let sky: [(at: Float, color: RGBA)]
    let stars: Float
    let mountainFar: RGBA
    let mountainNear: RGBA
    let groundTop: RGBA
    let groundBottom: RGBA
    let road: RGBA
    /// The headlight pool on the road.
    let glow: RGBA
    let edge: RGBA
    let dash: RGBA
    let rail: RGBA
    let roof: RGBA
    let pillar: RGBA
    let dashLip: RGBA

    static let night = Theme(
        sky: [(0, RGBA(0x0D1222)), (0.45, RGBA(0x1F2B4A)), (0.78, RGBA(0x52668F)), (0.93, RGBA(0xB49A95)), (1, RGBA(0xE2B48D))],
        stars: 1,
        mountainFar: RGBA(0x34415F),
        mountainNear: RGBA(0x1D2639),
        groundTop: RGBA(0x141A29),
        groundBottom: RGBA(0x0C1019),
        road: RGBA(0x252B3B),
        glow: RGBA(0xFFD6A0, 0.22),
        edge: RGBA(0xDEE4F0),
        dash: RGBA(0xF0C878),
        rail: RGBA(0xAAB4C8),
        roof: RGBA(0x07090F),
        pillar: RGBA(0x080B12),
        dashLip: RGBA(0xA0B4DC, 0.22)
    )

    static let day = Theme(
        sky: [(0, RGBA(0x5D8FCF)), (0.5, RGBA(0x93BBE6)), (0.82, RGBA(0xCFE0F0)), (0.95, RGBA(0xF2E6D6)), (1, RGBA(0xF7E2C4))],
        stars: 0,
        mountainFar: RGBA(0x9DB2CC),
        mountainNear: RGBA(0x6E8A74),
        groundTop: RGBA(0x55705A),
        groundBottom: RGBA(0x34463A),
        road: RGBA(0x5F6571),
        glow: RGBA(0xFFF0D2, 0),
        edge: RGBA(0xF5F7FA),
        dash: RGBA(0xF6C454),
        rail: RGBA(0xD7DEE6),
        roof: RGBA(0xCFCCC4),
        pillar: RGBA(0xC3BFB6),
        dashLip: RGBA(0xDCEBFF, 0.35)
    )
}
