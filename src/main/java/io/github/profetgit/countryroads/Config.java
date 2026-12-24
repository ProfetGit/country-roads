package io.github.profetgit.countryroads;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Settings in config/countryroads.json (on a server, the server's config folder). Gameplay settings apply at once.
 * The {@link Gen} section is what a new world is generated with: the first time a world loads it is copied into the
 * world's own countryroads.json and that copy is used from then on, because roads are planned across chunks and a
 * change halfway through a world would cut them off at the old chunks.
 */
public final class Config {
    /** The road generation revision new worlds get (see {@link Gen#revision}). */
    public static final int REVISION = 8;

    public static final int REACH_MIN = 400, REACH_MAX = 2000;

    /** World generation (fixed per world). */
    public static final class Gen {
        /** Village streets repainted in the road look. Off: vanilla streets, roads still dock onto them. */
        public boolean villageStreets = true;
        /** Roads cross water on bridges and boardwalks. Off: roads go round water, and villages with only water between them get no road. */
        public boolean bridges = true;
        /** The farthest two villages may lie apart (blocks, straight line) and still get a road between them (400 to 2000). A world made before the setting has 2000, what it always was. */
        public int roadReach = REACH_MAX;
        /** Roads differ: besides the plain lane there are cart tracks, gravel roads, footpaths, old paved roads and mud-brick roads. A world made before the setting keeps the plain lane. */
        public boolean roadVariety = true;
        /** Signposts at junctions and village ends, lamp posts near villages. */
        public boolean signposts = true;
        /** Abandoned camps beside some long roads. */
        public boolean waysideCamps = true;
        /** Milestones, lost carts, shrines, benches and hay carts, in percent of the normal rate (0 to 300). */
        public int roadsideProps = 100;
        /** Wheat fields beside plains roads, in percent of the normal rate (0 to 300). */
        public int wheatFields = 100;
        /**
         * Road generation revision the world was made with; a world's file without it is 0 (made before 1.0.0-beta.5).
         * 0: roads may run through outposts, ruined portals and other structures. 1: they go around them. 2: a road
         * joining another meets its height where the two already overlap, and a sharp bend at a bridge end is evened
         * (1.5-block steps). 3: structures on the underground structure step in #minecraft:village (trial chambers, dungeon mods) are not villages, surface
         * jigsaw structures named village or town are, and the countryroads:villages and not_villages tags apply. 4: structures in #countryroads:destinations get a branch road
         * from their nearest village, and signposts take MCA Reborn's village names. 5: roads see structures whose pieces lie up to 9 chunks (not 6) from their start chunk, and the router looks 9 (not 2) chunks beyond its search area. 6: roads go round, wind and meet villages at their streets. 7: a start another mod cancels does not count as a village (a dry run of the real start code), a world made with "generate structures" off gets no roads, and a world that already had chunks when the mod arrived drops villages its saved chunks do not hold. 8: roads go round the shaft and surface tunnel of a YUNG's Better Mineshafts entrance. An existing world keeps its revision: newer routing there would not meet the roads already
         * generated.
         */
        public int revision = REVISION;

        /** Revision of a world file that has no "revision" field: made before the field existed; the same for roadVariety (off). */
        static Gen read(String json) {
            Gen g = GSON.fromJson(json, Gen.class);
            var fields = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            if (g != null && !fields.has("revision")) g.revision = 0;
            if (g != null && !fields.has("roadVariety")) g.roadVariety = false;
            return g;
        }

        Gen copy() {
            return GSON.fromJson(GSON.toJson(this), Gen.class);
        }

        void clamp() {
            roadReach = Math.clamp(roadReach, REACH_MIN, REACH_MAX);
            roadsideProps = Math.clamp(roadsideProps, 0, 300);
            wheatFields = Math.clamp(wheatFields, 0, 300);
        }
    }

    /** Defaults for new worlds. */
    public Gen newWorlds = new Gen();
    /** Chunks generated before the mod was installed get their road the first time they load (never lived-in ones). */
    public boolean roadsInOldChunks = true;
    /** Off: the Surveyor's Stake has no recipe, is hidden from recipe viewers and the creative menu, and does nothing (it stays registered). */
    public boolean surveyorsStake = true;
    /** The Surveyor's Stake builds paths from houses to the nearest road. */
    public boolean housePaths = true;
    /** Threads for planning roads and sampling terrain in the background, each; 0 = automatic (fewer inside the game, more on a server). Read when the game starts. */
    public int backgroundThreads = 0;
    /** Walking speed bonus on roads, percent (0 to 50). */
    public int playerSpeed = 20;
    /** Speed bonus for horses, donkeys, mules and camels on roads, percent (0 to 50). */
    public int mountSpeed = 30;
    /** No monsters spawn on the road surface. */
    public boolean noMonstersOnRoads = true;
    /** Roads drawn as light lines on maps. */
    public boolean roadsOnMaps = true;
    /** MCA Reborn: a village it makes where a road's signposts already name one takes that name (worlds made with 1.0.0-beta.16 or later). */
    public boolean mcaVillageNames = true;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String NAME = "countryroads.json";
    private static Config current;
    private static Path file;
    /** The loaded world's generation settings; the global defaults while no world is loaded. */
    private static volatile Gen world;

    public static synchronized Config get() {
        if (current == null) load();
        return current;
    }

    public static Gen world() {
        Gen g = world;
        return g != null ? g : get().newWorlds;
    }

    public static synchronized void load() {
        file = CountryRoads.configDir.resolve(NAME);
        Config c = null;
        try {
            if (Files.isRegularFile(file)) c = GSON.fromJson(Files.readString(file), Config.class);
        } catch (Exception e) {
            CountryRoads.LOG.warn("Country Roads: cannot read {}, using defaults ({})", file, e.toString());
        }
        current = c == null ? new Config() : c;
        if (current.newWorlds == null) current.newWorlds = new Gen();
        current.newWorlds.revision = Integer.getInteger("countryroads.revision", REVISION);
        current.clamp();
        save();
    }

    private void clamp() {
        newWorlds.clamp();
        playerSpeed = Math.clamp(playerSpeed, 0, 50);
        mountSpeed = Math.clamp(mountSpeed, 0, 50);
        backgroundThreads = Math.clamp(backgroundThreads, 0, 16);
    }

    public static synchronized void save() {
        if (current == null || file == null) return;
        current.clamp();
        write(file, current);
    }

    /** Server starting: read the world's own generation settings, or give a new world the current defaults. */
    public static void worldStarting(MinecraftServer server) {
        Path f = server.getWorldPath(LevelResource.ROOT).resolve(NAME);
        Gen g = null;
        try {
            if (Files.isRegularFile(f)) g = Gen.read(Files.readString(f));
        } catch (Exception e) {
            CountryRoads.LOG.warn("Country Roads: cannot read {}, using the defaults for new worlds ({})", f, e.toString());
        }
        boolean fresh = g == null;
        if (fresh) {
            g = get().newWorlds.copy();
            write(f, g);
        }
        g.clamp();
        world = g;
        io.github.profetgit.countryroads.world.OldChunks.start(server, fresh, g.revision);
    }

    public static void worldStopped() {
        world = null;
        io.github.profetgit.countryroads.world.OldChunks.stop();
    }

    private static void write(Path f, Object o) {
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(o));
        } catch (Exception e) {
            CountryRoads.LOG.warn("Country Roads: cannot write {} ({})", f, e.toString());
        }
    }
}
