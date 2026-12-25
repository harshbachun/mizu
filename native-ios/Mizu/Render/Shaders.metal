#include <metal_stdlib>
using namespace metal;

// Keep these in step with Vertex, Uniforms and BodyColors in Swift.
struct Vertex {
    float2 position;   // scene points
    uchar4 color;      // premultiplied
};

struct Uniforms {
    float4 matrix;     // 2 × 2, by columns
    float2 offset;
    float2 size;       // scene width and height
    float4 clip;       // the cup's opening: centre, radii
};

struct BodyColors {
    float4 left, middle, right;   // across the water, the middle one 30 % along
    float4 top, bottom;           // laid over it from the surface down to the floor
    float4 span;                  // left, right, surface, floor
    float4 alpha;                 // x: how see-through the water is
};

struct Varying {
    float4 position [[position]];
    float4 color;
    float2 scene;
};

vertex Varying sceneVertex(uint id [[vertex_id]],
                           const device Vertex *vertices [[buffer(0)]],
                           constant Uniforms &u [[buffer(1)]]) {
    float2 p = vertices[id].position;
    float2 moved = float2x2(u.matrix.xy, u.matrix.zw) * p + u.offset;
    Varying out;
    out.position = float4(moved.x / u.size.x * 2 - 1, 1 - moved.y / u.size.y * 2, 0, 1);
    out.color = float4(vertices[id].color) / 255;
    out.scene = p;
    return out;
}

/// Under half a step of noise, so slow gradients don't show bands.
static float4 dithered(float4 color, float2 pixel) {
    float noise = fract(52.9829189 * fract(dot(pixel, float2(0.06711056, 0.00583715)))) - 0.5;
    color.rgb += noise * color.a / 255;
    return color;
}

fragment float4 sceneFragment(Varying in [[stage_in]]) {
    return dithered(in.color, in.position.xy);
}

/// Only inside the cup's opening.
fragment float4 openingFragment(Varying in [[stage_in]], constant Uniforms &u [[buffer(1)]]) {
    float reach = length((in.scene - u.clip.xy) / u.clip.zw);
    float cover = saturate(0.5 - (reach - 1) / fwidth(reach));
    return dithered(in.color * cover, in.position.xy);
}

/// The side of the water in a see-through cup: darker to the right and towards the floor.
fragment float4 bodyFragment(Varying in [[stage_in]], constant BodyColors &c [[buffer(2)]]) {
    float x = saturate((in.scene.x - c.span.x) / (c.span.y - c.span.x));
    float3 color = x < 0.3 ? mix(c.left.rgb, c.middle.rgb, x / 0.3) : mix(c.middle.rgb, c.right.rgb, (x - 0.3) / 0.7);
    float y = saturate((in.scene.y - c.span.z) / (c.span.w - c.span.z));
    float4 none = float4(c.top.rgb, 0);
    float4 depth = y < 0.25 ? mix(c.top, none, y / 0.25) : mix(none, c.bottom, (y - 0.25) / 0.75);
    color = mix(color, depth.rgb, depth.a);
    return dithered(float4(color, 1) * c.alpha.x, in.position.xy);
}
