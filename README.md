# Cairn Engine

Cairn is a from-scratch 3D game engine written in Java on LWJGL 3 (OpenGL, GLFW, Vulkan) and JOML.
It has first-person, third-person, isometric and free "director" cameras, a native world renderer,
shader packs (ARF), far-terrain LOD, and a GL test rig.

Cairn started life as Cairn360, which plays Project Zomboid's data in 3D. This repository is the
engine on its own, so anyone can build their own games and tools on it. No game files are included.

## Make your own game (no Project Zomboid needed)

```powershell
powershell -ExecutionPolicy Bypass -File NewGame.ps1 MyGame
```
```powershell
powershell -ExecutionPolicy Bypass -File games\MyGame\Run.ps1
```

`NewGame.ps1` copies the starter template (`templates/starter`) to `games/MyGame`. The first run
downloads a JDK and LWJGL/JOML, builds the Cairn core (`src/main/java`), then builds and starts your game.

The starter gives you a window, a ground, a player you walk with **WASD** (Shift to run), a third-person
orbit camera (hold the **right mouse button**), and every `.glb`/`.gltf` in `games/MyGame/assets/models`
placed in the world. Edit `games/MyGame/src/mygame/MyGameGame.java`:

- `setup()`: build your scene once.
- `update(dt)`: your game logic, every frame.
- `draw()`: rendering.

What the core gives you to build on:

| Package | What's in it |
|---|---|
| `cairn.asset` | glTF/GLB and OBJ loaders, textures, asset registry, content packs, material swaps, streaming |
| `cairn.render.gl` | GL backend (meshes, textures), shader programs, render targets, texture compression |
| `cairn.render` | sky, shadows, deferred lights, weather, water, foliage, temporal AA, far-world LOD, culling |
| `cairn.render.crowd` | instanced animated crowds (skeletons, `.x` animation files, wardrobes) |
| `cairn.frame` | geometry builder, static batches, procedural furniture, roofs, tree crowns |
| `cairn.view` | camera rig: orbit/third-person, follow, mouse look, view modes |

## Status: work in progress

- The core (`src/main/java`) builds on its own with LWJGL and JOML.
- The full renderer (`CairnRenderer`) and the gameplay systems are still in `src/zomboid/java`,
  because they're tied to Project Zomboid's data. Moving them into the core is ongoing work.
- **ARF core (`atomics.arf`) source is missing**; for now the Zomboid build takes it from an installed Cairn360 mod.

Contributions are welcome.

## Cairn360: Project Zomboid in 3D

Cairn360 is the first game built on Cairn. It plays Project Zomboid (Build 42) in 3D using the
game files from **your own** copy. You must own Project Zomboid on Steam. No game files are in
this repository.

First-time setup (Windows):

```powershell
powershell -ExecutionPolicy Bypass -File Setup.ps1
```

`Setup.ps1` finds your Project Zomboid (or asks you to pick its folder), downloads a Java JDK into `jdk\`,
compiles Cairn against your own `projectzomboid.jar`, and writes `Cairn.bat`. Until the ARF source is
in this repository, setup also needs an installed Cairn360 mod (`cairn.jar`) to take the ARF core from.

Then, with the Cairn launcher (`Cairn.bat`):

1. Install Project Zomboid from Steam (and run `Setup.ps1` once).
2. Start `Cairn.bat`. It looks for Project Zomboid. If it can't find it, click **Browse**
   and pick the folder with `projectzomboid.jar` in it.
3. Click **Play**. Cairn builds against your `projectzomboid.jar` and reads the maps, tiles,
   textures and sounds from your install.

The Zomboid-specific code is in `src/zomboid/java` (it compiles only against your `projectzomboid.jar`),
and the Cairn360 Lua mod is in `mod/Cairn360`. The mod folder has its own license
(`mod/Cairn360/42/LICENSE.txt`, credit required). Cairn360 also needs the ZombieBuddy mod, which is
not included.

Project Zomboid (c) The Indie Stone. Cairn is not affiliated with or endorsed by The Indie Stone.

## Layout

```
launcher/            Cairn launcher: finds your game, picks mods and memory, starts Cairn
src/zomboid/java     Project Zomboid side (needs your projectzomboid.jar)
mod/                 Cairn360 Lua mod and example content packs
tools/               game-loop template (gen_area.py makes TestArea.java), FindGame.ps1
src/main/java        Cairn core engine (builds without any game)
templates/starter    starter game template used by NewGame.ps1
games/               your games (made by NewGame.ps1)
src/main/resources   ARF shader packs and engine shaders
src/gltest/java      GL test rig
src/gltest/resources test maps (big_city, selftest_town)
src/test/java        unit tests
```

## Dependencies

- JDK 17+
- LWJGL 3.3.4: `lwjgl`, `lwjgl-glfw`, `lwjgl-opengl`, `lwjgl-vulkan`
- JOML 1.10.8

## License

Cairn is under the **Cairn360 License (attribution required)**; see [LICENSE](LICENSE) and [NOTICE](NOTICE).
In short: you may use, change and share Cairn, and make your own games with it, as long as you:

1. Credit it visibly, on the game and on every page it's published on:
   `Based on Cairn360 by AtomicHD - https://www.youtube.com/atomichd`
2. Keep LICENSE, NOTICE and the author line at the top of each source file.
3. Say that your version is modified, and don't present it as made or endorsed by AtomicHD.
4. You may sell your game or your modified version, as long as you follow 1 to 3.

Project Zomboid is a game by The Indie Stone and is not covered by this license.