package com.JuGeLiZizzz.cuttree;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * CUT-Tree 通用配置（cut_tree-common.toml）与运行时缓存。
 */
public final class CutTreeConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue ENABLED = BUILDER
            .comment("Enable automatic leaf clearing when using FTB Ultimine to chop logs with an axe.")
            .define("enabled", true);

    public static final ModConfigSpec.IntValue LEAF_SEARCH_RADIUS = BUILDER
            .comment("Maximum BFS step radius from broken logs to search for connected leaves.")
            .defineInRange("leafSearchRadius", 6, 1, 16);

    public static final ModConfigSpec.IntValue MAX_LEAVES_PER_CUT = BUILDER
            .comment("Maximum number of leaves collected and cleared per Ultimine tree cut.")
            .defineInRange("maxLeavesPerCut", 1024, 1, 4096);

    public static final ModConfigSpec.IntValue SYNC_BREAK_THRESHOLD = BUILDER
            .comment("If candidate leaves <= this threshold, clear synchronously inside postBreak; otherwise use tick-sliced queue.")
            .defineInRange("syncBreakThreshold", 128, 1, 4096);

    public static final ModConfigSpec.IntValue ASYNC_BREAKS_PER_TICK = BUILDER
            .comment("Maximum leaves broken per server tick when using the tick-sliced queue.")
            .defineInRange("asyncBreaksPerTick", 64, 1, 512);

    public static final ModConfigSpec.IntValue MAX_PENDING_ASYNC_LEAVES = BUILDER
            .comment("Maximum total leaves allowed in the async tick-sliced queue across all active tasks to prevent memory/tick overload.")
            .defineInRange("maxPendingAsyncLeaves", 4096, 256, 65536);

    public static final ModConfigSpec.BooleanValue ALLOW_PERSISTENT_LEAVES = BUILDER
            .comment("Whether player-placed leaves (LeavesBlock.PERSISTENT == true) can be cleared.")
            .define("allowPersistentLeaves", false);

    public static final ModConfigSpec.BooleanValue APPLY_TOOL_ENCHANTMENTS = BUILDER
            .comment("Whether to apply main-hand axe enchantments (e.g. Fortune / Silk Touch) to leaf drops without consuming durability.")
            .define("applyToolEnchantments", true);

    public static final ModConfigSpec.BooleanValue MATCH_LEAVES_BLOCK_CLASS = BUILDER
            .comment("Treat any block extending LeavesBlock as leaves even if missing the leaves tag.")
            .define("matchLeavesBlockClass", true);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_AXE_TAGS = BUILDER
            .comment("Extra item tags recognized as axes (e.g. 'modid:custom_axes').")
            .defineListAllowEmpty("extraAxeTags", List.of(), () -> "", CutTreeConfig::isValidEntry);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_AXE_ITEMS = BUILDER
            .comment("Extra item IDs recognized as axes (e.g. 'modid:lumber_axe').")
            .defineListAllowEmpty("extraAxeItems", List.of(), () -> "", CutTreeConfig::isValidEntry);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_LOG_TAGS = BUILDER
            .comment("Extra block tags recognized as logs.")
            .defineListAllowEmpty("extraLogTags", List.of(), () -> "", CutTreeConfig::isValidEntry);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_LOG_BLOCKS = BUILDER
            .comment("Extra block IDs recognized as logs.")
            .defineListAllowEmpty("extraLogBlocks", List.of(), () -> "", CutTreeConfig::isValidEntry);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_LEAF_TAGS = BUILDER
            .comment("Extra block tags recognized as leaves.")
            .defineListAllowEmpty("extraLeafTags", List.of(), () -> "", CutTreeConfig::isValidEntry);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_LEAF_BLOCKS = BUILDER
            .comment("Extra block IDs recognized as leaves (default includes nether wart blocks and shroomlight).")
            .defineListAllowEmpty(
                    "extraLeafBlocks",
                    List.of("minecraft:nether_wart_block", "minecraft:warped_wart_block", "minecraft:shroomlight"),
                    () -> "",
                    CutTreeConfig::isValidEntry
            );

    public static final ModConfigSpec.ConfigValue<List<? extends String>> BLACKLISTED_BLOCKS = BUILDER
            .comment("Block IDs that will never be treated as logs or leaves.")
            .defineListAllowEmpty("blacklistedBlocks", List.of(), () -> "", CutTreeConfig::isValidEntry);

    public static final ModConfigSpec SPEC = BUILDER.build();

    // 运行时解析后的不可变缓存，避免高频 BFS / 破坏判定时重复解析字符串
    private static volatile Set<TagKey<Item>> cachedExtraAxeTags = Set.of();
    private static volatile Set<ResourceLocation> cachedExtraAxeItems = Set.of();
    private static volatile Set<TagKey<Block>> cachedExtraLogTags = Set.of();
    private static volatile Set<ResourceLocation> cachedExtraLogBlocks = Set.of();
    private static volatile Set<TagKey<Block>> cachedExtraLeafTags = Set.of();
    private static volatile Set<ResourceLocation> cachedExtraLeafBlocks = Set.of();
    private static volatile Set<ResourceLocation> cachedBlacklistedBlocks = Set.of();

    private CutTreeConfig() {
    }

    public static void onConfigLoad(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == SPEC) {
            refreshCache();
        }
    }

    public static void onConfigReload(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == SPEC) {
            refreshCache();
        }
    }

    /**
     * 重新解析所有配置列表中的 ResourceLocation 与 TagKey 并刷新缓存。
     */
    public static void refreshCache() {
        cachedExtraAxeTags = parseItemTags(EXTRA_AXE_TAGS.get());
        cachedExtraAxeItems = parseResourceLocations(EXTRA_AXE_ITEMS.get());
        cachedExtraLogTags = parseBlockTags(EXTRA_LOG_TAGS.get());
        cachedExtraLogBlocks = parseResourceLocations(EXTRA_LOG_BLOCKS.get());
        cachedExtraLeafTags = parseBlockTags(EXTRA_LEAF_TAGS.get());
        cachedExtraLeafBlocks = parseResourceLocations(EXTRA_LEAF_BLOCKS.get());
        cachedBlacklistedBlocks = parseResourceLocations(BLACKLISTED_BLOCKS.get());
    }

    public static Set<TagKey<Item>> getExtraAxeTags() {
        return cachedExtraAxeTags;
    }

    public static Set<ResourceLocation> getExtraAxeItems() {
        return cachedExtraAxeItems;
    }

    public static Set<TagKey<Block>> getExtraLogTags() {
        return cachedExtraLogTags;
    }

    public static Set<ResourceLocation> getExtraLogBlocks() {
        return cachedExtraLogBlocks;
    }

    public static Set<TagKey<Block>> getExtraLeafTags() {
        return cachedExtraLeafTags;
    }

    public static Set<ResourceLocation> getExtraLeafBlocks() {
        return cachedExtraLeafBlocks;
    }

    public static Set<ResourceLocation> getBlacklistedBlocks() {
        return cachedBlacklistedBlocks;
    }

    private static boolean isValidEntry(Object obj) {
        if (!(obj instanceof String raw)) {
            return false;
        }
        String trimmed = stripTagPrefix(raw);
        return !trimmed.isEmpty() && ResourceLocation.tryParse(trimmed) != null;
    }

    private static String stripTagPrefix(String raw) {
        String trimmed = raw.trim();
        return trimmed.startsWith("#") ? trimmed.substring(1).trim() : trimmed;
    }

    private static Set<ResourceLocation> parseResourceLocations(List<? extends String> rawList) {
        if (rawList.isEmpty()) {
            return Set.of();
        }
        Set<ResourceLocation> result = new HashSet<>();
        for (String raw : rawList) {
            if (raw == null) {
                continue;
            }
            ResourceLocation id = ResourceLocation.tryParse(raw.trim());
            if (id != null) {
                result.add(id);
            } else {
                CutTreeMod.LOGGER.warn("Ignoring invalid ResourceLocation in CUT-Tree config: '{}'", raw);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    private static Set<TagKey<Item>> parseItemTags(List<? extends String> rawList) {
        if (rawList.isEmpty()) {
            return Set.of();
        }
        Set<TagKey<Item>> result = new HashSet<>();
        for (String raw : rawList) {
            if (raw == null) {
                continue;
            }
            ResourceLocation id = ResourceLocation.tryParse(stripTagPrefix(raw));
            if (id != null) {
                result.add(ItemTags.create(id));
            } else {
                CutTreeMod.LOGGER.warn("Ignoring invalid item tag in CUT-Tree config: '{}'", raw);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    private static Set<TagKey<Block>> parseBlockTags(List<? extends String> rawList) {
        if (rawList.isEmpty()) {
            return Set.of();
        }
        Set<TagKey<Block>> result = new HashSet<>();
        for (String raw : rawList) {
            if (raw == null) {
                continue;
            }
            ResourceLocation id = ResourceLocation.tryParse(stripTagPrefix(raw));
            if (id != null) {
                result.add(BlockTags.create(id));
            } else {
                CutTreeMod.LOGGER.warn("Ignoring invalid block tag in CUT-Tree config: '{}'", raw);
            }
        }
        return Collections.unmodifiableSet(result);
    }
}
