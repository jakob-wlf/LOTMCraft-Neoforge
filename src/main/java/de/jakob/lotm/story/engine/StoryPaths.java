package de.jakob.lotm.story.engine;

import de.jakob.lotm.LOTMCraft;
import de.jakob.lotm.story.data.StoryDefinition;
import de.jakob.lotm.story.data.StoryPathSpec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockIgnoreProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class StoryPaths {

    private static final TicketType<ChunkPos> TICKET = TicketType.create("lotmcraft_story_path", Comparator.comparingLong(ChunkPos::toLong));
    private static final int SEGMENT = 24;
    private static final int LOOKAHEAD = 4;
    private static final long BUDGET_NANOS = 6_000_000L;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static @Nullable PathJob job;
    private static final Set<String> failed = new HashSet<>();

    private StoryPaths() {}

    public static void tick(MinecraftServer server, StoryDefinition story) {
        StorySavedData data = StorySavedData.get(server);
        if (job != null) {
            if (job.story != story) {
                job.release();
                job = null;
                return;
            }
            try {
                if (job.tick(data)) job = null;
            } catch (Exception e) {
                LOTMCraft.LOGGER.error("[Story] Path '{}' failed", job.spec.id, e);
                failed.add(job.spec.id);
                job.release();
                job = null;
            }
            return;
        }
        if (server.getTickCount() % 20 != 0) return;
        String storyId = story.id().toString();
        // "prepare" paths first.
        List<StoryPathSpec> order = new ArrayList<>(story.paths().values());
        order.sort(Comparator.comparingInt((StoryPathSpec sp) -> StoryPreparation.isPrepPath(story, sp.id) ? 0 : 1));
        for (StoryPathSpec spec : order) {
            if (data.isPathDone(storyId, spec.id) || failed.contains(spec.id)) continue;
            StoryPathSpec.Style style = story.pathStyle(spec);
            if (style != null && (!StoryLocations.isPlanned(server, story, base(spec.from)) || !StoryLocations.isPlanned(server, story, base(spec.to)))) continue;
            GlobalPos from = StoryLocations.peek(server, story, spec.from);
            GlobalPos to = StoryLocations.peek(server, story, spec.to);
            if (style == null || from == null || to == null || !from.dimension().equals(to.dimension())) {
                if (style == null) failed.add(spec.id);
                continue;
            }
            ServerLevel level = server.getLevel(from.dimension());
            if (level == null) continue;
            job = new PathJob(server, story, spec, style, level, from.pos(), to.pos());
            LOTMCraft.LOGGER.info("[Story] Building path '{}' ({} steps)", spec.id, job.route.size());
            return;
        }
    }

    public static boolean hasReadyPath(MinecraftServer server, StoryDefinition story, int priority) {
        StorySavedData data = StorySavedData.get(server);
        String storyId = story.id().toString();
        for (StoryPathSpec spec : story.paths().values()) {
            int effective = StoryPreparation.isPrepPath(story, spec.id) ? Integer.MAX_VALUE : spec.priority;
            if (effective < priority || data.isPathDone(storyId, spec.id) || failed.contains(spec.id)) continue;
            if (story.pathStyle(spec) == null) continue;
            if (!StoryLocations.isPlanned(server, story, base(spec.from)) || !StoryLocations.isPlanned(server, story, base(spec.to))) continue;
            GlobalPos a = StoryLocations.peek(server, story, spec.from), b = StoryLocations.peek(server, story, spec.to);
            if (a != null && b != null && a.dimension().equals(b.dimension())) return true;
        }
        return false;
    }

    public static boolean hasFailed(String id) {
        return failed.contains(id);
    }

    public static boolean isWorkingOn(String id) {
        return job != null && job.spec.id.equals(id);
    }

    /** 0..1 for the walkway being built right now (0 for anything else). */
    public static double progressOf(String id) {
        if (job == null || !job.spec.id.equals(id)) return 0;
        if (job.route.isEmpty()) return 1;
        int ready = 0;
        for (ChunkPos cp : job.tickets) if (job.level.getChunkSource().getChunkNow(cp.x, cp.z) != null) ready++;
        double loaded = job.tickets.isEmpty() ? 0 : ready / (double) job.tickets.size();
        return 0.4 * loaded + 0.6 * job.next / (double) job.route.size();
    }

    private static String base(String location) {
        int dot = location.indexOf('.');
        return dot < 0 ? location : location.substring(0, dot);
    }

    static boolean isNatural(BlockState s, Set<Block> roadBlocks) {
        if (s.isAir() || !s.getFluidState().isEmpty() || s.canBeReplaced()) return true;
        if (roadBlocks.contains(s.getBlock())) return true;
        return s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(BlockTags.FLOWERS) || s.is(BlockTags.SAPLINGS)
                || s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.TERRACOTTA)
                || s.is(BlockTags.SNOW) || s.is(BlockTags.ICE) || s.is(net.neoforged.neoforge.common.Tags.Blocks.ORES)
                || s.is(Blocks.GRAVEL) || s.is(Blocks.CLAY) || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE) || s.is(Blocks.CALCITE)
                || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.POINTED_DRIPSTONE) || s.is(Blocks.CACTUS) || s.is(Blocks.SUGAR_CANE)
                || s.is(Blocks.BAMBOO) || s.is(Blocks.PUMPKIN) || s.is(Blocks.MELON) || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.MOSS_BLOCK)
                || s.is(Blocks.BROWN_MUSHROOM_BLOCK) || s.is(Blocks.RED_MUSHROOM_BLOCK) || s.is(Blocks.MUSHROOM_STEM) || s.is(Blocks.OBSIDIAN)
                || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.SEAGRASS) || s.is(Blocks.KELP) || s.is(Blocks.KELP_PLANT) || s.is(Blocks.LILY_PAD)
                || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.BEE_NEST) || s.is(Blocks.MANGROVE_ROOTS) || s.is(Blocks.MUDDY_MANGROVE_ROOTS);
    }

    static void collectRequestedChunks(List<java.util.Map.Entry<ServerLevel, ChunkPos>> out) {
        if (job == null) return;
        for (ChunkPos cp : job.tickets) out.add(java.util.Map.entry(job.level, cp));
    }

    public static void clear() {
        if (job != null) job.release();
        job = null;
        failed.clear();
    }

    private static final class PathJob {
        final StoryDefinition story;
        final StoryPathSpec spec;
        final StoryPathSpec.Style style;
        final ServerLevel level;
        final RandomSource random;
        final List<int[]> route;
        final int[] heights;
        final boolean[] bridge;
        final Set<BlockPos> placedRails = new HashSet<>();
        int next;
        int prevY = Integer.MIN_VALUE;
        final List<ChunkPos> tickets = new ArrayList<>();
        boolean loading;
        final long started = System.currentTimeMillis();
        final List<net.minecraft.world.level.levelgen.structure.BoundingBox> obstacles = new ArrayList<>();
        final Set<Block> roadBlocks = new HashSet<>();
        double trimFrom, trimTo;
        int skippedCells;

        PathJob(MinecraftServer server, StoryDefinition story, StoryPathSpec spec, StoryPathSpec.Style style, ServerLevel level, BlockPos from, BlockPos to) {
            this.story = story;
            this.spec = spec;
            this.style = style;
            this.level = level;
            this.random = RandomSource.create(spec.seed);
            var boxes = StoryLocations.footprints(server, story, level.dimension());
            var fromBox = boxes.remove(base(spec.from));
            var toBox = boxes.remove(base(spec.to));
            obstacles.addAll(boxes.values());
            this.trimFrom = Math.max(spec.trimFrom, fromBox == null ? 0 : exitDistance(fromBox, from, to) + 3);
            this.trimTo = Math.max(spec.trimTo, toBox == null ? 0 : exitDistance(toBox, to, from) + 3);
            for (StoryPathSpec.Style st : story.pathStyles().values()) collectRoadBlocks(st);
            collectRoadBlocks(style);
            this.route = route(from, to);
            this.heights = new int[route.size()];
            this.bridge = new boolean[route.size()];
            java.util.Arrays.fill(heights, Integer.MIN_VALUE);
        }

        private void collectRoadBlocks(@Nullable StoryPathSpec.Style st) {
            if (st == null) return;
            for (BlockState b : st.blocks.states()) roadBlocks.add(b.getBlock());
            if (st.edge != null) for (BlockState b : st.edge.states()) roadBlocks.add(b.getBlock());
            if (st.deck != null) for (BlockState b : st.deck.states()) roadBlocks.add(b.getBlock());
            roadBlocks.add(st.foundation.getBlock());
            if (st.rail != null) roadBlocks.add(st.rail.getBlock());
            if (st.support != null) roadBlocks.add(st.support.getBlock());
        }

        private static double exitDistance(net.minecraft.world.level.levelgen.structure.BoundingBox box, BlockPos c, BlockPos toward) {
            double dx = toward.getX() - c.getX(), dz = toward.getZ() - c.getZ();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1) return 0;
            double ux = dx / len, uz = dz / len;
            double tx = ux > 1e-6 ? (box.maxX() + 1 - c.getX()) / ux : ux < -1e-6 ? (box.minX() - c.getX()) / ux : Double.MAX_VALUE;
            double tz = uz > 1e-6 ? (box.maxZ() + 1 - c.getZ()) / uz : uz < -1e-6 ? (box.minZ() - c.getZ()) / uz : Double.MAX_VALUE;
            return Math.max(0, Math.min(tx, tz));
        }

        private List<int[]> route(BlockPos from, BlockPos to) {
            double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
            double len = Math.sqrt(dx * dx + dz * dz);
            List<int[]> out = new ArrayList<>();
            if (len < 1) return out;
            double ux = dx / len, uz = dz / len;
            double sx = from.getX() + ux * trimFrom, sz = from.getZ() + uz * trimFrom;
            double l = len - trimFrom - trimTo;
            if (l <= 2) return out;
            double px = -uz, pz = ux;
            double phase1 = random.nextDouble() * Math.PI * 2, phase2 = random.nextDouble() * Math.PI * 2;
            int steps = (int) Math.ceil(l * 2);
            double[] along = new double[steps + 1], lateral = new double[steps + 1];
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                double d = t * l;
                along[i] = d;
                lateral[i] = style.wiggle * Math.sin(Math.PI * t)
                        * (0.65 * Math.sin(2 * Math.PI * d / style.wavelength + phase1) + 0.35 * Math.sin(2 * Math.PI * d / (style.wavelength * 0.37) + phase2));
            }
            detour(sx, sz, ux, uz, px, pz, along, lateral);
            int lx = Integer.MIN_VALUE, lz = Integer.MIN_VALUE;
            double prevX = Double.NaN, prevZ = Double.NaN;
            for (int i = 0; i <= steps; i++) {
                double cx = sx + ux * along[i] + px * lateral[i], cz = sz + uz * along[i] + pz * lateral[i];
                // Sub-steps, so a sharp bend (around a building) never leaves a gap.
                int sub = Double.isNaN(prevX) ? 1 : Math.max(1, (int) Math.ceil(Math.max(Math.abs(cx - prevX), Math.abs(cz - prevZ)) * 2));
                for (int k = 1; k <= sub; k++) {
                    double fx = Double.isNaN(prevX) ? cx : prevX + (cx - prevX) * k / sub;
                    double fz = Double.isNaN(prevZ) ? cz : prevZ + (cz - prevZ) * k / sub;
                    int x = (int) Math.floor(fx), z = (int) Math.floor(fz);
                    if (x == lx && z == lz) continue;
                    if (lx != Integer.MIN_VALUE && x != lx && z != lz) out.add(new int[]{x, lz}); // keep it 4-connected
                    out.add(new int[]{x, z});
                    lx = x;
                    lz = z;
                }
                prevX = cx;
                prevZ = cz;
            }
            return out;
        }

        private void detour(double sx, double sz, double ux, double uz, double px, double pz, double[] along, double[] lateral) {
            if (obstacles.isEmpty()) return;
            int n = along.length;
            double clearance = style.width / 2.0 + 4;
            double[] need = new double[n];
            for (var box : obstacles) {
                double x0 = box.minX() - clearance, x1 = box.maxX() + 1 + clearance, z0 = box.minZ() - clearance, z1 = box.maxZ() + 1 + clearance;
                double cx = (x0 + x1) / 2, cz = (z0 + z1) / 2;
                double centreSide = (cx - sx) * px + (cz - sz) * pz;
                double dir = centreSide >= 0 ? -1 : 1;
                for (int i = 0; i < n; i++) {
                    double x = sx + ux * along[i] + px * lateral[i], z = sz + uz * along[i] + pz * lateral[i];
                    if (x < x0 || x > x1 || z < z0 || z > z1) continue;
                    double vx = px * dir, vz = pz * dir;
                    double tx = vx > 1e-6 ? (x1 - x) / vx : vx < -1e-6 ? (x0 - x) / vx : Double.MAX_VALUE;
                    double tz = vz > 1e-6 ? (z1 - z) / vz : vz < -1e-6 ? (z0 - z) / vz : Double.MAX_VALUE;
                    double move = Math.min(tx, tz) + 1;
                    if (Math.abs(move) > Math.abs(need[i])) need[i] = move * dir;
                }
            }
            double[] eased = new double[n];
            for (int j = 0; j < n; j++) {
                if (need[j] == 0) continue;
                double ramp = Math.max(12, Math.abs(need[j]) * 1.5);
                for (int i = 0; i < n; i++) {
                    double w = 1 - Math.abs(along[i] - along[j]) / ramp;
                    if (w <= 0) continue;
                    double v = need[j] * (w * w * (3 - 2 * w));
                    if (Math.abs(v) > Math.abs(eased[i])) eased[i] = v;
                }
            }
            for (int i = 0; i < n; i++) lateral[i] += eased[i];
        }

        private boolean builtUp(int x, int y, int z) {
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, y - 1, z);
            for (int yy = y - 1; yy <= y + style.clearHeight + 1; yy++) {
                pos.setY(yy);
                if (!isNatural(level.getBlockState(pos), roadBlocks)) return true;
            }
            return false;
        }

        boolean tick(StorySavedData data) {
            if (next >= route.size()) {
                finish(data);
                return true;
            }
            if (!loading) {
                // Ask for every chunk along the whole road at once: they generate in parallel instead of one
                // segment after another, and segments are built as soon as theirs are ready.
                requestChunks(0, route.size());
                loading = true;
                return false;
            }
            int end = Math.min(route.size(), next + SEGMENT);
            for (ChunkPos cp : chunksFor(next, Math.min(route.size(), end + LOOKAHEAD))) {
                if (level.getChunkSource().getChunkNow(cp.x, cp.z) == null) return false;
            }
            long deadline = System.nanoTime() + (StoryPreparation.isActive() ? 25_000_000L : BUDGET_NANOS);
            while (next < end) {
                buildStep(next++);
                if (System.nanoTime() > deadline) return false;
            }
            return false;
        }

        private List<ChunkPos> chunksFor(int from, int to) {
            Set<Long> seen = new HashSet<>();
            List<ChunkPos> out = new ArrayList<>();
            int reach = style.width / 2 + 4;
            for (int i = from; i < to; i++) {
                int[] p = route.get(i);
                for (int ox = -reach; ox <= reach; ox += reach) {
                    for (int oz = -reach; oz <= reach; oz += reach) {
                        ChunkPos cp = new ChunkPos((p[0] + ox) >> 4, (p[1] + oz) >> 4);
                        if (seen.add(cp.toLong())) out.add(cp);
                    }
                }
            }
            return out;
        }

        private void requestChunks(int from, int to) {
            release();
            for (ChunkPos cp : chunksFor(from, to)) {
                tickets.add(cp);
                level.getChunkSource().addRegionTicket(TICKET, cp, 0, cp);
            }
        }

        void release() {
            for (ChunkPos cp : tickets) level.getChunkSource().removeRegionTicket(TICKET, cp, 0, cp);
            tickets.clear();
        }

        private int ground(int x, int z) {
            var chunk = level.getChunk(x >> 4, z >> 4);
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, y - 1, z);
            for (int k = 0; k < 40; k++) {
                BlockState s = chunk.getBlockState(pos);
                if (!s.isAir() && s.getFluidState().isEmpty() && !s.canBeReplaced() && !s.is(BlockTags.LOGS) && !s.is(BlockTags.LEAVES)
                        && isNatural(s, roadBlocks)) {
                    return pos.getY() + 1;
                }
                if (!s.getFluidState().isEmpty()) return pos.getY() + 1;
                pos.move(0, -1, 0);
            }
            return y;
        }

        private boolean water(int x, int y, int z) {
            return !level.getBlockState(new BlockPos(x, y, z)).getFluidState().isEmpty();
        }

        private int raw(int i) {
            if (heights[i] == Integer.MIN_VALUE) {
                int[] p = route.get(i);
                int g = ground(p[0], p[1]);
                bridge[i] = water(p[0], g, p[1]);
                heights[i] = bridge[i] ? g + 1 : g;
            }
            return heights[i];
        }

        private void buildStep(int i) {
            int[] p = route.get(i);
            int sum = 0, n = 0;
            for (int k = Math.max(0, i - 3); k <= Math.min(route.size() - 1, i + 3); k++) {
                sum += raw(k);
                n++;
            }
            int y = Math.round(sum / (float) n);
            if (bridge[i]) y = Math.max(y, raw(i));
            if (prevY != Integer.MIN_VALUE) y = Math.max(prevY - 1, Math.min(prevY + 1, y));
            prevY = y;

            double half = style.width / 2.0;
            int r = (int) Math.ceil(half) + 1;
            for (int ox = -r; ox <= r; ox++) {
                for (int oz = -r; oz <= r; oz++) {
                    double d = Math.sqrt(ox * ox + oz * oz);
                    int x = p[0] + ox, z = p[1] + oz;
                    if (d <= half) placeRoad(x, y, z, bridge[i]);
                    else if (d <= half + 1) placeEdge(x, y, z, bridge[i]);
                }
            }
            if (bridge[i] && style.support != null && i % 4 == 0) support(p[0], y - 1, p[1]);
            if (style.lamps != null && i > 0 && i % style.lamps.spacing() == 0) lamp(i, y);
            for (StoryPathSpec.Feature f : style.features) {
                if (i > 0 && i % f.spacing() == f.spacing() / 2 && random.nextDouble() < f.chance()) feature(f, i, y);
            }
        }

        private void placeRoad(int x, int y, int z, boolean onBridge) {
            if (builtUp(x, y, z)) {
                skippedCells++;
                return;
            }
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, y, z);
            BlockState current = level.getBlockState(pos);
            boolean overWater = onBridge || !current.getFluidState().isEmpty() || water(x, y - 1, z);
            BlockState block = overWater && style.deck != null ? style.deck.pick(random) : style.blocks.pick(random);
            boolean replacingRail = style.rail != null && current.is(style.rail.getBlock());
            level.setBlock(pos, block, replacingRail ? Block.UPDATE_CLIENTS : FLAGS);
            if (replacingRail) placedRails.remove(pos);
            int terrain = ground(x, z);
            for (int yy = y + 1; yy <= y + style.clearHeight; yy++) {
                pos.setY(yy);
                BlockState s = level.getBlockState(pos);
                if (s.isAir()) continue;
                boolean soft = s.canBeReplaced() || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(BlockTags.FLOWERS)
                        || !s.getFluidState().isEmpty();
                if (soft || terrain - y <= style.maxCut) {
                    boolean isRail = style.rail != null && s.is(style.rail.getBlock());
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), isRail ? Block.UPDATE_CLIENTS : FLAGS);
                    if (isRail) placedRails.remove(pos);
                }
            }
            if (overWater) return; // bridges stand on their supports
            for (int yy = y - 1; yy >= y - 6; yy--) {
                pos.setY(yy);
                BlockState s = level.getBlockState(pos);
                if (!(s.isAir() || s.canBeReplaced())) break;
                level.setBlock(pos, style.foundation, FLAGS);
            }
        }

        private void placeEdge(int x, int y, int z, boolean onBridge) {
            if (builtUp(x, y, z)) return;
            BlockPos pos = new BlockPos(x, y, z);
            if (onBridge || !level.getBlockState(pos).getFluidState().isEmpty() || water(x, y - 1, z)) {
                if (style.rail != null && !level.getBlockState(pos).isSolid()) {
                    level.setBlock(pos, style.deck != null ? style.deck.pick(random) : style.blocks.pick(random), FLAGS);
                    BlockPos railPos = pos.above();
                    level.setBlock(railPos, style.rail, Block.UPDATE_ALL);
                    placedRails.add(railPos);
                }
                return;
            }
            if (style.edge == null) return;
            int g = ground(x, z) - 1;
            if (Math.abs(g - y) > 1) return;
            BlockPos at = new BlockPos(x, g, z);
            BlockState s = level.getBlockState(at);
            if (s.isAir() || !s.getFluidState().isEmpty()) return;
            level.setBlock(at, style.edge.pick(random), FLAGS);
            BlockState above = level.getBlockState(at.above());
            if (above.canBeReplaced() && !above.isAir() && above.getFluidState().isEmpty()) level.setBlock(at.above(), Blocks.AIR.defaultBlockState(), FLAGS);
        }

        private void support(int x, int y, int z) {
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, y, z);
            for (int k = 0; k < 40; k++) {
                BlockState s = level.getBlockState(pos);
                if (!(s.isAir() || s.canBeReplaced() || !s.getFluidState().isEmpty())) break;
                level.setBlock(pos, style.support, FLAGS);
                pos.move(0, -1, 0);
            }
        }

        private double[] side(int i) {
            int[] a = route.get(Math.max(0, i - 3)), b = route.get(Math.min(route.size() - 1, i + 3));
            double dx = b[0] - a[0], dz = b[1] - a[1];
            double len = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz));
            return new double[]{-dz / len, dx / len};
        }

        private void lamp(int i, int pathY) {
            int[] p = route.get(i);
            double[] s = side(i);
            double sign = (i / style.lamps.spacing()) % 2 == 0 ? 1 : -1;
            double off = style.width / 2.0 + 1.5;
            int x = (int) Math.floor(p[0] + s[0] * off * sign + 0.5), z = (int) Math.floor(p[1] + s[1] * off * sign + 0.5);
            int g = ground(x, z);
            if (water(x, g - 1, z) || Math.abs(g - (pathY + 1)) > 2 || builtUp(x, g, z)) return;
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, g, z);
            for (int h = 0; h < style.lamps.height(); h++) {
                level.setBlock(pos, style.lamps.post(), Block.UPDATE_ALL);
                pos.move(0, 1, 0);
            }
            level.setBlock(pos, style.lamps.top(), Block.UPDATE_ALL);
        }

        private void feature(StoryPathSpec.Feature f, int i, int pathY) {
            StructureTemplate template = level.getStructureManager().get(f.structure()).orElse(null);
            if (template == null) return;
            int[] p = route.get(i);
            double[] s = side(i);
            double sign = random.nextBoolean() ? 1 : -1;
            Vec3i size = template.getSize();
            double off = style.width / 2.0 + f.offset() + Math.max(size.getX(), size.getZ()) / 2.0;
            int cx = (int) Math.floor(p[0] + s[0] * off * sign), cz = (int) Math.floor(p[1] + s[1] * off * sign);
            // Face the path: the template's front (north, -z) should point back towards the road.
            double fx = -s[0] * sign, fz = -s[1] * sign;
            Rotation rotation = Math.abs(fx) > Math.abs(fz) ? (fx > 0 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90)
                    : (fz > 0 ? Rotation.CLOCKWISE_180 : Rotation.NONE);
            BlockPos pivot = new BlockPos(size.getX() / 2, 0, size.getZ() / 2);
            int floor = ground(cx, cz);
            if (water(cx, floor, cz)) return;
            BlockPos origin = new BlockPos(cx - pivot.getX(), floor + 1 - f.groundLevel(), cz - pivot.getZ());
            StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation).setRotationPivot(pivot)
                    .setLiquidSettings(net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings.IGNORE_WATERLOGGING)
                    .addProcessor(BlockIgnoreProcessor.STRUCTURE_BLOCK);
            var box = template.getBoundingBox(settings, origin);
            var keepOut = box.inflatedBy(3);
            for (var o : obstacles) if (o.intersects(keepOut)) return;
            for (int x = box.minX(); x <= box.maxX(); x += 2) {
                for (int z = box.minZ(); z <= box.maxZ(); z += 2) {
                    if (builtUp(x, ground(x, z), z)) return;
                }
            }
            if (f.blend()) {
                int margin = Math.max(0, Math.min(f.blendMargin(), (int) Math.floor(f.offset()) - 1));
                int x0 = box.minX() - margin, x1 = box.maxX() + margin, z0 = box.minZ() - margin, z1 = box.maxZ() + margin;
                StoryTerrainBlend.Column[][] natural = new StoryTerrainBlend.Column[x1 - x0 + 1][z1 - z0 + 1];
                for (int x = x0; x <= x1; x++) {
                    for (int z = z0; z <= z1; z++) natural[x - x0][z - z0] = StoryTerrainBlend.sample(level, x, z);
                }
                for (int x = x0; x <= x1; x++) {
                    for (int z = z0; z <= z1; z++) {
                        StoryTerrainBlend.shape(level, box, x, z, floor, margin, natural[x - x0][z - z0], style.foundation);
                    }
                }
                template.placeInWorld(level, origin, origin, settings, random, Block.UPDATE_CLIENTS);
                for (int x = box.minX(); x <= box.maxX(); x++) {
                    for (int z = box.minZ(); z <= box.maxZ(); z++) {
                        StoryTerrainBlend.dress(level, box, x, z, floor, natural[x - x0][z - z0], random);
                    }
                }
                return;
            }
            for (int x = box.minX(); x <= box.maxX(); x++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    for (int y = floor + 1; y <= box.maxY() + 3; y++) {
                        BlockPos at = new BlockPos(x, y, z);
                        if (!level.getBlockState(at).isAir()) level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
                    }
                    for (int y = floor; y >= floor - 5; y--) {
                        BlockPos at = new BlockPos(x, y, z);
                        BlockState st = level.getBlockState(at);
                        if (!(st.isAir() || st.canBeReplaced() || !st.getFluidState().isEmpty())) break;
                        level.setBlock(at, style.foundation, FLAGS);
                    }
                }
            }
            template.placeInWorld(level, origin, origin, settings, random, Block.UPDATE_CLIENTS);
        }

        private void connectRailCorners() {
            if (style.rail == null || placedRails.isEmpty()) return;
            List<BlockPos> existing = new ArrayList<>(placedRails);
            Set<BlockPos> corners = new HashSet<>();
            for (BlockPos pos : existing) {
                if (!level.getBlockState(pos).is(style.rail.getBlock())) continue;
                for (int dz = -1; dz <= 1; dz += 2) {
                    BlockPos diag = pos.offset(1, 0, dz);
                    if (!placedRails.contains(diag) || !level.getBlockState(diag).is(style.rail.getBlock())) continue;
                    BlockPos c1 = pos.offset(1, 0, 0);
                    BlockPos c2 = pos.offset(0, 0, dz);
                    if (isRailOrConnected(c1) || isRailOrConnected(c2) || corners.contains(c1) || corners.contains(c2)) continue;
                    BlockPos corner = canPlaceCornerRail(c1) ? c1 : canPlaceCornerRail(c2) ? c2 : null;
                    if (corner != null) corners.add(corner);
                }
            }
            for (BlockPos corner : corners) {
                level.setBlock(corner, style.rail, Block.UPDATE_ALL);
                placedRails.add(corner);
            }
        }

        private boolean isRailOrConnected(BlockPos pos) {
            if (placedRails.contains(pos)) return true;
            BlockState s = level.getBlockState(pos);
            return (style.rail != null && s.is(style.rail.getBlock())) || s.isSolid();
        }

        private boolean canPlaceCornerRail(BlockPos pos) {
            if (!level.getBlockState(pos).isAir()) return false;
            BlockPos below = pos.below();
            return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
        }

        private void refreshRails() {
            if (style.rail == null || placedRails.isEmpty()) return;
            connectRailCorners();
            for (BlockPos pos : placedRails) {
                BlockState current = level.getBlockState(pos);
                if (!current.is(style.rail.getBlock())) continue;
                BlockState shaped = Block.updateFromNeighbourShapes(current, level, pos);
                if (shaped != current) level.setBlock(pos, shaped, FLAGS);
            }
            placedRails.clear();
        }

        private void finish(StorySavedData data) {
            refreshRails();
            release();
            data.setPathDone(story.id().toString(), spec.id, true);
            int stride = Math.max(1, route.size() / 160);
            int n = (route.size() + stride - 1) / stride + 1;
            int[] line = new int[n * 2];
            int k = 0;
            for (int i = 0; i < route.size(); i += stride) {
                line[k++] = route.get(i)[0];
                line[k++] = route.get(i)[1];
            }
            int[] last = route.get(route.size() - 1);
            line[k++] = last[0];
            line[k++] = last[1];
            data.setPathLine(story.id().toString(), spec.id, java.util.Arrays.copyOf(line, k));
            LOTMCraft.LOGGER.info("[Story] Path '{}' finished in {} ms{}", spec.id, System.currentTimeMillis() - started,
                    skippedCells > 0 ? " (left " + skippedCells + " cell(s) alone where something is built)" : "");
        }
    }
}
