---
date: 2026-12-13
tags: [mizu, research, physics]
---
# GitHub repos for improving the water engine

> [!note] Outcome
> This research led to v2: a shallow-water solver written from scratch in `sim/shallowWater.ts`, now the default. v1 stays available with the M key or `?model=v1`. See [[Mizu prototype#How it's built]].

Survey of open-source water simulations that could improve Mizu's `WaterModel`. When this was written, Mizu used v1 (`sim/springSurface.ts`): a damped spring for the bulk slosh, plus a 40×40 wave heightfield. Stars, licenses and last push dates were checked with the GitHub API on 2026-12-13.

## Shortlist

| Repo | What it is | License | ★ | Last push | Fit for Mizu |
|---|---|---|---|---|---|
| [matthias-research/pages](https://github.com/matthias-research/pages) → `tenMinutePhysics/20-heightFieldWater.html`, `18-flip.html`, `17-fluidSim.html` | Ten Minute Physics demos: heightfield water with body coupling, 2D FLIP, Eulerian fluid. Each is one small JS file. | 18-flip: MIT header. 20-heightField: **no header found**, so reimplement it from the PDF slides | 932 | 2026-10 | **Best next step (v2).** The heightfield update is short and stable (wave speed is clamped to `0.5·h/dt`, with separate position and velocity damping). It maps directly onto our 40×40 grid. FLIP is the route to real spill/splash. |
| [evanw/webgl-water](https://github.com/evanw/webgl-water) | Classic WebGL pool: heightfield waves, refraction, caustics, sphere interaction | MIT (header in `main.js`) | 1.3k | 2022 | **Rendering reference.** Caustics on the cup floor and refraction through the surface would make the water more convincing, which is the stated priority. Uses a GPU wave pass; the ideas port to Canvas or WebGL. |
| [matsuoka-601/WebGPU-Ocean](https://github.com/matsuoka-601/WebGPU-Ocean) | WebGPU MLS-MPM (~100k particles on integrated GPUs) plus screen-space fluid rendering | MIT | 577 | 2025-06 | Option for a future 3D-particle v3, with true spill sheets and droplets. Needs WebGPU (Safari has it in iOS 26). Heavy compared with our 3 ms frame budget. TypeScript, so it would be easy to read. |
| [matsuoka-601/WaterBall](https://github.com/matsuoka-601/WaterBall) | Same author: MLS-MPM water in a sphere you rotate and drag | MIT | 411 | 2025-02 | **Closest analogue to a moving container.** A good reference for driving a particle fluid with container acceleration. |
| [dli/fluid](https://github.com/dli/fluid) | WebGL PIC/FLIP particles in a box, with nice rendering | MIT | 1.2k | 2020 | WebGL1/2 alternative to the WebGPU particle route. |
| [nialltl/incremental_mpm](https://github.com/nialltl/incremental_mpm) | Step-by-step MLS-MPM tutorial code | MIT | 400 | 2019 | Learning reference if we build MPM ourselves. C# (Unity). |
| [xuxmin/pbf](https://github.com/xuxmin/pbf) | WebGL Position Based Fluids, surface tension, screen-space render | MIT | 6 | 2023 | Small but readable. PBF is stable at large time steps, which suits a phone. |
| [Erkaman/gl-water2d](https://github.com/Erkaman/gl-water2d) | 2D SPH in WebGL | NOASSERTION | 312 | 2016 | Only good for a 2D side-view spill experiment. License is unclear. |

## Rejected
- **PavelDoGreat/WebGL-Fluid-Simulation** (17k ★, MIT): 2D dye and smoke Navier–Stokes with no free surface. It is the wrong kind of fluid for a cup.
- **Celeris, skunami.js:** coastal and terrain shallow-water tools, either stale or with no traction. The technique matters (see below); the repos don't.
- **Bottle "wobble" shaders** (Unity gists, Godot port): damped sine offsets driven by velocity. Mizu's spring slosh already does this and more.

## Technique worth adopting without a repo
- **Virtual pipes / shallow water on a grid:** see lisyarus's [Simulating water over terrain](https://lisyarus.github.io/blog/posts/simulating-water-over-terrain.html). It conserves mass exactly, so overflow becomes "volume that left the rim cells" instead of a separate rule. It also handles large tilts better than the linear wave equation.

## Suggested path
1. **v2 model (`sim/shallowWater.ts`):** use shallow water or virtual pipes on the existing grid, with a circular mask. Apply car acceleration as an effective-gravity tilt to every cell. Overflow is the flux out of the rim cells. Keep the spring as a fallback behind `WaterModel`.
2. **Rendering pass:** adapt caustics and refraction ideas from evanw/webgl-water.
3. **Later (v3):** a particle model (FLIP, PBF or MLS-MPM) for droplets and spill sheets, only if v2 still doesn't look convincing.
