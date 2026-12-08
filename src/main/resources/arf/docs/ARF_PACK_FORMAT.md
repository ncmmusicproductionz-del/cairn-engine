# ARF shader packs (ARF API 3)

ARF is the render engine of ATOMICSTEXTURES3D. An ARF shader pack changes how the 3D view looks:
post-processing passes over the finished frame, and optionally a hook inside the world shaders.
API 2 adds engine effects a pack can switch on and tune: screen-space reflections (`arf_SSR`),
volumetric light with real sun shafts (`arf_Volumetric`), and PZ3D's sun shadow map, indoor/outdoor
field and lamps for your own passes (`<arf/shadows.glsl>`). API 3 adds flashlight and car headlight
beams in the air (with PZ3D's torch shadows) and the character's body on screen (`<arf/body.glsl>`:
tiredness, sickness, cold, pain, hits, breath). Packs written for older APIs keep working unchanged.

Drop the pack (a folder or a `.zip`) into `Zomboid/shaderpacks`, then pick and tune it in the
**ARF panel**: the **Shaders** button at the top of the screen, or F10 (Options > Mods > Render
Framework; console: `ARF_panel()`). The panel lists ARF packs and Minecraft packs together.

ARF does **not** run Minecraft (Iris/OptiFine) packs. Those packs are written for Minecraft's
renderer: its gbuffer programs, block IDs, chunk system and shadow pass do not exist in Project
Zomboid. Iris packs still work through AtomicsShaders as before; ARF packs are a separate format
built for PZ3D's world. `<arf/iris-compat.glsl>` makes porting the post passes of an Iris pack easier.

ATOMICSTEXTURES3D ships sixteen ARF packs, written to `Zomboid/shaderpacks` on start (panel button
**Install packs**, console `ARF_installExample()`): ARF-Example (every feature below, the one to copy),
ARF-Cinematic (depth of field, filmic grade, sun shafts), ARF-Dread (horror fog and grain, thick air that
catches lamp light, panic/injury effects), ARF-GoldenHour (volumetric sun shafts and screen god rays, warm
haze, sharpen), ARF-VHS1993 (tape look), ARF-Noir (black and white, shining wet streets, lamp glow) and
ARF-Toon (world.glsl cel shading, ink outlines), ARF-TiltShift (a two-pass separable blur whose size follows
the screen position, toy grade, stop-motion through arf_History), ARF-Bodycam (fisheye, compression, a pixel
font drawn in the shader for the REC / time overlay), ARF-NightVision (intensifier gain, choice options for the
phosphor and mask), ARF-Retro16 (pixelation, palettes, ordered dithering), ARF-Wasteland (heat shimmer,
dust haze), and since Cairn 1.26 ARF-Realism (aerial perspective, floor gloss, AgX), ARF-Autumn (foliage that
turns red and gold in world space, golden light), ARF-Blizzard (white-out that follows the snow, wind-driven
streaks, frost) and ARF-Vivid (local contrast, vibrance, ACES). Distance effects in the last three measure from
what the view is on and switch off in the 3D iso view (`arf_Fov` is tiny there: a long lens far away). Bundled packs are refreshed
when the mod updates, so copy one to a new folder name before editing it.

## Layout

```
MyPack/                     (or MyPack.zip - pack.json at the root or one folder down)
  pack.json                 name, version, author, buffers, textures
  options.json              options shown in the ARF panel (optional)
  profiles.json             named option presets, e.g. LOW / MEDIUM / HIGH (optional)
  lang/en.json              labels and tooltips for options (optional)
  shaders/
    composite0.fsh .. composite7.fsh   full-screen passes, run in order (all optional)
    final.fsh                          last pass, writes the display image (optional)
    world.glsl                         hook inside PZ3D's world shaders (optional)
    anything.glsl                      your own includes
  textures/                 PNGs declared in pack.json (8-bit, not interlaced)
```

Stages may also be named `.frag` or `.glsl`. A pack without `final.fsh` gets ARF's default final
(FXAA, vignette, dithering - **no tonemapping**: tonemap in your last composite). A pack with no
stages at all is ARF's default look.

## pack.json

```json
{
  "name": "My Pack",
  "version": "1.0",
  "author": "you",
  "description": "What it does.",
  "arfApi": 2,
  "defaultProfile": "MEDIUM",
  "buffers": {
    "aux0": { "format": "RGBA16F", "scale": 0.5, "clear": true, "clearColor": [0, 0, 0, 0] }
  },
  "textures": {
    "myNoise": { "file": "textures/noise.png", "filter": "linear", "wrap": "repeat" },
    "myLut": "textures/lut.png"
  }
}
```

- `buffers`: up to four extra render targets, `aux0`..`aux3`. Formats: RGBA8, RGBA16F, RGBA32F,
  R16F, RG16F, R32F. `scale` 0.0625..1 of the screen. `clear: false` keeps the contents between
  frames (for accumulation effects). Each aux buffer is double-buffered: a stage that writes `auxN`
  reads the previous contents through `arf_AuxN`.
- `textures`: up to four PNGs; the key is the `uniform sampler2D` name in your shaders.
- `ssr` and `volumetrics` (API 2): settings of the engine passes, see **Engine effects** below.
- `arfApi`: the ARF API the pack needs (1 or 2). A pack that asks for a newer API than the installed
  ATOMICSTEXTURES3D is refused with a message.

## Stages

Every stage is a fragment shader drawn over the whole screen. Write one `out vec4`.
Read the image so far from `arf_Color`. Default `#version` is `330 core`.

```glsl
#version 330 core
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
out vec4 fragColor;
void main(){
    vec3 c = texture(arf_Color, arf_UV).rgb;
    fragColor = vec4(c, 1.0);
}
```

- A composite writes the colour chain by default. Put `// arf:target aux0` in the stage (top-level
  file) to write `aux0` instead; the colour chain then passes through unchanged.
- `final.fsh` always writes the screen. Its output should be display colour (0..1).
- Colour before your tonemap is HDR: PZ3D's scene is display-referred around 0..1, and ARF's PBR
  highlights, lamps and wet reflections go above 1.

`#include "file.glsl"` is relative to the including file (`"/x.glsl"` = pack root).
`#include <arf/...>` is ARF's library. Every file is included once.

## Options

`options.json`:

```json
{
  "options": [
    { "id": "BLOOM",    "type": "bool",   "default": true, "label": "Bloom" },
    { "id": "STRENGTH", "type": "float",  "default": 0.2, "min": 0, "max": 1, "step": 0.05 },
    { "id": "SAMPLES",  "type": "int",    "default": 8, "min": 4, "max": 32, "step": 4 },
    { "id": "TONEMAP",  "type": "choice", "default": "ACES", "values": ["NEUTRAL", "ACES", "AGX"],
      "tooltip": "Shown in the panel." }
  ],
  "screen": ["BLOOM", "STRENGTH", "", "SAMPLES", "TONEMAP"]
}
```

Each option becomes a define in the stages that mention it:

| type   | define                                       | use                          |
|--------|----------------------------------------------|------------------------------|
| bool   | `ARF_OPT_BLOOM` = 1 or 0                     | `#if ARF_OPT_BLOOM`          |
| float  | `ARF_OPT_STRENGTH` = 0.2                     | `x * ARF_OPT_STRENGTH`       |
| int    | `ARF_OPT_SAMPLES` = 8                        | `for (...; i < ARF_OPT_SAMPLES; ...)` |
| choice | `ARF_OPT_TONEMAP` = index, and `ARF_OPT_TONEMAP_ACES` = 1 | `#ifdef ARF_OPT_TONEMAP_ACES` |

Float options are numbers like `0.25`, which the GLSL preprocessor cannot compare: test them with a
normal `if (ARF_OPT_X > 0.0)`, not `#if`. Bool, int and choice options work in `#if`.

Changing an option recompiles only the stages that use it. Values are saved per pack in
`Zomboid/shaderpacks/<pack>.arf.properties` (delete it to reset). `profiles.json` maps profile
names to option values; options a profile does not list return to their defaults.
`screen` sets the panel order; `""` draws a separator.

## Engine inputs (`#include <arf/uniforms.glsl>`)

World space is PZ3D's: **Z is up**, 1 unit = 1 tile, one floor = 2.44949 units, positions are
relative to `arf_WorldOrigin` (add it for absolute map coordinates).

| Samplers | |
|---|---|
| `arf_Color` | the image so far (HDR before your tonemap) |
| `arf_Scene` | the 3D scene as drawn this frame, never changed by stages |
| `arf_Depth` | depth (0..1 window depth) |
| `arf_GNormal` | world-space normal reconstructed from depth; `w` = 1 on geometry, 0 on sky |
| `arf_Bloom` | engine bloom of the scene (half resolution, HDR) |
| `arf_History` | last frame's final image |
| `arf_Noise` | 128x128 tiling noise, four independent channels |
| `arf_Aux0`..`arf_Aux3` | your buffers |
| `arf_SSR` | API 2: screen-space reflections - rgb reflected colour (HDR), a = how much the surface shows |
| `arf_Volumetric` | API 2: volumetric light (half resolution) - rgb in-scattered light (HDR), a = transmittance |
| `arf_ShadowMap` | API 2: PZ3D's sun/moon shadow map (depth 0..1) |
| `arf_Enclosure` | API 2: PZ3D's indoor/outdoor field (read it with `arfOutdoors`) |

Engine passes (normals, bloom, history, SSR, volumetrics) only run if a stage uses them. An input
inside `#if ARF_OPT_X ... #endif` counts only while the option is on, so an option can switch a pass off.

| Camera | |
|---|---|
| `mat4 arf_View, arf_Proj, arf_ViewProj` and `arf_Inv*`, `arf_Prev*` | PZ3D's camera; `arf_PrevViewProj` maps this frame's world positions to last frame's screen |
| `vec3 arf_CameraPos, arf_PrevCameraPos, arf_CameraWorldPos, arf_WorldOrigin, arf_CameraDir` | |
| `vec2 arf_ScreenSize, arf_TexelSize, arf_Jitter` | `arf_Jitter`: this frame's TAA sub-pixel jitter in UV units (0 when TAA jitter is off); ARF resolves it after your final |
| `float arf_Near, arf_Far, arf_Fov, arf_Aspect` | `arf_Far` follows the FarSight render distance |
| `int arf_ThirdPerson` | |

| Time, sky, weather | |
|---|---|
| `float arf_Time, arf_FrameTime` / `int arf_FrameCount` | real time |
| `float arf_GameTime` (hour 0..24), `int arf_Day`, `int arf_Season` (0 spring .. 3 winter) | in-game time |
| `vec3 arf_SunDir, arf_MoonDir, arf_LightDir, arf_SkyColor` / `float arf_DayFactor` | |
| `float arf_Rain, arf_Snow, arf_FogDensity, arf_Wind, arf_CloudCover, arf_Wetness` | 0..1; wetness lags rain |

| Light (API 2) | |
|---|---|
| `mat4 arf_ShadowMatrix` / `int arf_ShadowEnabled` | world position -> shadow-map clip space; 0 when PZ3D has no sun shadow |
| `vec3 arf_EnclosureOrigin, arf_EnclosureSize` / `int arf_EnclosureEnabled` | the indoor/outdoor field's box |
| `vec3 arf_SunColor, arf_AmbientColor` | PZ3D's direct light (sun by day, moon by night) and ambient light |
| `int arf_LightCount` / `vec4 arf_LightPos[32], arf_LightColor[32]` | the lamps nearest the camera: xyz position, w radius; rgb colour |

| Beams (API 3) | |
|---|---|
| `int arf_TorchCount` | flashlights, car headlights and lightbars this frame (at most 6) |
| `vec4 arf_TorchPos[6], arf_TorchDir[6], arf_TorchColor[6]` | origin + range; direction + cosine of the cone edge; colour + power |
| `mat4 arf_TorchMatrix[6]` / `sampler2D arf_TorchShadow` | beam i's shadow (all-zero matrix = none); 6 faces side by side, distance/range |

| Body (API 3) | |
|---|---|
| `float arf_Tired, arf_Sick, arf_Cold, arf_Wet, arf_Pain, arf_Exertion` | 0..1 from the character's stats |
| `float arf_AirTemperature` | outdoor air in degrees C |
| `float arf_BreathPhase` | 0..1 breathing cycle, exhale in the second half; faster when out of breath or panicking |
| `float arf_Blink` | eyelids, 0 open .. 1 shut: slow blinks and heavy lids when tired |
| `float arf_HitFlash` | 1 the moment the character is hurt, gone in about half a second |

| Player | |
|---|---|
| `int arf_IsIndoors, arf_NightVision, arf_IsAiming, arf_InVehicle` | |
| `float arf_Health, arf_Panic, arf_Drunk` | 0..1 |

Not in the API: per-pixel material IDs and unlit albedo. APIs are versioned: later APIs only add
names, they never rename them.

## Engine effects (API 2)

ARF computes these for you when a stage uses their sampler. Apply them with `<arf/effects.glsl>`:

```glsl
#include <arf/uniforms.glsl>
#include <arf/effects.glsl>
...
    vec3 c = texture(arf_Color, arf_UV).rgb;
#if ARF_OPT_SSR
    c = arfApplySSR(c, arf_UV, ARF_OPT_SSR_STRENGTH);          // mix(c, ssr.rgb, ssr.a * strength)
#endif
#if ARF_OPT_VOLUMETRIC
    c = arfApplyVolumetric(c, arf_UV, ARF_OPT_VOLUMETRIC_STRENGTH, 1.0); // c * transmittance + light
#endif
```

Do this before your tonemap (the values are HDR). The player can turn either pass off for every pack in
Mod Options (Screen-space reflections / Volumetric light); the samplers then read "no effect".

**Screen-space reflections** (`arf_SSR`) - up-facing surfaces reflect what is on screen: outdoor ground
while it is wet (follows `arf_Wetness`), with puddles from world-space noise and rain ripples, and
optionally every floor (`dry`). Missed rays outdoors reflect the sky colour. Green, saturated pixels
(grass, leaves) only shine inside puddles.

**Volumetric light** (`arf_Volumetric`) - a ray march through the air in front of every pixel. Sun or
moon light is blocked by PZ3D's sun shadow map, so light comes through windows, past trees and between
buildings in shafts; without a shadow map, roofs (the enclosure field) block it. Nearby lamps glow in the
air (no lamp shadows). Rain and PZ's fog thicken the air.

pack.json settings (all optional). A value can be a number, or the id of one of your options, which then
drives it from the ARF panel (bool = 1/0, choice = its index):

```json
"ssr":         { "wet": 1.0, "dry": "FLOOR_GLOSS", "puddles": 1.0, "steps": 32,
                 "maxDistance": 24, "thickness": 0.5, "resolution": 1.0 },
"volumetrics": { "density": "VOLUMETRIC_DENSITY", "lamps": "LAMP_GLOW", "sun": 1.0,
                 "anisotropy": 0.5, "steps": 20, "maxDistance": 48, "heightFalloff": 0.05,
                 "weather": 1.0, "resolution": 0.5 }
```

| ssr | default | |
|---|---|---|
| `wet` | 1 | scales wetness (0..2) |
| `dry` | 0 | reflection on every floor, also dry and indoors (0..1) |
| `puddles` | 1 | puddle coverage while wet (0..1) |
| `steps` / `maxDistance` / `thickness` | 32 / 24 / 0.5 | ray march quality, length and hit tolerance in tiles |
| `resolution` | 1 | 0.25..1 of the screen |

| volumetrics | default | |
|---|---|---|
| `density` | 0.004 | air density per tile (0..0.5); real shafts show from about 0.003 |
| `sun` | 1 | strength of sun/moon light in the air |
| `anisotropy` | 0.5 | Henyey-Greenstein g: 0 even glow, toward 1 a bright halo around the sun |
| `lamps` | 0.6 | lamp glow |
| `heightFalloff` | 0.05 | thinner air higher up (per tile) |
| `weather` | 1 | how much rain and fog thicken the air |
| `steps` / `maxDistance` / `resolution` | 20 / 48 / 0.5 | march quality and length, 0.25..1 of the screen |
| `beams` | 1 | flashlight, headlight and lightbar beams in the air (API 3); rain and fog make them stronger |
| `beamSteps` | 24 | march quality inside the beams |

A pack without these blocks that samples the effects uses the ARF Default pack's settings.

## Library

- `<arf/common.glsl>`: `arfLuma`, `arfIsSky`, `arfViewPos`, `arfWorldPos(uv, depth)`,
  `arfLinearDepth`, `arfProject(world)`, `arfReproject(world)`, `arfDither`, `arfNoise`,
  `arfToLinear`, `arfToGamma`.
- `<arf/tonemap.glsl>`: `arfTonemap(c, mode)` with 0 neutral (keeps PZ3D's colours), 1 ACES,
  2 AgX, 3 Reinhard, 4 clamp; also the individual functions.
- `<arf/pbr.glsl>`: `arfBRDF(n, v, l, albedo, rough, metal)` - the BRDF ARF uses in the world.
- `<arf/noise.glsl>`: hashes, value noise, fbm.
- `<arf/effects.glsl>` (API 2): `arfApplySSR(c, uv, strength)`, `arfApplyVolumetric(c, uv, strength, extinction)`.
- `<arf/body.glsl>` (API 3): `arfBodyUV(uv, strength)` (sickness sway, hit shake) and
  `arfBodyColor(c, uv, strength)` (eyelids and blinks, sallow tint, frost from the corners, pain pulse,
  hit flash, breath in freezing air) for a final stage, on display colours. Every bundled pack uses them
  behind its "Body effects" option.
- `<arf/shadows.glsl>` (API 2): `arfSunShadow(world, normal)` (3x3 PCF, 1 lit .. 0 shadow),
  `arfSunShadowHard(world)`, `arfShadowCoord`, `arfOutdoors(world)` (1 outside, 0 under a roof),
  `arfLampLight(world)` (nearby lamps, PZ3D's falloff), `arfTorchLight(i, world)` (beam i with its
  shadow, API 3), `arfPhaseHG(cosTheta, g)`.
- `<arf/iris-compat.glsl>`: Iris names (`colortex0`, `depthtex0`, `gbufferModelView`,
  `gbufferProjectionInverse`, `sunPosition`, `viewWidth`, `frameTimeCounter`, `rainStrength`...)
  in Minecraft's Y-up convention, so view-space maths from a ported pass keeps working. Delete
  your pack's own declarations of those names. Gbuffer, shadow-pass and block-ID code still has
  to be rewritten for PZ.

## world.glsl

Compiled into PZ3D's world shaders (walls, floors, characters, trees, vehicles) right after ARF's
PBR lighting, for every lit pixel:

```glsl
vec3 arfWorldHook(vec3 lit, vec3 albedo, vec3 position, vec3 normal){
    return lit;   // the colour to draw
}
```

It can use your options (`ARF_OPT_*`) and the world shaders' uniforms (`arf_Wetness`, `eye`,
`skyColor`, `ambientLight`, `directLight`, `skyDirection`...). The world shaders are built when
the 3D view starts, so **restart the game after changing world.glsl or its options**.

## Errors and reloading

A pack that fails to load or compile is skipped: ARF draws its default look and shows the first
error in the status line. The full log, with your file names and line numbers, is in
`Zomboid/arf/last-error.txt` and console.txt. With "Reload packs when their files change" on,
saving a pack file rebuilds it in game within about two seconds; the panel's Reload button
forces it.
