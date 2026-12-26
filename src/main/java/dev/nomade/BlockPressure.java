package dev.nomade;

import com.hypixel.hytale.builtin.crafting.component.BenchBlock;
import com.hypixel.hytale.builtin.crafting.component.ProcessingBenchBlock;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.fluid.Fluid;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class BlockPressure {
    enum Kind { AIR, WATER, LAVA }
    enum Target { COMMON, CHEST, BENCH }

    record Cell(int x, int y, int z) {
        static Cell at(Vector3dc point) {
            return new Cell((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()));
        }

        boolean inRange(Vector3dc position, int radius) {
            double dx = x + .5 - position.x(), dy = y + .5 - position.y(), dz = z + .5 - position.z();
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }
    }

    private static final Kind[] KINDS = Kind.values();
    private static final Target[] TARGETS = Target.values();

    private BlockPressure() {}

    static double[] contribution(NomadeConfig.Blocks config, double distance, boolean[] due) {
        var chances = new double[KINDS.length * TARGETS.length];
        var conversions = config.conversions();
        double chest = config.chestBias().at(distance), bench = config.workbenchBias().at(distance);
        for (int i = 0; i < KINDS.length; i++) {
            if (!due[i]) continue;
            var conversion = conversions.get(i);
            chances[index(i, Target.COMMON)] = conversion.chance(distance, 1);
            chances[index(i, Target.CHEST)] = conversion.chance(distance, chest);
            chances[index(i, Target.BENCH)] = conversion.chance(distance, bench);
        }
        return chances;
    }

    static int index(int kind, Target target) { return kind * TARGETS.length + target.ordinal(); }

    private static void add(double[] total, double[] chances) {
        for (int i = 0; i < total.length; i++) total[i] = Math.min(1, total[i] + chances[i]);
    }

    static double[] at(NomadeConfig.Blocks config, List<Expedition.Participant> players, Cell cell) {
        var total = new double[KINDS.length * TARGETS.length];
        for (var player : players) {
            if (cell.inRange(player.position(), config.radius())) {
                add(total, contribution(config, player.outside(), new boolean[] {true, true, true}));
            }
        }
        return total;
    }

    static void apply(World world, NomadeConfig.Blocks config, List<Expedition.Participant> players, boolean[] due) {
        var affected = new HashMap<Cell, double[]>();
        int radius = config.radius();
        for (var player : players) {
            if (player.outside() <= 0) continue;
            var contribution = contribution(config, player.outside(), due);
            var center = Cell.at(player.position());
            for (int x = center.x - radius; x <= center.x + radius; x++) {
                for (int y = center.y - radius; y <= center.y + radius; y++) {
                    for (int z = center.z - radius; z <= center.z + radius; z++) {
                        var cell = new Cell(x, y, z);
                        if (cell.inRange(player.position(), radius)) {
                            add(affected.computeIfAbsent(cell, unused -> new double[contribution.length]), contribution);
                        }
                    }
                }
            }
        }
        var random = ThreadLocalRandom.current();
        for (var entry : affected.entrySet()) {
            var chances = entry.getValue();
            int candidates = 0;
            double[] draws = {1, 1, 1};
            for (int i = 0; i < KINDS.length; i++) {
                if (!due[i]) continue;
                draws[i] = random.nextDouble();
                if (draws[i] < Math.max(chances[index(i, Target.COMMON)],
                    Math.max(chances[index(i, Target.CHEST)], chances[index(i, Target.BENCH)]))) candidates++;
            }
            if (candidates == 0) continue;
            var block = entry.getKey();
            var type = typeAt(world, block);
            if (type == null || type.getMaterial() != BlockMaterial.Solid) continue;
            var category = category(type);
            int selected = -1;
            int successes = 0;
            for (int i = 0; i < KINDS.length; i++) {
                if (draws[i] < chances[index(i, category)] && random.nextInt(++successes) == 0) selected = i;
            }
            if (selected >= 0) convert(world, block, KINDS[selected]);
        }
    }

    private static Target category(BlockType type) {
        if (isChest(type)) return Target.CHEST;
        if (type.getBench() != null) return Target.BENCH;
        return Target.COMMON;
    }

    static boolean isChest(BlockType type) {
        return type.getId().contains("_Chest");
    }

    static boolean convert(World world, Cell block, Kind kind) {
        var chunks = world.getChunkStore();
        var store = chunks.getStore();
        var section = chunks.getChunkSectionReferenceAtBlock(block.x, block.y, block.z);
        if (section == null || !section.isValid()) return false;
        var blocks = store.getComponent(section, BlockSection.getComponentType());
        if (blocks == null || blocks.getFiller(block.x, block.y, block.z) != 0) return false;
        if (!canConvert(world, block, section, blocks.get(block.x, block.y, block.z))) return false;
        Fluid fluid = switch (kind) {
            case AIR -> Fluid.EMPTY;
            case WATER -> Fluid.getAssetMap().getAsset("Water_Source");
            case LAVA -> Fluid.getAssetMap().getAsset("Lava_Source");
        };
        if (fluid == null || !BlockOperations.setBlock(chunks, section, block.x, block.y, block.z, 0,
            BlockType.EMPTY, 0, 0, 0)) return false;
        var fluids = store.getComponent(section, FluidSection.getComponentType());
        if (fluid != Fluid.EMPTY && fluids == null) fluids = store.ensureAndGetComponent(section, FluidSection.getComponentType());
        if (fluids != null && fluids.setFluid(block.x, block.y, block.z, fluid,
            (byte) (fluid == Fluid.EMPTY ? 0 : fluid.getMaxFluidLevel()))) {
            store.getComponent(section, ChunkSection.getComponentType()).markNeedsSaving();
        }
        return true;
    }

    private static boolean canConvert(World world, Cell block, Ref<ChunkStore> section, int blockId) {
        var type = BlockType.getAssetMap().getAsset(blockId);
        if (type == null || type.getMaterial() != BlockMaterial.Solid) return false;
        var store = world.getChunkStore().getStore();
        var components = store.getComponent(section, BlockComponentSection.getComponentType());
        int index = ChunkUtil.indexBlock(block.x, block.y, block.z);
        var ref = components == null ? null : components.getBlockReference(index);
        if (ref == null || !ref.isValid()) {
            return type.getBlockEntity() == null && (components == null || !components.hasBlockComponents(index));
        }
        var container = store.getComponent(ref, ItemContainerBlock.getComponentType());
        if (container != null && (container.getItemContainer() == null || !container.getItemContainer().isEmpty())) return false;
        var bench = store.getComponent(ref, BenchBlock.getComponentType());
        if (bench != null && ((bench.getUpgradeItems() != null && bench.getUpgradeItems().length > 0)
            || !bench.getWindows().isEmpty())) return false;
        var processing = store.getComponent(ref, ProcessingBenchBlock.getComponentType());
        if (processing != null && (processing.isActive() || processing.getItemContainer() == null
            || !processing.getItemContainer().isEmpty())) return false;

        // Other block entities may hold items through components the mod cannot inspect.
        return container != null || bench != null;
    }

    private static BlockType typeAt(World world, Cell cell) {
        var chunks = world.getChunkStore();
        var section = chunks.getChunkSectionReferenceAtBlock(cell.x, cell.y, cell.z);
        if (section == null || !section.isValid()) return null;
        var blocks = chunks.getStore().getComponent(section, BlockSection.getComponentType());
        return blocks == null ? null : BlockType.getAssetMap().getAsset(blocks.get(cell.x, cell.y, cell.z));
    }

    static Vector3d findGround(World world, int x, int y, int z, int vertical) {
        for (int delta = 0; delta <= vertical; delta++) {
            if (isGround(world, x, y + delta, z)) return new Vector3d(x + .5, y + delta, z + .5);
            if (delta > 0 && isGround(world, x, y - delta, z)) return new Vector3d(x + .5, y - delta, z + .5);
        }
        return null;
    }

    private static boolean isGround(World world, int x, int y, int z) {
        var chunks = world.getChunkStore();
        var store = chunks.getStore();
        for (int height = y - 1; height <= y + 1; height++) {
            var section = chunks.getChunkSectionReferenceAtBlock(x, height, z);
            if (section == null || !section.isValid()) return false;
            var blocks = store.getComponent(section, BlockSection.getComponentType());
            var fluid = store.getComponent(section, FluidSection.getComponentType());
            if (blocks == null || fluid != null && fluid.getFluidId(x, height, z) != 0) return false;
            int block = blocks.get(x, height, z);
            if (height >= y) {
                if (block != 0) return false;
            } else {
                var type = BlockType.getAssetMap().getAsset(block);
                if (type == null || type.getMaterial() != BlockMaterial.Solid) return false;
                var boxes = BlockBoundingBoxes.getAssetMap().getAsset(type.getHitboxTypeIndex());
                if (boxes == null || !boxes.get(blocks.getRotationIndex(x, height, z)).containsPosition(.5, .99, .5)) return false;
            }
        }
        return true;
    }
}
