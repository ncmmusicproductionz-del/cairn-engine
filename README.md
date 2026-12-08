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

## Layout

```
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
