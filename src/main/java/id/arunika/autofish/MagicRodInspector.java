package id.arunika.autofish;

import id.arunika.autofish.BaitLogic.MagicRodBait;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads Magic Fishing Rod PDC & lore components from Minecraft 26.2 {@link ItemStack}s
 * and delegates classification to {@link BaitLogic}.
 */
public final class MagicRodInspector {
    private MagicRodInspector() {
    }

    public static MagicRodBait inspectMagicRod(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.FISHING_ROD)) {
            return null;
        }

        CompoundTag pdc = publicBukkitValues(stack);
        String sfId = getStringSuffix(pdc, "slimefun:slimefun_item", ":slimefun_item");
        Integer pdcCount = getIntSuffix(pdc, "magicfishing:bait-count", ":bait-count");
        Integer legacyBait = getIntSuffix(pdc, "magicfishing:bait", ":bait");
        List<String> loreLines = extractLoreLines(stack);

        return BaitLogic.inspectMagicRodData(sfId, pdcCount, legacyBait, loreLines);
    }

    public static boolean isFishPellet(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.DYE.brown())) {
            return false;
        }

        CompoundTag pdc = publicBukkitValues(stack);
        String sfId = getStringSuffix(pdc, "slimefun:slimefun_item", ":slimefun_item");
        String customName = stack.has(DataComponents.CUSTOM_NAME)
                ? stack.getHoverName().getString()
                : null;
        List<String> loreLines = extractLoreLines(stack);

        return BaitLogic.isFishPelletData(sfId, customName, loreLines);
    }

    /** [pilah] ID Slimefun persis dari data item, atau null. Nama dan lore tidak dipakai karena bisa ditiru. */
    public static String slimefunId(ItemStack stack) {
        CompoundTag pdc = publicBukkitValues(stack);
        return pdc == null ? null : pdc.getString("slimefun:slimefun_item").orElse(null);
    }

    /** [pilah] Golongan item untuk auto storage. Ikan hanya dikenali dari ID yang ada di katalog. */
    public static StoragePlanner.Kind storageKind(ItemStack stack) {
        if (stack.isEmpty()) {
            return StoragePlanner.Kind.EMPTY;
        }
        String id = slimefunId(stack);
        if (inspectMagicRod(stack) != null || "MF_BAIT_BAG".equals(id)) {
            return StoragePlanner.Kind.KEEP;
        }
        if (isFishPellet(stack)) {
            return StoragePlanner.Kind.PELLET;
        }
        return FishCatalog.lockOf(id) != null ? StoragePlanner.Kind.FISH : StoragePlanner.Kind.OTHER;
    }

    private static CompoundTag publicBukkitValues(ItemStack stack) {
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData == null || customData.isEmpty()) {
            return null;
        }
        CompoundTag root = customData.copyTag();
        return root.getCompound("PublicBukkitValues").orElse(null);
    }

    private static String getStringSuffix(CompoundTag tag, String exactKey, String suffix) {
        if (tag == null) {
            return null;
        }
        var exact = tag.getString(exactKey);
        if (exact.isPresent()) {
            return exact.get();
        }
        for (String key : tag.keySet()) {
            if (key.endsWith(suffix)) {
                var val = tag.getString(key);
                if (val.isPresent()) {
                    return val.get();
                }
            }
        }
        return null;
    }

    private static Integer getIntSuffix(CompoundTag tag, String exactKey, String suffix) {
        if (tag == null) {
            return null;
        }
        Tag exact = tag.get(exactKey);
        if (exact instanceof NumericTag num) {
            return num.intValue();
        }
        for (String key : tag.keySet()) {
            if (key.endsWith(suffix)) {
                Tag val = tag.get(key);
                if (val instanceof NumericTag num) {
                    return num.intValue();
                }
            }
        }
        return null;
    }

    private static List<String> extractLoreLines(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(lore.lines().size());
        for (Component line : lore.lines()) {
            out.add(line.getString());
        }
        return out;
    }
}
