import simd

/// A colour with straight (not premultiplied) alpha, components 0…1, in sRGB.
struct RGBA {
    var v: SIMD4<Float>

    init(_ v: SIMD4<Float>) { self.v = v }

    /// 0xRRGGBB
    init(_ hex: UInt32, _ alpha: Float = 1) {
        v = SIMD4(Float(hex >> 16 & 0xFF) / 255, Float(hex >> 8 & 0xFF) / 255, Float(hex & 0xFF) / 255, alpha)
    }

    func alpha(_ a: Float) -> RGBA { RGBA(SIMD4(v.x, v.y, v.z, min(1, max(0, a)))) }

    func mixed(_ other: RGBA, _ t: Float) -> RGBA { RGBA(v + (other.v - v) * t) }

    /// As the GPU gets it: colour multiplied by alpha, a byte each.
    var packed: SIMD4<UInt8> {
        let c = SIMD4(v.x * v.w, v.y * v.w, v.z * v.w, v.w) * 255 + 0.5
        return SIMD4<UInt8>(truncatingIfNeeded: SIMD4<Int32>(c))
    }
}

/// A linear gradient along one axis, clamped at its ends. Two stops at the
/// same place make a hard step.
struct Gradient {
    enum Axis { case x, y }
    let axis: Axis
    let from: Float
    let to: Float
    let stops: [(at: Float, color: RGBA)]
}
