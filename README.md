![Country Roads](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/banner.webp)

<p align="center">
<a href="https://github.com/ProfetGit"><img src="https://raw.githubusercontent.com/ProfetGit/assets/main/buttons/github.webp" alt="GitHub" width="23.96%"></a>
<a href="https://ko-fi.com/profetgit"><img src="https://raw.githubusercontent.com/ProfetGit/assets/main/buttons/kofi.webp" alt="Ko-fi" width="23.96%"></a>
</p>

**A road to every door.** Country Roads gives your world roads that follow the land: through valleys, along rivers, over stone bridges and boardwalks, with signposts that say where they lead. They join villages as the world generates, and a Surveyor's Stake builds a path from your own front door. For Minecraft Java 26.4, 26.3, 1.21.1 and 1.20.1 on Fabric, Quilt, NeoForge and Forge.

<p align="center">
<img src="https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/clips/path-generation.webp" alt="A Surveyor's Stake path grows from a house door, bridges the lake and joins the main road" width="100%">
</p>

![Features](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-features.webp)

- **Roads between villages.** They follow the land: valleys first, hillside cuts instead of sheer walls, tunnels through rock when that is shorter, stone arch and timber bridges, boardwalks over shallow water. The look follows the biome.
- **No two roads alike.** Besides the plain lane there are cart tracks, gravel roads, footpaths between near villages, old paved roads and mud-brick roads (new worlds).
- **A look worth the walk.** Gallows signposts with the destination and the distance, lamp posts near villages, dry-stone walls and split-rail fences, wildflower verges, cairn milestones, lost carts, shrines, benches, hay carts, wheat fields in plains and the odd wayside camp.
- **Village streets that match.** The streets of vanilla villages get the road look, and every road joins the street at its edge.
- **Faster on the road.** You walk 20% faster on a road, mounts 30%. Monsters do not spawn on it, and roads are drawn on maps.
- **The Surveyor's Stake.** A path from your own door to the nearest road, free to build.
- **Old worlds too.** Chunks generated before you installed the mod get their roads when they load, as long as nobody has lived in them.

![How to use](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-how-to-use.webp)

Craft the **Surveyor's Stake** from paper over two sticks (it makes two). Place it by your door, or right-click a door or fence gate with it. The mod finds the way to the nearest road over real terrain and shows it in particles. Right-click again to build it. It costs nothing: the path is graded three blocks wide, bridges rivers with a medieval bridge and tunnels through rock when that is shorter. Place more stakes to show it where to go. A small card on the right of the screen shows what the path is doing and which buttons do what. To make a path between two points that joins no road, place a second stake where it should end, then sneak and right-click a stake.

For 20 minutes you can take the path up again (left-click the door with the stake, or break the stake). After that it is part of the land, or sneak and right-click to keep it at once.

![Settings](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-settings.webp)

Open them in Mod Menu on Fabric and Quilt, or from the Mods list on NeoForge and Forge: walking and riding speed on roads, no monsters on roads, roads on maps, house paths and roads in old chunks, and for new worlds road variety, road reach (how far apart two villages may lie and still get a road, 400 to 2000 blocks), village streets, bridges (off: roads stop at the shore of a river or lake so ships can pass), signposts and lamps, wayside camps, roadside finds and wheat fields. Gameplay settings apply at once. The world generation settings are copied into each world the first time it loads and stay fixed there.

![Compatibility](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-compatibility.webp)

Works with Terralith, Tectonic, Biomes O' Plenty, Geophilic, Dungeons and Taverns, Towns and Towers, Repurposed Structures, Streams Reflowing, UltraTerraForged, Cobblemon Additions, Cobbletowns, Integrated Villages and MCA Reborn: modded villages get roads too, modded village streets are left as they are, and roads cross Streams Reflowing's streams on their own timber bridges without damming them. Where a road crosses a Village Railways track, a crossing sign stands on each side. With MCA Reborn, a village it sets up where the signposts already name one takes the signposts' name (new worlds). On Fabric and Quilt it requires Fabric API; Mod Menu is optional there, for the settings screen.

![Installation](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-installation.webp)

Put the jar for your loader in your `mods` folder, for your Minecraft version (26.4 and 26.4.1, 26.3, 1.21.1 or 1.20.1): the `-fabric` jar on Fabric and Quilt (with Fabric API), the `-neoforge` jar on NeoForge, the `-forge` jar on Forge. On 1.20.1 NeoForge uses the `-forge` jar; Quilt has no 26.4 loader yet. Older Minecraft versions keep their earlier files. 1.20.1 has its own terrain. The cushion benches are 26.3 and 26.4 only, and 1.21.1 and 1.20.1 swap some newer roadside plants for older ones. Install it on the server and on the clients.

![Good to know](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-good-to-know.webp)

- Roads appear as chunks generate. Chunks you have already lived in are left alone.
- The roads are built from ordinary blocks.
- To take away a road, break it like any block: where you break the block a road is walked on, that spot stops counting as road (no speed bonus, monsters may spawn there again). There is no command that removes a whole road.
- For data pack and modpack makers, three structure tags (`data/countryroads/tags/worldgen/structure/<name>.json`, `"replace": false`), read in worlds made with 1.0.0-beta.11 or later (destinations: 1.0.0-beta.16 or later):
  - `countryroads:villages`: these structures count as villages and get roads (for modded villages whose name does not say village or town). Example: `{"replace": false, "values": ["mymod:hamlet"]}`.
  - `countryroads:not_villages`: these never count as villages (wins over everything).
  - `countryroads:destinations`: each of these surface structures (a dungeon entrance, a tower, an outpost) gets one branch road from its nearest village up to 1200 blocks away, ending just outside it. It is a dead end, not a way through, and a sign at the junction points to it. Empty by default, so roads stay as they are until a pack fills it. Structures built underground are left out.
- Roadside props can be changed by a data pack too. The seven props are the files `data/countryroads/props/<name>.json` with the names `lost_cart`, `milestone`, `milestone_stash`, `wayside_shrine`, `bench`, `hay_cart` and `hay_bales`. A pack (or a mod's data) that holds a file with the same name replaces the built-in one; the pack on top wins. Take the built-in file out of the mod's jar as a starting point. Fields:
  - `palette`: block states as text, such as `"minecraft:gold_block"` or `"minecraft:lantern[hanging=false]"`; `@main` in a name stands for the biome's wood (`"minecraft:@main_fence"`). A block from another mod works, with its default block entity.
  - `blocks`: a list of `[x, y, z, paletteIndex]`. x runs along the road, z toward the road (away from it when `front` is `"away"`), y 0 is the floor a player stands on and below 0 replaces ground. The whole prop must fit in 16 x 16 blocks, from height -16 to 31, at most 4096 blocks.
  - `front`: `"road"` (default) or `"away"`. `loot` (containers: `x`, `y`, `z`, `table`) and `entities` (the bench cushions) are optional.
  - `"blocks": []` switches that prop off.
  - A file that cannot be used (broken JSON, a missing field, an unknown block, a palette number that does not exist, too big) is named in one warning in the log and the built-in prop is used, so a mistake never switches the other props off.
  - It applies to newly generated land, and is read when the world or server starts and again on `/reload`. Example, a shrine whose stone bricks are gold (palette entry 16 of the built-in shrine): copy `wayside_shrine.json` into your pack as `data/countryroads/props/wayside_shrine.json` and change that entry to `"minecraft:gold_block"`.

![More from Profet](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-more-from-profet.webp)

<!-- promo:start -->
<p align="center">
<a href="https://www.curseforge.com/minecraft/mc-mods/travelers-lantern"><img src="https://raw.githubusercontent.com/ProfetGit/assets/main/promo/travelers-lantern.webp" alt="Traveler's Lantern: Your light. Hands free. Client or server." width="49%"></a>
<a href="https://www.curseforge.com/minecraft/mc-mods/far-out-zoom"><img src="https://raw.githubusercontent.com/ProfetGit/assets/main/promo/far-out-zoom.webp" alt="Far Out Zoom: The horizon, up close. Client side." width="49%"></a>
<a href="https://www.curseforge.com/minecraft/mc-mods/tidy-pockets"><img src="https://raw.githubusercontent.com/ProfetGit/assets/main/promo/tidy-pockets.webp" alt="Tidy Pockets: One click. All sorted. Client side." width="49%"></a>
<a href="https://www.curseforge.com/minecraft/mc-mods/having-a-blast"><img src="https://raw.githubusercontent.com/ProfetGit/assets/main/promo/having-a-blast.webp" alt="Having a Blast: One boom. Bouncy blocks. Client or server." width="49%"></a>
</p>
<!-- promo:end -->

![Support](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-support.webp)

Country Roads is free. If it saves you a long walk, a coffee helps fund the next update.

[![Support me on Ko-fi](https://raw.githubusercontent.com/ProfetGit/assets/main/kofi-banner.webp)](https://ko-fi.com/profetgit)

Want your own server to play on with friends? My BisectHosting affiliate link gives you 25% off the first month, and I get a small commission.

[![Get 25% off your first month at BisectHosting](https://raw.githubusercontent.com/ProfetGit/assets/main/bisecthosting-banner.webp)](https://url-shortener.curseforge.com/Pp2BN)

![License](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/title-license.webp)

All rights reserved; see [LICENSE](https://github.com/ProfetGit/country-roads/blob/main/LICENSE).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

![](https://raw.githubusercontent.com/ProfetGit/country-roads/main/docs/desc/divider.webp)
