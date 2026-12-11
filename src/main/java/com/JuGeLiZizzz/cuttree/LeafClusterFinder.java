package com.JuGeLiZizzz.cuttree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * 两阶段局部 BFS + Voronoi 距离归属树叶簇识别器：
 * 1. 阶段一：以被砍原木为多源起点，在切比雪夫空间半径（<= leafSearchRadius）与连通路径安全上限
 *    （<= leafSearchRadius * 3）内收集连通树叶，记录每个树叶到被砍原木的最短路径距离 distToBroken；
 *    - 普通 LeavesBlock 保持严格 6 邻接（符合原版衰减规则）；
 *    - 非 LeavesBlock 扩展树叶（如诡异疣块、菌光体）启用 26 邻接，彻底解决中空菌盖与外角对角垂挂残留问题。
 * 2. 阶段二：扫描候选树叶外围仍存活的原木 aliveLogs，在候选集内部反向 BFS 计算 distToAlive，
 *    仅当 distToAlive <= distToBroken（离存活树木更近或等距）时才予以保护，避免连片森林中被相邻树过度保护。
 */
public final class LeafClusterFinder {
    private static final int[][] DIAGONAL_OFFSETS = buildDiagonalOffsets();

    private record SearchNode(BlockPos pos, int depth, boolean allowDiagonal) {
    }

    private record ReverseNode(BlockPos pos, int depth) {
    }

    private record BoundingBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        boolean contains(BlockPos pos) {
            return pos.getX() >= minX && pos.getX() <= maxX
                    && pos.getY() >= minY && pos.getY() <= maxY
                    && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }
    }

    private LeafClusterFinder() {
    }

    public static List<BlockPos> findUnsupportedLeaves(ServerLevel level, Collection<BlockPos> brokenLogs) {
        if (brokenLogs.isEmpty()) {
            return List.of();
        }

        int searchRadius = CutTreeConfig.LEAF_SEARCH_RADIUS.get();
        int maxPathDepth = searchRadius * 3;
        int maxLeaves = CutTreeConfig.MAX_LEAVES_PER_CUT.get();

        List<BlockPos> brokenLogList = new ArrayList<>(brokenLogs);
        Set<BlockPos> brokenLogSet = new HashSet<>(brokenLogList);
        BoundingBox expandedBounds = computeExpandedBounds(brokenLogList, searchRadius);

        // 阶段一：记录 candidateLeaves -> distToBroken（保持 BFS 由内向外的顺序）
        Map<BlockPos, Integer> distToBroken = new LinkedHashMap<>();
        Set<BlockPos> nonVanillaLeaves = new HashSet<>();
        collectCandidateLeaves(
                level,
                brokenLogList,
                brokenLogSet,
                expandedBounds,
                searchRadius,
                maxPathDepth,
                maxLeaves,
                distToBroken,
                nonVanillaLeaves
        );
        if (distToBroken.isEmpty()) {
            return List.of();
        }

        // 阶段二：查找外围存活原木并按 Voronoi 距离归属（distToAlive <= distToBroken）剔除受相邻树支撑的树叶
        Set<BlockPos> aliveLogs = findAdjacentAliveLogs(level, distToBroken.keySet(), nonVanillaLeaves, brokenLogSet);
        if (!aliveLogs.isEmpty()) {
            pruneSupportedLeaves(distToBroken, nonVanillaLeaves, aliveLogs, maxPathDepth);
        }

        return new ArrayList<>(distToBroken.keySet());
    }

    /**
     * 阶段一：从全部被砍原木出发执行局部 BFS，使用空间切比雪夫距离约束边界，避免中空菌盖因绕路被截断。
     */
    private static void collectCandidateLeaves(
            ServerLevel level,
            List<BlockPos> brokenLogList,
            Set<BlockPos> brokenLogSet,
            BoundingBox expandedBounds,
            int searchRadius,
            int maxPathDepth,
            int maxLeaves,
            Map<BlockPos, Integer> distToBroken,
            Set<BlockPos> nonVanillaLeaves
    ) {
        Set<BlockPos> visited = new HashSet<>(brokenLogSet);
        Queue<SearchNode> queue = new ArrayDeque<>();

        for (BlockPos logPos : brokenLogList) {
            // 原木起点允许向非 LeavesBlock（如诡异疣块）进行对角探测，但对普通 LeavesBlock 仍仅限 6 邻接
            queue.add(new SearchNode(logPos, 0, true));
        }

        while (!queue.isEmpty() && distToBroken.size() < maxLeaves) {
            SearchNode current = queue.poll();
            if (current.depth() >= maxPathDepth) {
                continue;
            }

            int nextDepth = current.depth() + 1;

            // 1. 6 邻接探测（所有合法树叶）
            for (Direction dir : Direction.values()) {
                BlockPos neighbor = current.pos().relative(dir);
                if (!tryAcceptLeaf(
                        level,
                        neighbor,
                        false,
                        brokenLogList,
                        expandedBounds,
                        searchRadius,
                        nextDepth,
                        maxPathDepth,
                        visited,
                        distToBroken,
                        nonVanillaLeaves,
                        queue
                )) {
                    continue;
                }
                if (distToBroken.size() >= maxLeaves) {
                    return;
                }
            }

            // 2. 20 对角邻接探测（仅面向非 LeavesBlock 的扩展树叶，如诡异疣块与菌光体）
            if (current.allowDiagonal()) {
                for (int[] offset : DIAGONAL_OFFSETS) {
                    BlockPos neighbor = current.pos().offset(offset[0], offset[1], offset[2]);
                    if (!tryAcceptLeaf(
                            level,
                            neighbor,
                            true,
                            brokenLogList,
                            expandedBounds,
                            searchRadius,
                            nextDepth,
                            maxPathDepth,
                            visited,
                            distToBroken,
                            nonVanillaLeaves,
                            queue
                    )) {
                        continue;
                    }
                    if (distToBroken.size() >= maxLeaves) {
                        return;
                    }
                }
            }
        }
    }

    private static boolean tryAcceptLeaf(
            ServerLevel level,
            BlockPos neighbor,
            boolean diagonalStep,
            List<BlockPos> brokenLogList,
            BoundingBox expandedBounds,
            int searchRadius,
            int nextDepth,
            int maxPathDepth,
            Set<BlockPos> visited,
            Map<BlockPos, Integer> distToBroken,
            Set<BlockPos> nonVanillaLeaves,
            Queue<SearchNode> queue
    ) {
        if (!expandedBounds.contains(neighbor) || visited.contains(neighbor) || !level.isLoaded(neighbor)) {
            return false;
        }
        if (!isWithinChebyshevRadius(neighbor, brokenLogList, searchRadius)) {
            return false;
        }

        BlockState neighborState = level.getBlockState(neighbor);
        if (!TreeBlockMatcher.isBreakableLeaf(neighborState)) {
            return false;
        }

        boolean isNonVanilla = !(neighborState.getBlock() instanceof LeavesBlock);
        // 普通原版/模组 LeavesBlock 严格保持 6 邻接，不走对角步
        if (diagonalStep && !isNonVanilla) {
            return false;
        }

        visited.add(neighbor);
        distToBroken.put(neighbor, nextDepth);
        if (isNonVanilla) {
            nonVanillaLeaves.add(neighbor);
        }
        if (nextDepth < maxPathDepth) {
            queue.add(new SearchNode(neighbor, nextDepth, isNonVanilla));
        }
        return true;
    }

    /**
     * 扫描候选树叶的外围邻接方块，收集所有未被破坏且仍属于原木的方块作为反向扩散起点。
     */
    private static Set<BlockPos> findAdjacentAliveLogs(
            ServerLevel level,
            Set<BlockPos> candidateLeaves,
            Set<BlockPos> nonVanillaLeaves,
            Set<BlockPos> brokenLogSet
    ) {
        Set<BlockPos> aliveLogs = new HashSet<>();
        Set<BlockPos> checkedOutside = new HashSet<>();

        for (BlockPos leafPos : candidateLeaves) {
            for (Direction dir : Direction.values()) {
                checkAliveLogNeighbor(level, leafPos.relative(dir), candidateLeaves, brokenLogSet, checkedOutside, aliveLogs);
            }
            if (nonVanillaLeaves.contains(leafPos)) {
                for (int[] offset : DIAGONAL_OFFSETS) {
                    checkAliveLogNeighbor(
                            level,
                            leafPos.offset(offset[0], offset[1], offset[2]),
                            candidateLeaves,
                            brokenLogSet,
                            checkedOutside,
                            aliveLogs
                    );
                }
            }
        }

        return aliveLogs;
    }

    private static void checkAliveLogNeighbor(
            ServerLevel level,
            BlockPos neighbor,
            Set<BlockPos> candidateLeaves,
            Set<BlockPos> brokenLogSet,
            Set<BlockPos> checkedOutside,
            Set<BlockPos> aliveLogs
    ) {
        if (candidateLeaves.contains(neighbor) || brokenLogSet.contains(neighbor)) {
            return;
        }
        if (!checkedOutside.add(neighbor) || !level.isLoaded(neighbor)) {
            return;
        }
        if (TreeBlockMatcher.isLog(level.getBlockState(neighbor))) {
            aliveLogs.add(neighbor);
        }
    }

    /**
     * 阶段二（Voronoi 归属裁剪）：从周围存活原木出发在 candidateLeaves 内部反向 BFS，
     * 仅保护 distToAlive <= distToBroken 的树叶（离存活树木更近或等距），离刚砍倒树木更近的树叶立即清理。
     */
    private static void pruneSupportedLeaves(
            Map<BlockPos, Integer> distToBroken,
            Set<BlockPos> nonVanillaLeaves,
            Set<BlockPos> aliveLogs,
            int maxPathDepth
    ) {
        Map<BlockPos, Integer> distToAlive = new HashMap<>();
        Queue<ReverseNode> queue = new ArrayDeque<>();

        for (BlockPos aliveLogPos : aliveLogs) {
            queue.add(new ReverseNode(aliveLogPos, 0));
        }

        while (!queue.isEmpty()) {
            ReverseNode current = queue.poll();
            if (current.depth() >= maxPathDepth) {
                continue;
            }

            int nextDepth = current.depth() + 1;
            boolean allowDiagonal = current.depth() == 0 || nonVanillaLeaves.contains(current.pos());

            for (Direction dir : Direction.values()) {
                BlockPos neighbor = current.pos().relative(dir);
                if (distToBroken.containsKey(neighbor) && distToAlive.putIfAbsent(neighbor, nextDepth) == null) {
                    if (nextDepth < maxPathDepth) {
                        queue.add(new ReverseNode(neighbor, nextDepth));
                    }
                }
            }

            if (allowDiagonal) {
                for (int[] offset : DIAGONAL_OFFSETS) {
                    BlockPos neighbor = current.pos().offset(offset[0], offset[1], offset[2]);
                    if (nonVanillaLeaves.contains(neighbor) && distToAlive.putIfAbsent(neighbor, nextDepth) == null) {
                        if (nextDepth < maxPathDepth) {
                            queue.add(new ReverseNode(neighbor, nextDepth));
                        }
                    }
                }
            }
        }

        distToBroken.entrySet().removeIf(entry -> {
            Integer aliveDist = distToAlive.get(entry.getKey());
            return aliveDist != null && aliveDist <= entry.getValue();
        });
    }

    private static BoundingBox computeExpandedBounds(List<BlockPos> logs, int radius) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;

        for (BlockPos pos : logs) {
            minX = Math.min(minX, pos.getX());
            minY = Math.min(minY, pos.getY());
            minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX());
            maxY = Math.max(maxY, pos.getY());
            maxZ = Math.max(maxZ, pos.getZ());
        }

        return new BoundingBox(minX - radius, minY - radius, minZ - radius, maxX + radius, maxY + radius, maxZ + radius);
    }

    private static boolean isWithinChebyshevRadius(BlockPos target, List<BlockPos> logs, int radius) {
        int tx = target.getX();
        int ty = target.getY();
        int tz = target.getZ();

        for (BlockPos logPos : logs) {
            int dx = Math.abs(tx - logPos.getX());
            if (dx > radius) {
                continue;
            }
            int dy = Math.abs(ty - logPos.getY());
            if (dy > radius) {
                continue;
            }
            int dz = Math.abs(tz - logPos.getZ());
            if (dz <= radius) {
                return true;
            }
        }
        return false;
    }

    private static int[][] buildDiagonalOffsets() {
        List<int[]> offsets = new ArrayList<>(20);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (manhattan >= 2) {
                        offsets.add(new int[]{dx, dy, dz});
                    }
                }
            }
        }
        return offsets.toArray(new int[0][]);
    }
}
