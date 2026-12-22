package io.github.profetgit.countryroads.client;

//? if >=26.3 {
import io.github.profetgit.countryroads.Config;
import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.profetsettings.ModDef;
import io.github.profetgit.profetsettings.ProfetSettings;
import io.github.profetgit.profetsettings.Setting;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.client.resources.language.I18n;

/** Country Roads' options for the shared Profet screen, bound to the same Config fields and file as the old screen. */
public final class CountrySettings {
    private CountrySettings() {}

    private static String t(String key) {
        return I18n.get("countryroads.settings." + key);
    }

    private static Setting bool(String k, Function<Config, Boolean> get, BiConsumer<Config, Boolean> set, boolean def) {
        return Setting.bool(k, t(k), t(k + ".desc"), () -> get.apply(Config.get()), v -> set.accept(Config.get(), v), def);
    }

    private static Setting percent(String k, int min, int max, Function<Config, Integer> get, BiConsumer<Config, Integer> set, int def) {
        return Setting.range(k, t(k), t(k + ".desc"), min, max, () -> get.apply(Config.get()), v -> set.accept(Config.get(), v), def)
            .format(v -> v + "%");
    }

    public static void register() {
        ProfetSettings.register(CountryRoads.ID, CountrySettings::create);
    }

    public static ModDef create() {
        Config d = new Config();
        ModDef m = new ModDef(CountryRoads.ID, "Country Roads", "Roads", ProfetSettings.modVersion(CountryRoads.ID), t("tagline"), "countryroads:icon.png")
            .issues("ProfetGit/country-roads");
        m.onChange = Config::save;
        m.group(t("group.roads"),
            percent("playerSpeed", 0, 50, c -> c.playerSpeed, (c, v) -> c.playerSpeed = v, d.playerSpeed),
            percent("mountSpeed", 0, 50, c -> c.mountSpeed, (c, v) -> c.mountSpeed = v, d.mountSpeed),
            bool("noMonstersOnRoads", c -> c.noMonstersOnRoads, (c, v) -> c.noMonstersOnRoads = v, d.noMonstersOnRoads),
            bool("roadsOnMaps", c -> c.roadsOnMaps, (c, v) -> c.roadsOnMaps = v, d.roadsOnMaps));
        m.group(t("group.paths"),
            bool("housePaths", c -> c.housePaths, (c, v) -> c.housePaths = v, d.housePaths),
            bool("roadsInOldChunks", c -> c.roadsInOldChunks, (c, v) -> c.roadsInOldChunks = v, d.roadsInOldChunks));
        m.group(t("group.newWorlds"),
            bool("villageStreets", c -> c.newWorlds.villageStreets, (c, v) -> c.newWorlds.villageStreets = v, d.newWorlds.villageStreets),
            bool("bridges", c -> c.newWorlds.bridges, (c, v) -> c.newWorlds.bridges = v, d.newWorlds.bridges),
            bool("roadVariety", c -> c.newWorlds.roadVariety, (c, v) -> c.newWorlds.roadVariety = v, d.newWorlds.roadVariety),
            Setting.range("roadReach", t("roadReach"), t("roadReach.desc"), Config.REACH_MIN / 100, Config.REACH_MAX / 100, () -> Config.get().newWorlds.roadReach / 100, v -> Config.get().newWorlds.roadReach = v * 100, d.newWorlds.roadReach / 100)
                .format(v -> I18n.get("countryroads.settings.roadReach.n", v * 100)),
            bool("signposts", c -> c.newWorlds.signposts, (c, v) -> c.newWorlds.signposts = v, d.newWorlds.signposts),
            bool("waysideCamps", c -> c.newWorlds.waysideCamps, (c, v) -> c.newWorlds.waysideCamps = v, d.newWorlds.waysideCamps),
            percent("roadsideProps", 0, 300, c -> c.newWorlds.roadsideProps, (c, v) -> c.newWorlds.roadsideProps = v, d.newWorlds.roadsideProps),
            percent("wheatFields", 0, 300, c -> c.newWorlds.wheatFields, (c, v) -> c.newWorlds.wheatFields = v, d.newWorlds.wheatFields));
        return m;
    }
}
//?}
