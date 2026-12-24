# Changelog

## 1.0.0-beta.27 — 2026-12-24

- Fixed: green patches of grass and moss in and beside roads where they do not fit (bright moss in savanna cart tracks, grass on sand, gravel and rock); the road and its edges now keep the ground around them.
- Changed: roads in forests and taiga no longer have bright green moss along their edges; jungle roads keep theirs.
- Fixed: with YUNG's Better Mineshafts, roads had wide gaps over mineshaft entrances, mostly where nothing showed on the surface; a road now stops only where the entrance or its tunnel is really in the way, and in new worlds it goes round a real entrance.

## 1.0.0-beta.26 — 2026-12-23

- Dynamic Trees: a road built into land that already exists no longer leaves bits of tree tops and invisible trunk pieces hanging, and no longer strips leaves off the trees beside it.
- Minecraft 26.3 gets new files again (Fabric, Quilt, NeoForge and Forge), with everything since beta.19: better-looking roads, six kinds of road and the new settings. The big speed-up of beta.24 is not in the 26.3 files.

## 1.0.0-beta.25 — 2026-12-22

- Runs on Minecraft 26.4.1 (Fabric, NeoForge and Forge): the 26.4 files are for both.
- Fixed: the game crashed at start on newer NeoForge builds for 26.4. Needs NeoForge 26.4.0.8 or newer.
- Roads differ from one another in new worlds: besides the plain lane there are cart tracks, gravel roads, narrow footpaths between near villages, old paved roads and mud-brick roads. New setting "Road variety" (on by default). Existing worlds keep their plain lanes.
- New setting "Road reach" for new worlds: how far apart two villages may lie and still get a road, from 400 to 2000 blocks (2000 by default, as before).
- Village Railways: where a road crosses a track, a "Railway crossing" signpost stands on each side.
- Via Romana: all the blocks our roads are made of, gravel, bridge planks and stone included, count as a path for its travel network.

## 1.0.0-beta.24 — 2026-12-22

- Much lighter on the processor, above all on Minecraft 1.21.1 and 1.20.1. On a 1.21.1 test server, making new land took about 2.5 times the game's own processor work with beta.22 and takes about 1.1 times now. A 1.20.1 test server needs less than half the processor work it did. The gain is smaller on 26.4 and together with C2ME.
- A new world on 1.21.1 starts in about 15 seconds instead of 27 on the same test server.
- New setting "Bridges" for new worlds (on by default, #9). Off: roads stop at the shore of a river or lake and go on from the other side, so boats and ships can sail through. Ponds, swamps and small brooks keep their low crossings, and house paths can still have bridges.
- Roads no longer lead to villages that are not there (#3, new worlds). When another mod or data pack cancels a village, no road is planned to it. The log names the kind of village that went missing.
- "Add my base to the street network" now works with terrain slab mods such as Countered's Terrain Slabs (#6). Their slabs on natural ground count as ground, not as something a player built. Slabs can be sorted by hand with the block tags `countryroads:terrain_slabs` and `countryroads:built_slabs`.
- Roadside props can be changed or switched off with a data pack (#5): a modded statue for the shrine, for example. The project page says how.
- When terrain mods make a world slow, new land waits about 2 seconds for its roads instead of up to 20. The roads are painted in afterwards, and much sooner than before.
- On a busy computer the mod could take an ordinary world for a slow one, and then painted its roads in late. Fixed.
- A new world with "Generate structures" turned off gets no roads, since it has no villages to join.
- On a normal world the roads are exactly the same as in beta.22 (checked on the test seed).

## 1.0.0-beta.22 — 2026-12-18

- Minecraft 26.4 support (Fabric, NeoForge and Forge; Quilt has no 26.4 loader yet).
- Much better-looking roads in new worlds. Roads now follow the land and go round instead of cutting deep slots or standing on tall walls, bridges stay low over the water and run straight, and sharp kinks, loops round villages and sudden height jumps are gone. Roads already generated in an existing world stay as they were.
- Long straight stretches of road wind gently, staying out of water, off banks and away from buildings (new worlds only).
- A road that turned a corner at the edge of a village no longer loses that corner (it showed as two bridges with nothing between them).
- Plank walkways no longer hang in the air over water (new worlds only).
- Brand-new land can take about a second longer to appear than before, because a road that would look bad is planned again.
- ReTerraForged: worlds no longer freeze on creation, and generate far faster. The mod reads that terrain mod's own height map and no longer makes it build extra terrain.
- ReTerraForged: villages it allows are predicted as real generation does, so fewer villages are left without a road, and its ready-made trees are no longer cut in half by a road.
- The game never waits for road planning while chunks generate (C2ME, Chunky, slow terrain mods). A chunk whose plan is not ready generates anyway and gets its road shortly after, without anyone having to visit it.
- A road painted late is no longer left out because a modded structure stands there.
- Lighter in long sessions: background threads end when idle and far less road data is kept in memory.
- World creation and pregeneration no longer sit waiting when road planning is very slow (some terrain mods): new chunks come out after at most about 20 seconds, and their roads are painted in afterwards. Some wayside camps may be left out there. On worlds where planning is quick, nothing changes.

## 1.0.0-beta.19

- No more ledge inside a tunnel that turns sharply back on itself (new worlds only).
- Luki's Grand Capitals: roads now join its village streets instead of stopping at a door (new worlds only).
- Roads keep away from big structures (modded villages, castles, ruins) even when most of the structure lies far from the spot the game counts as its start. In new worlds only: roads already generated in an existing world stay as they were.

## 1.0.0-beta.18

- A modded structure that the road planner cannot generate (broken or unusual jigsaw pieces, as reported with SCG Extra) no longer stalls world creation: it is named once in the log, then roads simply ignore it.

## 1.0.0-beta.17

- A road taken away by anything other than your own hands (explosions, commands like /fill, WorldEdit) now stops counting as road there, as when you break it yourself: no speed bonus, and monsters may spawn there again. Before, those spots kept the speed bonus.

## 1.0.0-beta.16

- Roads to other places: modpack and data pack makers can list structures in the new `countryroads:destinations` tag (a dungeon entrance, a tower, an outpost). Each listed surface structure gets one branch road from its nearest village (up to 1200 blocks), ending just outside it, with a signpost naming it. The list is empty by default, so nothing changes until a pack fills it.
- MCA Reborn: when MCA sets up a village where the road signs already name one, the village takes the name on the signs, so signs and MCA's village name agree. Villages MCA already had, and names you give a village yourself, are kept. Setting `mcaVillageNames` in `config/countryroads.json` turns it off.
- These two apply to worlds made with this version or later. Older worlds keep exactly the roads and names they have.
- Cobblemon Additions and Cobbletowns villages get roads (since 1.0.0-beta.11, in worlds made with it or later); checked again with the real mods.

## 1.0.0-beta.15

- Village Railways: roads no longer break the railway lines. Where a road meets a line, the rails and the block under them stay as they are, so the road simply crosses the track. Before, parts of the track could turn into road, bank or bridge stone.
- Worlds without railways keep exactly the roads they have.

## 1.0.0-beta.14

- Dynamic Waters: Realistic Flowing Rivers: roads no longer cut its flowing rivers in half or stand high above them. Where a road meets one of its rivers it now fords it or crosses on a deck or boardwalk, the way it already did for Streams Reflowing, and the river keeps flowing under it.
- Worlds without Dynamic Waters or Streams Reflowing keep exactly the roads they have.

## 1.0.0-beta.13

- Less lag in big modpacks (Tectonic, Distant Horizons, Chunky and the like): inside the game, Country Roads now uses fewer background workers and gives them the lowest priority, so they no longer compete with the game's own drawing while new land loads. Before, on a 24-thread PC they could keep around 36 threads busy next to the other mods' own.
- New setting "Background threads" (automatic by default; takes effect after restarting the game). Dedicated servers keep their old worker counts, and roads generate exactly as before.

## 1.0.0-beta.12

- Integrated Villages: with its default setting (vanilla villages off) roads no longer lead to villages that never appear. Before, Country Roads still counted the plain vanilla villages (and Terralith's fortified ones) that Integrated Villages cancels, so roads were planned toward empty ground.
- Integrated Villages: the floating airship villages get no roads (before, roads ran to the ground under them or gave up at the sea).
- Integrated Villages: roads now meet the village streets (paths) of its villages and join them, as they do in vanilla villages; before, most of its villages were reached only through a door or not at all.
- Cobbletowns: the city of Cherrygrove gets roads like the other towns. Ruined cities from other mods still do not.
- Worlds made with an older version and worlds without these mods keep exactly the roads they have.

## 1.0.0-beta.11

- NeoForge and Forge: Country Roads now sets up a world before the world starts loading, as it always did on Fabric and Quilt. Before, the area around spawn generated before the set-up ran. That had two effects. A world reopened in the same game (leave, then rejoin) got no roads in its spawn area. A world made with an older version got its new roads planned by the newer rules, so a new road could fail to meet the old one, or a bridge could end halfway across a river.
- Roads painted in after their chunks generated (when the game could not wait, or in old chunks) now also clear the leaves of trees they cut next to chunks that were not loaded yet. Those leaves are cleared once the chunk next to them loads. Before, those crowns stayed in the air.
- Dungeon, trial chamber and other underground structures that mods add to the village list are no longer treated as villages: roads no longer head for a village that is under the ground and vanish. Villages and towns from mods that leave them off the village list now get roads too, when their name says village or town (Terralith's fortified villages, most Cobbletowns towns); for any other, use the list below.
- New lists for pack makers: put a structure in `countryroads:villages` to make roads visit it, or in `countryroads:not_villages` to keep roads away from it as a village. Both start empty.
- Roads in every world generate as before, except that new worlds skip the underground "villages" above; worlds made with an older version keep exactly the roads they have.

## 1.0.0-beta.10

- Works with Lithium, Canary and Radium again: beta.9 stopped the game from starting with them, or froze it while loading the world (on Fabric, NeoForge and Forge alike; also through Sinytra Connector). Checked with Lithium on 26.3, 26.2 and 1.21.1, Canary on 1.20.1, in the Craftoria modpack (500+ mods) with Lithium added and in Craft to Exile 2 (330 mods, Radium). The speed-up beta.9 brought for respawning in new ground keeps working with them.
- C2ME, and every version before 26.3: each new chunk held a world generation thread while its roads were planned, waiting for a wayside camp that only 26.3 has. With C2ME every one of its threads could end up waiting there, so new chunks stopped loading until the planning caught up; without C2ME it slowed generation for everyone. Nothing waits there now: the roads are planned while the chunk generates. Tested on 1.21.1 NeoForge: with C2ME none of its threads wait any more (all of them did in beta.9), without C2ME a fresh area finishes loading in 35-39 s instead of 48 s on a busy 8-thread test.
- Big NeoForge modpacks: in Craftoria every chunk lost Country Roads' road data the first time it was saved, so roads gave no speed bonus, monsters spawned on them, and roads were painted a second time over themselves when their chunks loaded again (or left out next to their own blocks). The data is now also saved through the loader's own chunk save event, whatever mod does the saving (NeoForge, and Forge on 1.20.1 and 1.21.1): all 1601 road spots tested kept it.
- The parts of Country Roads that only speed up chunk loading can no longer stop the game from starting if another mod changes the same code: the game logs one warning and runs on without that speed-up.
- Leaving a world and opening it again (or another one) in the same game: road planning for the world you left stops at once, so the next world no longer waits behind it.
- Roads that are painted in after their chunks generated (when the game could not wait for them, and in chunks from before the mod was installed) fell every tree in their way whole, giant and modded trees included, instead of leaving pieces of branch floating; next to a village they are no longer left out because of the village's own houses.
- Digging up a road ends its speed bonus and the no-monsters rule on the spots you dug.
- New setting "Surveyor's Stake": off removes its recipe, hides it from JEI, EMI and REI and the creative menu, and makes stakes do nothing (for packs without house paths).
- Roads in every world generate exactly as before.

## 1.0.0-beta.9

- No more long freezes on respawn in big modpacks. A chunk that waits for its road no longer holds up the game's chunk loading: other chunks keep generating, and saved chunks (where you respawn) load right away. On 1.20.1 Forge with Terralith and Tectonic and without C2ME, respawning after reopening the world froze the server for 251 s before and 6 s now, and the ground ahead of a player moving at 10 blocks a second loaded with 3 s of stalls in 200 s, where before it never caught up. In a brand-new world with heavy terrain mods, road planning still falls behind fast travel.
- No more long freezes when you respawn, go through a portal or teleport into ground nobody has been to. The server waits at most 2 seconds for the roads there; after that the chunks around you generate right away and their roads are painted in a little later, from the same plans, once they are worked out. Leaves left hanging after a tree in the road is cleared are removed. On 1.21.1 NeoForge with C2ME, Distant Horizons, Tectonic and Terralith, respawning into new ground beside a road froze the server for 94-100 s (players were disconnected); it now takes 9.6 s, against 7.9 s without Country Roads. A wayside camp that was not planned yet by then is left out. `-Dcountryroads.waitCapMs=0` turns this off.
- Roads near players are planned first: chunks the game is waiting for, then chunks near a player, then planning ahead. The 81 chunks around a spot with roads were ready 25-30% sooner, world creation took as long as before.
- Terrain that roads were planned over is remembered with the world (in `data/countryroads/columns`, about 30 MB after travelling 7 km in our test), so after reopening a world the roads near you are planned in seconds instead of minutes. Changing the terrain mods empties it.
- Stopping the server no longer waits for roads still being planned; chunks that were still generating get their roads the next time they load.
- Structures that roads keep out of are looked up in parallel, so planning in new ground waits less on them.
- Roads in every world generate exactly as before (unless the server had to stop waiting for them, as above).

## 1.0.0-beta.8

- Now available for Minecraft 26.1.2 and 1.21.11 on Fabric, Quilt, NeoForge and Forge. Roads generate the same as on the other versions.
- Faster world loading with big terrain mods such as Terralith and Tectonic. On 1.20.1 with Terralith, Tectonic and eight other worldgen mods, a new world opened in 299 s instead of 919 s, and roads near a far-off spot were ready about 3 times sooner. Country Roads now reads terrain a whole chunk at a time where a road needs many columns, reads a single column about 40% faster (on versions before 26.2), works out a route's search area on spare cores ahead of the search, plans the layouts of several villages at once instead of one after another, and reuses the terrain it already read when it checks where villages stand, and checks where villages generate on several cores at once. Roads in every world generate exactly as before.
- Distant Horizons: the far-away chunks Distant Horizons generates for its distant terrain (its default "features" mode, on its own threads) no longer plan or wait for roads. Those chunks are only drawn as distant terrain and never saved; the real chunk gets its roads when you get close enough for it to generate.

## 1.0.0-beta.7

- Big modpacks no longer stall a world while it loads: a village standing over open ocean (an airship village, say) gets no road planned to it, instead of every nearby village spending seconds searching for a route that cannot exist. Roads in every world generate exactly as before.
- Works with UltraTerraForged: creating or loading a world no longer sits at 0% while roads are planned. Country Roads now reads the mod's own heightmap, one lookup per column instead of a whole noise column (about ten times faster, within one block of the old numbers in 94% of columns), so road planning on a UltraTerraForged world is about six times faster. Worlds without it are unchanged.

## 1.0.0-beta.6

- Works with Streams Reflowing: where a road meets one of its streams, the road crosses on the same timber bridge it builds over rivers (a three-wide plank deck, fence rails, log posts, lanterns on every other pair of posts) at its own height, with the stream running on underneath. On a diagonal road the bridge is laid straight, with a short piece of road leading onto each end. A stream crossing next to one of the road's swamp boardwalks, or a long shallow stretch of water over the road, gets the boardwalk's own slab-and-trapdoor walkway laid on the water instead, joining the boardwalk; a creek only a block or two across is forded. Bridges never dip in the middle, never step a full block, and run on in line with a bridge the road already builds. Roads and their banks no longer dam or fill its streams, and a signpost or lamp planned on the water, a bridge or a river it deepened stands on the bank instead. Worlds without Streams Reflowing generate exactly as before.
- Lamp posts, signposts, roadside props and orchard trees are back on roads that pass over underground structures such as mineshafts. Beta.5 left them out wherever a structure lay anywhere below the road, not only where one stands beside it.
- No more 1.5-block steps where a road joins another one at a narrow angle, or turns sharply right off the end of a bridge: the joining road meets the other road's height where the two already touch, and the ground beside the bridge end is raised to the deck. This applies to new worlds; worlds created before this version keep their roads exactly as planned.
- Minecraft 26.2: the Surveyor's Stake recipe shows up in the recipe book again once you pick up paper or a stick (the unlock failed to load and logged an error at startup since beta.3; crafting it by hand always worked).

## 1.0.0-beta.5

- Roads no longer cut through structures: pillager outposts, ruined portals, desert and jungle temples, witch huts, igloos, trail ruins and badlands mineshafts are seen when a road is planned. The road steers around them, and where it must pass close it stops short of the structure instead of carving into it. This applies to new worlds; worlds created before this version keep their roads exactly as planned, so no seams appear at old chunks.
- House paths from the Surveyor's Stake no longer dig into player builds made of natural-looking blocks (terracotta, stone, dirt). A build is now recognised by its shape: a room under a roof, or doors, windows, torches and other placed blocks anywhere in its walls. Many more building blocks also count (concrete, coloured terracotta, polished and cut stone, copper, panes, rails, workstations and more), both for house paths and for roads added to old chunks.
- Roads and bridges millions of blocks from the world centre no longer get doubled parapet walls, posts or wobbly edges.
- Timber bridges no longer stack two or three posts and lanterns where the road bends onto the bridge.

## 1.0.0-beta.4

- Works with C2ME on Forge 1.20.1 (also checked on Fabric 1.20.1 and 1.21.1, NeoForge 1.21.1): the server no longer fails to start because C2ME rewrites the feature placing code Country Roads hooks.

## 1.0.0-beta.3

- Now also for Minecraft 26.2, 1.21.1 and 1.20.1, on Fabric, Quilt, NeoForge and Forge (26.3 stays supported). The same seed gives the same roads on 26.3, 26.2 and 1.21.1; 1.20.1 has its own terrain, so its roads differ.
- On 1.21.1 and 1.20.1 some newer roadside plants are replaced by older ones, and the cushion benches are only on 26.3.
- A player without a network connection (some fake players from other mods) can no longer crash the server when it breaks a path block.

## 1.0.0-beta.2

- Now on NeoForge and Forge as well as Fabric and Quilt (Quilt uses the Fabric jar). Same roads on every loader: a world generated with the same seed gets the same roads, bridges, signposts and house paths.
- NeoForge and Forge need no extra library; Fabric and Quilt still need Fabric API.

## 1.0.0-beta.1

First public beta. Roads between villages generated with the world, over valleys, rivers, ravines and through rock, with bridges, tunnels, signposts, lamp posts, fences, roadside props, wheat fields and village streets. The Surveyor's Stake builds a free path from your door to the nearest road, or between two points. Worldgen settings and a Mod Menu screen, roads on maps, a speed bonus and no monsters on roads (all optional). Works with Terralith, Tectonic, Biomes O' Plenty, Geophilic and the Dungeons and Taverns, Towns and Towers and Repurposed Structures villages. Old chunks nobody has lived in get their roads when they load.

Known: villagers and traders do not use the roads yet.

## Development log

## 0.1.67 (unreleased)

- Two roads that run side by side to the same bridge now merge into one road instead of forking at the landing.
- The stake card moved to the right side of the screen and shows mouse and key icons instead of the words Right-click, Place and Break.

## 0.1.66 (unreleased)

- Sneak + right-click with the stake in hand now ends the path at the last stake (it only worked with an empty hand).
- The preview and the build card show the same block count (the path's length).
- The stake recipe unlocks when you pick up paper or sticks.
- The stake card is one small tooltip-style panel below the crosshair. The config screen is translatable.

## 0.1.65 (unreleased)

- The stake no longer writes to the chat or the action bar. A small card beside the crosshair says what the path is doing ("To the road · 177 blocks", "Ends at stake 2 · 144 blocks") and shows the one to three things you can do as key chips (Right-click Build, Sneak + Right-click End at last stake, Break Cancel). It shows while you hold a stake or look at one, and for a few seconds after anything changes. Failures give a short reason and one hint ("No way through", "Add stakes to steer round").
- The Surveyor's Stake tooltip lists the gestures.

## 0.1.64 (unreleased)

- Paths between two points: place the first stake, place a second one where the path should end, then sneak + right-click a stake. The path now runs from the first stake to the last one and joins no road. Sneak + right-click again to send it on to the nearest road as before.

## 0.1.62 (unreleased)

- Fixed bamboo floating in the air beside roads in bamboo jungles: the road's clear space took the lower blocks of a stalk and left the upper ones hanging. Bamboo, cactus and sugar cane now grow whole or not at all near a road.

## 0.1.61 (unreleased)

- Roads stay as fast to generate as before. The network is the same short-range one as in 0.1.54 (nearby villages joined as before), and only clusters of villages that would otherwise be cut off from each other get a long link (up to 2000 blocks). A long link is the one road whose plan a chunk waits for the longest, so these are kept to the few that are needed.
- Planning runs ahead of you: the roads of the ground around a player, and around where they are heading, are planned in the background, so exploring on foot, by boat or by elytra never waits for a road.
- Very long roads keep to a narrower corridor (no more than a 1200-block road gets), so a failed search costs less.

## 0.1.59 (unreleased)

- 75% fewer flowers and bushes beside roads (flower drifts, verge flowers and bushes, leaf bushes). Grass is unchanged.

## 0.1.58 (unreleased)

- Fixed grass blocks floating on top of bamboo (and cactus) beside roads: bamboo and cactus are not ground any more.

## 0.1.57 (unreleased)

- Fixed frozen bare grass where roadside props stood in snow, and trees being undone whole for a branch high over a bank.

## 0.1.56 (unreleased)

- When a road between two nearby villages cannot be built (water in the way), the villages are joined by another road if one is possible.

## 0.1.55 (unreleased)

- Roads up to 2000 blocks between far village groups; junction signposts no longer stand on the road they leave.

## 0.1.54 (unreleased)

- Settings file `config/countryroads.json` and a Mod Menu screen: walking and riding speed on roads, no monsters on roads, roads on maps, house paths, roads in old chunks, and for new worlds village streets, signposts and lamps, wayside camps, roadside finds and wheat fields (each world keeps the settings it was created with).

## 0.1.53 (unreleased)

- Roads reach villages with no streets (Towns and Towers inns and lighthouses) at a door.

## 0.1.51 (unreleased)

- Bridges: the deck stays at the water, never a viaduct from a hilltop; no bend in a bridge.

## 0.1.48 (unreleased)

- Works with Terralith, Tectonic, Biomes O' Plenty, Geophilic, Dungeons and Taverns, Towns and Towers and Repurposed Structures; modded village streets are left as they are and roads join them.

## 0.1.46 (unreleased)

- Roadside finds are rarer: a milestone every 250 blocks, lost carts, shrines and benches once in a few kilometres.

## 0.1.45 (unreleased)

- Wheat fields beside roads in plains: a big irregular field with water pockets and a scarecrow.

## 0.1.44 (unreleased)

- Roadside finds: cairn milestones (sometimes with a hidden stash), lost carts, wayside shrines, benches where the land drops away, hay carts near villages; wildflower verges by biome.

## 0.1.43 (unreleased)

- Roads leave a village over dry land, so a bridge no longer starts at the street.

## 0.1.40 (unreleased)

- Roads stay off mountain flanks and cut natural slopes instead of leaving a sheer wall.

## 0.1.37 (unreleased)

- Boardwalks over shallow water: a ragged ribbon of spruce slabs, flat trapdoors and campfire posts.

## 0.1.28 (unreleased)

- New road bridges: straight stone arch bridges and timber bridges, weathering and moss that grow from the water up.

## 0.1.27 (unreleased)

- On a road you walk 20% faster (Speed I) and mounts run 30% faster.

## 0.1.24 (unreleased)

- Village streets get the same look as the roads, and roads join them.

## 0.1.14 (unreleased)

- House paths use the medieval bridge for every crossing; the wood follows the biome.

## 0.1.0 (unreleased)

- First playable version: roads between villages generated with the world, signposts, lamp posts, wayside camps, fences and walls, no monsters on roads, roads on maps, roads added to chunks generated before the mod; the Surveyor's Stake builds a path from a house door to the nearest road.
