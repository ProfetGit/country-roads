package io.github.profetgit.countryroads.compat;

import io.github.profetgit.countryroads.CountryRoads;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * Integrated Villages (mod id {@code integrated_villages}) cancels the generation of the vanilla village types (and
 * Terralith's fortified villages) while its "Disable Vanilla Villages" setting is on, which is its default. The cancel
 * is at the start of ChunkGenerator.tryGenerateStructure, so for the weighted pick it is an option that fails: the set
 * moves on to its next entry, exactly like an entry whose generation point is invalid. The oracles mirror that, from
 * revision 3 on; without the mod nothing here applies.
 */
public final class IntegratedVillages {
    private IntegratedVillages() {}

    private static final Set<String> DISABLED = Set.of(
        "minecraft:village_desert", "minecraft:village_plains", "minecraft:village_snowy", "minecraft:village_savanna", "minecraft:village_taiga",
        "terralith:fortified_desert_village", "terralith:fortified_village");

    private static volatile Boolean disabled;

    /** True when this structure never generates because Integrated Villages cancels it. */
    public static boolean cancels(Holder<Structure> s, int revision) {
        if (revision < 3 || !CountryRoads.modLoaded.test("integrated_villages")) return false;
        if (!s.unwrapKey().map(k -> DISABLED.contains(k.identifier().toString())).orElse(false)) return false;
        return vanillaDisabled();
    }

    private static boolean vanillaDisabled() {
        Boolean d = disabled;
        if (d == null) disabled = d = read();
        return d;
    }

    private static boolean read() {
        try {
            for (ClassLoader cl : new ClassLoader[]{Thread.currentThread().getContextClassLoader(), IntegratedVillages.class.getClassLoader()}) {
                if (cl == null) continue;
                try {
                    Class<?> main = Class.forName("com.craisinlord.integrated_villages.IntegratedVillages", false, cl);
                    Object config = main.getField("CONFIG").get(null);
                    Object general = config.getClass().getField("general").get(config);
                    return general.getClass().getField("disableVanillaVillages").getBoolean(general);
                } catch (ReflectiveOperationException | LinkageError e) {
                    // try the next loader, then the file
                }
            }
            Pattern key = Pattern.compile("(?i)disable[ _]?vanilla[ _]?villages\"?\\s*[=:]\\s*(true|false)");
            try (var files = Files.list(CountryRoads.configDir)) {
                for (Path f : (Iterable<Path>) files.filter(p -> p.getFileName().toString().startsWith("integrated_villages"))::iterator) {
                    Matcher m = key.matcher(Files.readString(f));
                    if (m.find()) return Boolean.parseBoolean(m.group(1));
                }
            }
        } catch (Exception | LinkageError e) {
            CountryRoads.LOG.warn("Integrated Villages setting unreadable, assuming its default (vanilla villages off): {}", e.toString());
        }
        return true;
    }
}
