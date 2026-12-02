package io.github.profetgit.countryroads.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.profetgit.countryroads.Config;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The stake switch in the config: the stake's recipe and unlock advancement are not listed while it is off, and the
 * tag that hides it from JEI/EMI/REI is not listed while it is on. Every loader reads these through the resource manager.
 * Sits in countryroads.optional.mixins.json: a clash costs the switch, never the game.
 */
@Mixin(MultiPackResourceManager.class)
public abstract class StakeDataMixin {
    @ModifyReturnValue(method = "listResources", at = @At("RETURN"))
    private Map<Object, Object> countryroads$listResources(Map<Object, Object> original) {
        return countryroads$filter(original);
    }

    @ModifyReturnValue(method = "listResourceStacks", at = @At("RETURN"))
    private Map<Object, Object> countryroads$listResourceStacks(Map<Object, Object> original) {
        return countryroads$filter(original);
    }

    private static Map<Object, Object> countryroads$filter(Map<Object, Object> original) {
        boolean on = Config.get().surveyorsStake;
        Map<Object, Object> copy = null;
        for (Object key : original.keySet()) {
            if (!countryroads$hidden(key.toString(), on)) continue;
            if (copy == null) copy = new TreeMap<>(original);
            copy.remove(key);
        }
        return copy != null ? copy : original;
    }

    private static boolean countryroads$hidden(String id, boolean on) {
        if (!id.startsWith("countryroads:")) return false;
        String path = id.substring(13);
        if (on) return path.equals("tags/item/hidden.json") || path.equals("tags/items/hidden.json");
        return path.endsWith("surveyors_stake.json")
            && (path.startsWith("recipe/") || path.startsWith("recipes/") || path.startsWith("advancement/") || path.startsWith("advancements/"));
    }
}
