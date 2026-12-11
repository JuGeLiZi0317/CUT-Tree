package com.JuGeLiZizzz.cuttree;

import dev.ftb.mods.ftbultimine.api.blockbreaking.BlockBreakHandler;
import dev.ftb.mods.ftbultimine.api.shape.Shape;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * FTB Ultimine 官方 BlockBreakHandler 接入点：
 * - breakBlock：记录本次连锁伐木命中的原木坐标与初始斧头快照，始终返回 PASS 不干扰原版破坏流程；
 * - postBreak：在整批原木破坏完成后过滤出实际被破坏的原木，触发两阶段局部 BFS 清叶。
 */
public final class CutTreeBreakHandler implements BlockBreakHandler {
    private static final Map<UUID, CutSession> SESSIONS = new ConcurrentHashMap<>();

    @Override
    public Result breakBlock(Player player, BlockPos pos, BlockState state, Shape shape, BlockHitResult hitResult) {
        if (player.level().isClientSide || !CutTreeConfig.ENABLED.get()) {
            return Result.PASS;
        }

        ItemStack mainHand = player.getMainHandItem();
        if (!TreeBlockMatcher.isAxe(mainHand) || !TreeBlockMatcher.isLog(state)) {
            return Result.PASS;
        }

        // 首次命中时保存主手斧头快照，避免最后一根原木导致斧头碎裂后丢失附魔信息
        CutSession session = SESSIONS.computeIfAbsent(player.getUUID(), id -> new CutSession(mainHand.copy()));
        session.addLog(pos.immutable());

        return Result.PASS;
    }

    @Override
    public void postBreak(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        UUID playerId = serverPlayer.getUUID();
        CutSession session = SESSIONS.get(playerId);
        if (session == null) {
            return;
        }

        try {
            if (!CutTreeConfig.ENABLED.get()) {
                return;
            }

            ServerLevel level = serverPlayer.serverLevel();
            // 仅保留当前已不再是原木的坐标，兼容领地插件或耐久耗尽导致的破坏拦截
            List<BlockPos> brokenLogs = new ArrayList<>(session.logPositions.size());
            for (BlockPos logPos : session.logPositions) {
                if (level.isLoaded(logPos) && !TreeBlockMatcher.isLog(level.getBlockState(logPos))) {
                    brokenLogs.add(logPos);
                }
            }
            if (brokenLogs.isEmpty()) {
                return;
            }

            BlockPos originPos = brokenLogs.getFirst();
            List<BlockPos> candidateLeaves = LeafClusterFinder.findUnsupportedLeaves(level, brokenLogs);
            if (!candidateLeaves.isEmpty()) {
                LeafBreakExecutor.execute(level, serverPlayer, originPos, session.toolSnapshot, candidateLeaves);
            }
        } finally {
            SESSIONS.remove(playerId);
        }
    }

    public static void clearSessions() {
        SESSIONS.clear();
    }

    private static final class CutSession {
        final ItemStack toolSnapshot;
        final Set<BlockPos> logPositions = new LinkedHashSet<>();

        CutSession(ItemStack toolSnapshot) {
            this.toolSnapshot = toolSnapshot;
        }

        void addLog(BlockPos pos) {
            logPositions.add(pos);
        }
    }
}
