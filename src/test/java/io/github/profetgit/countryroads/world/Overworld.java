package io.github.profetgit.countryroads.world;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/** The vanilla overworld generator for a seed, built from the built-in registries (no world, no server). */
public final class Overworld {
    private static HolderLookup.Provider lookup;

    private Overworld() {}

    public static synchronized HolderLookup.Provider lookup() {
        if (lookup == null) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            lookup = VanillaRegistries.createWorldLookup();
            bindBiomeTags(lookup);
        }
        return lookup;
    }

    /**
     * The built-in registries come without tags (those load from data packs). Bind every biome's tags from the vanilla
     * tag files in the Minecraft jar, so biome.is(tag) works as in a world.
     */
    private static void bindBiomeTags(HolderLookup.Provider p) {
        var biomes = p.lookupOrThrow(Registries.BIOME);
        java.util.Map<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>, java.util.Set<net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome>>> tags = new java.util.HashMap<>();
        java.util.Map<String, java.util.Set<String>> cache = new java.util.HashMap<>();
        for (String name : TAGS) for (String biome : members(name, cache))
            tags.computeIfAbsent(net.minecraft.resources.ResourceKey.create(Registries.BIOME, net.minecraft.resources.Identifier.parse(biome)), k -> new java.util.HashSet<>())
                .add(net.minecraft.tags.TagKey.create(Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace(name)));
        try {
            var bind = net.minecraft.core.Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
            bind.setAccessible(true);
            for (var ref : (Iterable<net.minecraft.core.Holder.Reference<net.minecraft.world.level.biome.Biome>>) biomes.listElements()::iterator)
                bind.invoke(ref, tags.getOrDefault(ref.key(), java.util.Set.of()));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String[] TAGS = {"is_ocean", "is_deep_ocean", "is_river", "is_beach", "is_mountain", "is_hill", "is_forest", "is_taiga", "is_jungle", "is_badlands", "is_savanna", "is_overworld"};

    private static java.util.Set<String> members(String tag, java.util.Map<String, java.util.Set<String>> cache) {
        var hit = cache.get(tag);
        if (hit != null) return hit;
        java.util.Set<String> out = new java.util.HashSet<>();
        cache.put(tag, out);
        var in = Overworld.class.getClassLoader().getResourceAsStream("data/minecraft/tags/worldgen/biome/" + tag + ".json");
        if (in == null) throw new IllegalStateException("no vanilla biome tag " + tag);
        try (var r = new java.io.InputStreamReader(in)) {
            for (var v : com.google.gson.JsonParser.parseReader(r).getAsJsonObject().getAsJsonArray("values")) {
                String id = v.isJsonObject() ? v.getAsJsonObject().get("id").getAsString() : v.getAsString();
                if (id.startsWith("#")) out.addAll(members(id.substring(1).replace("minecraft:", ""), cache));
                else out.add(id.contains(":") ? id : "minecraft:" + id);
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return out;
    }

    public static TerrainSampler sampler(long seed) {
        HolderLookup.Provider p = lookup();
        var settings = p.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        var biomes = MultiNoiseBiomeSource.createFromPreset(
            p.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
        var generator = new NoiseBasedChunkGenerator(biomes, settings);
        RandomState state = RandomState.create(p.lookupOrThrow(Registries.NOISE), seed, settings.value());
        return new TerrainSampler(generator, state, LevelHeightAccessor.create(-64, 384));
    }
}
