package com.JuGeLiZizzz.cuttree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

/**
 * 树叶清理执行器：
 * - 小规模树冠（<= syncBreakThreshold）：在 FTB Ultimine 的 postBreak 内同步清理，直接复用其 DropsAccumulator；
 * - 大规模树冠（> syncBreakThreshold）：分 Tick 队列平滑清理，合并掉落物后统一在 originPos 生成。
 */
public final class LeafBreakExecutor {
    private static final List<PendingLeafBreakTask> PENDING_TASKS = new ArrayList<>();

    private LeafBreakExecutor() {
    }

    public static void execute(
            ServerLevel level,
            ServerPlayer player,
            BlockPos originPos,
            ItemStack toolSnapshot,
            List<BlockPos> candidateLeaves
    ) {
        if (candidateLeaves.isEmpty()) {
            return;
        }

        int syncThreshold = CutTreeConfig.SYNC_BREAK_THRESHOLD.get();
        if (candidateLeaves.size() <= syncThreshold) {
            executeSync(level, player, toolSnapshot, candidateLeaves);
        } else {
            enqueueAsyncTask(level, player, originPos, toolSnapshot, candidateLeaves);
        }
    }

    private static void enqueueAsyncTask(
            ServerLevel level,
            ServerPlayer player,
            BlockPos originPos,
            ItemStack toolSnapshot,
            List<BlockPos> candidateLeaves
    ) {
        int maxPending = CutTreeConfig.MAX_PENDING_ASYNC_LEAVES.get();
        int currentPending = getTotalPendingLeaves();
        int available = maxPending - currentPending;

        if (available <= 0) {
            CutTreeMod.LOGGER.warn(
                    "CUT-Tree async leaf queue is full ({}/{} pending); skipping {} leaves for player {}",
                    currentPending,
                    maxPending,
                    candidateLeaves.size(),
                    player.getScoreboardName()
            );
            return;
        }

        List<BlockPos> leavesToQueue = candidateLeaves;
        if (candidateLeaves.size() > available) {
            CutTreeMod.LOGGER.warn(
                    "CUT-Tree async leaf queue near capacity ({}/{}); truncating task from {} to {} leaves for player {}",
                    currentPending,
                    maxPending,
                    candidateLeaves.size(),
                    available,
                    player.getScoreboardName()
            );
            leavesToQueue = candidateLeaves.subList(0, available);
        }

        PENDING_TASKS.add(new PendingLeafBreakTask(
                level,
                player.getUUID(),
                player.isCreative(),
                originPos.immutable(),
                toolSnapshot.copy(),
                leavesToQueue
        ));
    }

    private static int getTotalPendingLeaves() {
        int total = 0;
        for (PendingLeafBreakTask task : PENDING_TASKS) {
            total += task.remainingLeaves.size();
        }
        return total;
    }

    /**
     * 同步清理路径：在 FTB Ultimine 的 DropsAccumulator 生命周期内执行，抑制内部邻域更新风暴。
     */
    private static void executeSync(
            ServerLevel level,
            ServerPlayer player,
            ItemStack toolSnapshot,
            List<BlockPos> candidateLeaves
    ) {
        boolean shouldDrop = !player.isCreative() && level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS);
        ItemStack effectiveTool = CutTreeConfig.APPLY_TOOL_ENCHANTMENTS.get() ? toolSnapshot : ItemStack.EMPTY;
        Set<BlockPos> removedLeaves = new HashSet<>(candidateLeaves.size());

        for (BlockPos leafPos : candidateLeaves) {
            if (!level.isLoaded(leafPos)) {
                continue;
            }
            BlockState state = level.getBlockState(leafPos);
            if (!TreeBlockMatcher.isBreakableLeaf(state)) {
                continue;
            }

            if (shouldDrop) {
                Block.dropResources(state, level, leafPos, null, player, effectiveTool);
            }
            if (level.setBlock(leafPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)) {
                removedLeaves.add(leafPos);
            }
        }

        refreshBoundaryNeighbors(level, removedLeaves);
    }

    /**
     * 分 Tick 队列消费：每 Tick 最多破坏 asyncBreaksPerTick 个树叶，避免单 Tick MSPT 尖刺。
     */
    public static void onServerTickPost(ServerTickEvent.Post event) {
        if (PENDING_TASKS.isEmpty()) {
            return;
        }

        int budget = CutTreeConfig.ASYNC_BREAKS_PER_TICK.get();
        Iterator<PendingLeafBreakTask> iterator = PENDING_TASKS.iterator();

        while (iterator.hasNext() && budget > 0) {
            PendingLeafBreakTask task = iterator.next();
            ServerLevel level = task.level;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(task.playerId);
            boolean shouldDrop = !task.isCreative && level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS);
            ItemStack effectiveTool = CutTreeConfig.APPLY_TOOL_ENCHANTMENTS.get() ? task.toolSnapshot : ItemStack.EMPTY;

            while (budget > 0 && !task.remainingLeaves.isEmpty()) {
                BlockPos leafPos = task.remainingLeaves.poll();
                if (!level.isLoaded(leafPos)) {
                    continue;
                }
                BlockState state = level.getBlockState(leafPos);
                if (!TreeBlockMatcher.isBreakableLeaf(state)) {
                    continue;
                }

                if (shouldDrop) {
                    List<ItemStack> drops = Block.getDrops(state, level, leafPos, null, player, effectiveTool);
                    for (ItemStack drop : drops) {
                        mergeDrop(task.accumulatedDrops, drop);
                    }
                }
                if (level.setBlock(leafPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)) {
                    task.removedLeaves.add(leafPos);
                    budget--;
                }
            }

            if (task.remainingLeaves.isEmpty()) {
                spawnMergedDrops(level, task.originPos, task.accumulatedDrops);
                refreshBoundaryNeighbors(level, task.removedLeaves);
                iterator.remove();
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_TASKS.clear();
        CutTreeBreakHandler.clearSessions();
    }

    /**
     * 仅对本次已移除树叶的外围边界方块触发一次形状与邻域更新，刷新残留树叶的 DISTANCE 状态。
     */
    private static void refreshBoundaryNeighbors(ServerLevel level, Set<BlockPos> removedLeaves) {
        if (removedLeaves.isEmpty()) {
            return;
        }

        Set<BlockPos> visitedBoundary = new HashSet<>();
        BlockState airState = Blocks.AIR.defaultBlockState();

        for (BlockPos removedPos : removedLeaves) {
            for (Direction dir : Direction.values()) {
                BlockPos neighborPos = removedPos.relative(dir);
                if (removedLeaves.contains(neighborPos) || !visitedBoundary.add(neighborPos)) {
                    continue;
                }
                if (!level.isLoaded(neighborPos)) {
                    continue;
                }

                BlockState neighborState = level.getBlockState(neighborPos);
                if (neighborState.isAir()) {
                    continue;
                }

                BlockState updatedState = neighborState.updateShape(
                        dir.getOpposite(),
                        airState,
                        level,
                        neighborPos,
                        removedPos
                );
                Block.updateOrDestroy(neighborState, updatedState, level, neighborPos, Block.UPDATE_CLIENTS);
                level.neighborChanged(updatedState, neighborPos, Blocks.AIR, removedPos, false);
            }
        }
    }

    /**
     * 将同类掉落物按最大堆叠数合并，减少独立 ItemEntity 数量。
     */
    private static void mergeDrop(List<ItemStack> accumulated, ItemStack incoming) {
        if (incoming.isEmpty()) {
            return;
        }
        ItemStack remaining = incoming.copy();
        for (ItemStack existing : accumulated) {
            if (ItemStack.isSameItemSameComponents(existing, remaining)) {
                int space = existing.getMaxStackSize() - existing.getCount();
                if (space > 0) {
                    int transfer = Math.min(space, remaining.getCount());
                    existing.grow(transfer);
                    remaining.shrink(transfer);
                    if (remaining.isEmpty()) {
                        return;
                    }
                }
            }
        }
        if (!remaining.isEmpty()) {
            accumulated.add(remaining);
        }
    }

    private static void spawnMergedDrops(ServerLevel level, BlockPos originPos, List<ItemStack> drops) {
        if (drops.isEmpty()) {
            return;
        }
        double x = originPos.getX() + 0.5;
        double y = originPos.getY() + 0.5;
        double z = originPos.getZ() + 0.5;

        for (ItemStack stack : drops) {
            if (stack.isEmpty()) {
                continue;
            }
            ItemEntity entity = new ItemEntity(level, x, y, z, stack);
            entity.setDefaultPickUpDelay();
            level.addFreshEntity(entity);
        }
        drops.clear();
    }

    private static final class PendingLeafBreakTask {
        final ServerLevel level;
        final UUID playerId;
        final boolean isCreative;
        final BlockPos originPos;
        final ItemStack toolSnapshot;
        final Queue<BlockPos> remainingLeaves;
        final Set<BlockPos> removedLeaves;
        final List<ItemStack> accumulatedDrops;

        PendingLeafBreakTask(
                ServerLevel level,
                UUID playerId,
                boolean isCreative,
                BlockPos originPos,
                ItemStack toolSnapshot,
                List<BlockPos> leaves
        ) {
            this.level = level;
            this.playerId = playerId;
            this.isCreative = isCreative;
            this.originPos = originPos;
            this.toolSnapshot = toolSnapshot;
            this.remainingLeaves = new ArrayDeque<>(leaves);
            this.removedLeaves = new HashSet<>(leaves.size());
            this.accumulatedDrops = new ArrayList<>();
        }
    }
}
