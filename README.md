# Cairn Engine

Cairn is a from-scratch 3D game engine written in Java on LWJGL 3 (OpenGL, GLFW, Vulkan) and JOML.
It has first-person, third-person, isometric and free "director" cameras, a native world renderer,
shader packs (ARF), far-terrain LOD, and a GL test rig.

Cairn started life as Cairn360, which plays Project Zomboid's data in 3D. This repository is the
engine on its own, so anyone can build their own games and tools on it. No game files are included.

## Status: work in progress

The engine does not build on its own yet. Known gaps:

- **ARF core (`atomics.arf`) source is missing.** Code that uses it (`ArfLink`, `ArfGuard`, …) will not compile until it is restored.
- **Some files still reference game-side classes** that were left out, such as `SpriteArt`, `VanillaRoofs`,
  `SpriteCarve` and `SpriteFit`. These need small interfaces, so a game "pack" can plug in its own content.
- `Characters` uses `jassimp` (Assimp bindings), which is not yet declared as a dependency.

Contributions that close these gaps are welcome.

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
src/main/java        engine (cairn.*, atomics.dh)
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

MIT. See [LICENSE](LICENSE).
