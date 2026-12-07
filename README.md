# Anubis Client (decompiled source)

Source reconstructed from the release jar `Anubis Client 1.0.jar` (`1.0+mc1.21.11`), a Fabric client mod licensed under GPL-3.0 (see `LICENSE`).

- Minecraft 1.21.11, Fabric Loader, Fabric API, Java 21
- Decompiled with Vineflower after Fabric Loom remapped the jar to Mojang mappings
- A few decompiler artifacts were fixed by hand so the project compiles

## Build

```sh
./gradlew build
```

Requires JDK 21. The mod jar is written to `build/libs/`.

## Sharing one build between several accounts

`coordinator/` is a small standalone Java server that lets several game instances work on the same schematic without buying the same items at the same time or building the same spot.

1. Build and start it once (on the PC running the game instances, or any PC they can reach):

   ```sh
   ./gradlew :coordinator:jar
   java -jar coordinator/build/libs/anubis-coordinator-1.0.jar 25599
   ```

2. In every instance, open Schematic Builder settings and set:
   - **Share Build With Other Instances**: on
   - **Coordinator Address**: `127.0.0.1:25599` (or the server PC's IP)
   - **Coordinator Session**: the same name on every instance
   - **Tile Size**: the same value on every instance (default 8)

The build is split into tiles of Tile Size × Tile Size columns. Each instance takes the free tile with work in it that is closest to it, builds only that tile, then takes the next one, so instances never queue at the same spot. Only one instance at a time buys a given item on the AH; the others keep building and retry later. Each instance buys only what its own tile needs, so set **Max Total Spend** per account and give each account its share of the money. When an instance disconnects, its tile is released for the others.

### Shared chest storage

With **Shared Chest Storage** on (default), the first instance to get the setup turn places a few large chests on flat ground just outside the build: about one large chest per four large chests' worth of materials, between 1 and **Max Shared Large Chests**. It buys the chests on the AH if it has none. Every instance then knows where they are and what is in them:

- Before buying an item, an instance first takes it from a shared chest if one has it.
- Spare purchased blocks are put into the shared chests instead of being sold: when an instance's inventory is full, and when the whole build is done.
- After each visit the instance reports the chest's contents to the coordinator, so the others know what is stored.
