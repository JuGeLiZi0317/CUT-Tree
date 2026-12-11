package com.JuGeLiZizzz.cuttree;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 标签驱动的斧头、原木与树叶匹配器，并负责人工树叶（PERSISTENT）安全过滤。
 */
public final class TreeBlockMatcher {
    private static final TagKey<Item> COMMON_AXES =
            ItemTags.create(ResourceLocation.fromNamespaceAndPath("c", "tools/axes"));
    private static final TagKey<Block> COMMON_LOGS =
            BlockTags.create(ResourceLocation.fromNamespaceAndPath("c", "logs"));
    private static final TagKey<Block> COMMON_LEAVES =
            BlockTags.create(ResourceLocation.fromNamespaceAndPath("c", "leaves"));

    private TreeBlockMatcher() {
    }

    /**
     * 判断手持物品是否为斧头（原生标签、通用标签、配置扩展标签或配置扩展物品 ID）。
     */
    public static boolean isAxe(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (stack.is(ItemTags.AXES) || stack.is(COMMON_AXES)) {
            return true;
        }
        for (TagKey<Item> extraTag : CutTreeConfig.getExtraAxeTags()) {
            if (stack.is(extraTag)) {
                return true;
            }
        }
        if (!CutTreeConfig.getExtraAxeItems().isEmpty()) {
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            return CutTreeConfig.getExtraAxeItems().contains(itemId);
        }
        return false;
    }

    /**
     * 判断方块是否被黑名单排除。
     */
    public static boolean isBlacklisted(BlockState state) {
        if (CutTreeConfig.getBlacklistedBlocks().isEmpty()) {
            return false;
        }
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return CutTreeConfig.getBlacklistedBlocks().contains(blockId);
    }

    /**
     * 判断方块是否为原木（未命中黑名单，且命中原木标签或配置白名单）。
     */
    public static boolean isLog(BlockState state) {
        if (state.isAir() || isBlacklisted(state)) {
            return false;
        }
        if (state.is(BlockTags.LOGS) || state.is(COMMON_LOGS)) {
            return true;
        }
        for (TagKey<Block> extraTag : CutTreeConfig.getExtraLogTags()) {
            if (state.is(extraTag)) {
                return true;
            }
        }
        if (!CutTreeConfig.getExtraLogBlocks().isEmpty()) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            return CutTreeConfig.getExtraLogBlocks().contains(blockId);
        }
        return false;
    }

    /**
     * 判断方块是否为允许自动清理的树叶（包含人工放置树叶 PERSISTENT 安全校验）。
     */
    public static boolean isBreakableLeaf(BlockState state) {
        if (state.isAir() || isBlacklisted(state)) {
            return false;
        }
        if (!matchesLeafDefinition(state)) {
            return false;
        }
        // 安全校验 hasProperty，兼容未定义 PERSISTENT 属性的模组树叶或菌光体/下界疣块
        if (state.hasProperty(LeavesBlock.PERSISTENT) && state.getValue(LeavesBlock.PERSISTENT)) {
            return CutTreeConfig.ALLOW_PERSISTENT_LEAVES.get();
        }
        return true;
    }

    private static boolean matchesLeafDefinition(BlockState state) {
        if (state.is(BlockTags.LEAVES) || state.is(COMMON_LEAVES)) {
            return true;
        }
        if (CutTreeConfig.MATCH_LEAVES_BLOCK_CLASS.get() && state.getBlock() instanceof LeavesBlock) {
            return true;
        }
        for (TagKey<Block> extraTag : CutTreeConfig.getExtraLeafTags()) {
            if (state.is(extraTag)) {
                return true;
            }
        }
        if (!CutTreeConfig.getExtraLeafBlocks().isEmpty()) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            return CutTreeConfig.getExtraLeafBlocks().contains(blockId);
        }
        return false;
    }
}
