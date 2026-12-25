import Metal
import QuartzCore
import simd

/// Draws the scene with Metal, in one pass: scenery, dash, cup, water, drops.
///
/// Everything is triangles with colours at their corners, and the GPU's 4×
/// multisampling smooths the edges. Parts that don't move are built once and
/// stay on the GPU; the rest (the road, the water, drops) is rebuilt each
/// frame, around 15 000 corners.
final class SceneRenderer {
    /// What a frame is drawn from, apart from the simulation.
    struct Look: Equatable {
        var night = true
        /// Settings → Scenery: the sky, road and windscreen; off, a plain backdrop in the roof's colour.
        var scenery = true
        /// See-through cup: clear plastic walls, the whole water body visible.
        var clear = false
        /// 0…1: scales camera shake and body motion (0 with Reduce Motion on).
        var motion = 1.0
        /// The scene's height in points: the screen's height at 393 points across.
        var height: Float = 852
    }

    private struct Uniforms {
        var matrix = SIMD4<Float>(1, 0, 0, 1)
        var offset = SIMD2<Float>.zero
        var size: SIMD2<Float>
        var clip: SIMD4<Float>
    }

    private struct BodyColors {
        var left = CupArt.mid.v, middle = CupArt.edge.v, right = CupArt.deep.v
        var top = RGBA(0xE9F8FF, 0.18).v, bottom = RGBA(0x0A285A, 0.42).v
        var span: SIMD4<Float>
        var alpha: SIMD4<Float>
    }

    /// The moving parts of a frame, in one list of triangles, with where each part is in it.
    struct Moving {
        var mesh = Mesh()
        var scenery = 0..<0, dropsBehind = 0..<0, surface = 0..<0, body = 0..<0
        var onWater = 0..<0, inFront = 0..<0, vignette = 0..<0
        /// How the view outside leans, radians, and the height it turns about.
        var lean: Float = 0
        var horizon: Float = 0
        /// The whole scene's small bob from the road, points.
        var bob: Float = 0
    }

    private static let samples = 4
    private static let format = MTLPixelFormat.bgra8Unorm

    let device: any MTLDevice
    private let queue: any MTLCommandQueue
    private let plain: any MTLRenderPipelineState
    private let inOpening: any MTLRenderPipelineState
    private let body: any MTLRenderPipelineState
    /// Draw always; or only where this frame's water hasn't been drawn yet. The water is slightly
    /// see-through but overlaps itself (waves, and a clear cup's front and back): keeping only the
    /// nearest piece at each pixel stops it adding up, without a separate layer for it.
    private let always: any MTLDepthStencilState
    private let once: any MTLDepthStencilState

    private var artFor: Look?
    private(set) var art: CupArt?
    private var fixed: (any MTLBuffer)?
    private var fixedRanges: (back: Range<Int>, cup: Range<Int>, front: Range<Int>) = (0..<0, 0..<0, 0..<0)

    /// Three buffers for the moving parts, taken in turn: the GPU may still be reading the last two.
    private var buffers: [(any MTLBuffer)?] = [nil, nil, nil]
    private var turn = 0
    private var smooth: (any MTLTexture)?
    private var stencil: (any MTLTexture)?

    private let landscape = Scenery()
    private var water = WaterArt()
    private var moving = Moving()

    /// Nil without a usable GPU.
    init?() {
        guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue(),
              let library = device.makeDefaultLibrary(), let vertex = library.makeFunction(name: "sceneVertex") else { return nil }
        self.device = device
        self.queue = queue
        func pipeline(_ fragment: String) -> (any MTLRenderPipelineState)? {
            let d = MTLRenderPipelineDescriptor()
            d.vertexFunction = vertex
            d.fragmentFunction = library.makeFunction(name: fragment)
            d.rasterSampleCount = Self.samples
            d.stencilAttachmentPixelFormat = .stencil8
            let color = d.colorAttachments[0]!
            color.pixelFormat = Self.format
            color.isBlendingEnabled = true
            color.sourceRGBBlendFactor = .one
            color.sourceAlphaBlendFactor = .one
            color.destinationRGBBlendFactor = .oneMinusSourceAlpha
            color.destinationAlphaBlendFactor = .oneMinusSourceAlpha
            return try? device.makeRenderPipelineState(descriptor: d)
        }
        func stencilState(once: Bool) -> (any MTLDepthStencilState)? {
            let d = MTLDepthStencilDescriptor()
            if once {
                let s = MTLStencilDescriptor()
                s.stencilCompareFunction = .equal
                s.depthStencilPassOperation = .incrementClamp
                d.frontFaceStencil = s
                d.backFaceStencil = s
            }
            return device.makeDepthStencilState(descriptor: d)
        }
        guard let plain = pipeline("sceneFragment"), let inOpening = pipeline("openingFragment"), let body = pipeline("bodyFragment"),
              let always = stencilState(once: false), let once = stencilState(once: true) else { return nil }
        self.plain = plain
        self.inOpening = inOpening
        self.body = body
        self.always = always
        self.once = once
        moving.mesh.reserve(24_000)
    }

    /// Set up a layer to be drawn to.
    func configure(_ layer: CAMetalLayer) {
        layer.device = device
        layer.pixelFormat = Self.format
        layer.framebufferOnly = true
        layer.isOpaque = true
        layer.colorspace = CGColorSpace(name: CGColorSpace.sRGB)
    }

    /// Is a point (scene points) on the cup?
    func isOnCup(_ p: CGPoint) -> Bool {
        guard let art else { return false }
        return Mesh.contains(art.silhouette, Point(Float(p.x), Float(p.y)))
    }

    // MARK: A frame

    /// Work out the moving parts of a frame.
    func build(_ look: Look, car: SensorCar, water sim: ShallowWater, particles: Particles) -> Moving {
        let theme = look.night ? Theme.night : Theme.day
        var m = moving
        moving = Moving() // so `m` owns its list, and filling it copies nothing
        m.mesh.removeAll()
        func part(_ fill: (inout Mesh) -> Void) -> Range<Int> {
            let from = m.mesh.count
            fill(&m.mesh)
            return from..<m.mesh.count
        }
        m.bob = Float(car.forces.az * 2.2 * look.motion)
        m.lean = landscape.lean(car, motion: look.motion)
        m.horizon = landscape.horizon(car, motion: look.motion)
        m.scenery = part { if look.scenery { landscape.build(into: &$0, car, theme, motion: look.motion) } }
        m.dropsBehind = part { WaterArt.drops(into: &$0, particles.drops, behind: true) }
        water.update(sim)
        m.surface = part { water.surface(into: &$0, sim, alpha: Self.waterAlpha(look.clear)) }
        m.body = part { if look.clear { water.body(into: &$0, sim) } }
        m.onWater = part {
            water.reflections(into: &$0, sim)
            water.waterline(into: &$0, clear: look.clear)
        }
        m.inFront = part {
            if let art { water.overLip(into: &$0, sim, rim: art.rim) }
            WaterArt.drops(into: &$0, particles.drops, behind: false)
        }
        m.vignette = part {
            WaterArt.vignette(into: &$0, sceneHeight: look.height, strength: Float(max(0, 1 - particles.sinceSpill / 0.6) * 0.9))
        }
        return m
    }

    private static func waterAlpha(_ clear: Bool) -> Float { clear ? 230 / 255 : 237 / 255 }

    /// Draw one frame. False if the system had no picture free to draw to.
    @discardableResult
    func draw(to layer: CAMetalLayer, _ look: Look, car: SensorCar, water sim: ShallowWater, particles: Particles) -> Bool {
        prepare(look, cup: sim.geometry)
        // Taken first: once it's here, the GPU is done with the oldest of the three buffers
        guard let picture = layer.nextDrawable(), let fixed,
              let commands = queue.makeCommandBuffer() else { return false }
        let m = build(look, car: car, water: sim, particles: particles)
        defer { moving = m }
        guard let vertices = upload(m.mesh.vertices),
              let encoder = commands.makeRenderCommandEncoder(descriptor: pass(into: picture.texture, look)) else { return false }

        let opening = art!.opening // made by prepare
        var still = Uniforms(size: SIMD2(sceneWidth, look.height), clip: SIMD4(opening.center.x, opening.center.y, opening.rx, opening.ry))
        still.offset.y = m.bob
        // The view outside turns about the middle of the horizon
        var leaning = still
        let c = cos(m.lean), s = sin(m.lean)
        leaning.matrix = SIMD4(c, s, -s, c)
        let pivot = Point(sceneMid, m.horizon)
        leaning.offset += pivot - Point(c * pivot.x - s * pivot.y, s * pivot.x + c * pivot.y)

        func draw(_ range: Range<Int>, of buffer: any MTLBuffer, _ pipeline: any MTLRenderPipelineState, once onlyOnce: Bool = false, _ uniforms: Uniforms) {
            guard !range.isEmpty else { return }
            var u = uniforms
            encoder.setRenderPipelineState(pipeline)
            encoder.setDepthStencilState(onlyOnce ? once : always)
            encoder.setVertexBuffer(buffer, offset: 0, index: 0)
            encoder.setVertexBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 1)
            encoder.setFragmentBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 1)
            encoder.drawPrimitives(type: .triangle, vertexStart: range.lowerBound, vertexCount: range.count)
        }

        let onWater = look.clear ? plain : inOpening
        draw(m.scenery, of: vertices, plain, leaning)
        draw(fixedRanges.back, of: fixed, plain, still)
        draw(m.dropsBehind, of: vertices, plain, still)
        draw(fixedRanges.cup, of: fixed, plain, still)
        draw(m.surface, of: vertices, onWater, once: true, still)
        if look.clear {
            let g = sim.geometry
            let half = Float(g.rTop) * Camera.scale
            var colors = BodyColors(
                span: SIMD4(sceneMid - half, sceneMid + half, Camera.project(0, 0, Float(sim.level)).y, Camera.project(0, -Float(g.rBottom), 0).y),
                alpha: SIMD4(repeating: Self.waterAlpha(true)))
            encoder.setFragmentBytes(&colors, length: MemoryLayout<BodyColors>.stride, index: 2)
            draw(m.body, of: vertices, body, once: true, still)
        }
        draw(m.onWater, of: vertices, onWater, still)
        draw(fixedRanges.front, of: fixed, plain, still)
        draw(m.inFront, of: vertices, plain, still)
        var steady = still
        steady.offset = .zero
        draw(m.vignette, of: vertices, plain, steady)
        encoder.endEncoding()
        commands.present(picture)
        commands.commit()
        return true
    }

    /// Build the parts that don't move, if anything they depend on changed.
    func prepare(_ look: Look, cup: CupGeometry) {
        var key = look
        key.motion = 1 // doesn't change them
        guard key != artFor else { return }
        artFor = key
        let a = CupArt(cup: cup, sceneHeight: look.height, theme: look.night ? .night : .day, scenery: look.scenery, clear: look.clear)
        art = a
        let all = a.back.vertices + a.cup.vertices + a.front.vertices
        fixed = all.withUnsafeBytes { device.makeBuffer(bytes: $0.baseAddress!, length: $0.count, options: .storageModeShared) }
        let cupFrom = a.back.count, frontFrom = cupFrom + a.cup.count
        fixedRanges = (0..<cupFrom, cupFrom..<frontFrom, frontFrom..<all.count)
    }

    private func upload(_ vertices: [Vertex]) -> (any MTLBuffer)? {
        turn = (turn + 1) % buffers.count
        let size = vertices.count * MemoryLayout<Vertex>.stride
        if buffers[turn].map({ $0.length < size }) ?? true {
            buffers[turn] = device.makeBuffer(length: max(512 * 1024, size * 3 / 2), options: .storageModeShared)
        }
        guard let buffer = buffers[turn] else { return nil }
        vertices.withUnsafeBytes { if let from = $0.baseAddress { buffer.contents().copyMemory(from: from, byteCount: size) } }
        return buffer
    }

    private func pass(into target: any MTLTexture, _ look: Look) -> MTLRenderPassDescriptor {
        if smooth?.width != target.width || smooth?.height != target.height {
            func texture(_ format: MTLPixelFormat) -> (any MTLTexture)? {
                let d = MTLTextureDescriptor()
                d.textureType = .type2DMultisample
                d.pixelFormat = format
                d.width = target.width
                d.height = target.height
                d.sampleCount = Self.samples
                d.usage = .renderTarget
                // On a phone these live only in the GPU's own tile memory: they take no RAM
                #if targetEnvironment(simulator)
                d.storageMode = .private
                #else
                d.storageMode = .memoryless
                #endif
                return device.makeTexture(descriptor: d)
            }
            smooth = texture(Self.format)
            stencil = texture(.stencil8)
        }
        let roof = (look.night ? Theme.night : Theme.day).roof.v
        let d = MTLRenderPassDescriptor()
        d.colorAttachments[0].texture = smooth
        d.colorAttachments[0].resolveTexture = target
        d.colorAttachments[0].loadAction = .clear
        d.colorAttachments[0].storeAction = .multisampleResolve
        d.colorAttachments[0].clearColor = MTLClearColor(red: Double(roof.x), green: Double(roof.y), blue: Double(roof.z), alpha: 1)
        d.stencilAttachment.texture = stencil
        d.stencilAttachment.loadAction = .clear
        d.stencilAttachment.storeAction = .dontCare
        d.stencilAttachment.clearStencil = 0
        return d
    }
}
