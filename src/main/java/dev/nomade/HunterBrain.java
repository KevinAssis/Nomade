package dev.nomade;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.interaction.BlockHarvestUtils;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.entity.damage.DamageDataComponent;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.combat.ActionAttack;
import com.hypixel.hytale.server.npc.corecomponents.combat.builders.BuilderActionAttack;
import com.hypixel.hytale.server.npc.corecomponents.movement.BodyMotionMaintainDistance;
import com.hypixel.hytale.server.npc.corecomponents.movement.builders.BuilderBodyMotionMaintainDistance;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.movement.Steering;
import com.hypixel.hytale.server.npc.role.support.MarkedEntitySupport;
import com.hypixel.hytale.server.npc.role.support.PositionCache;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

// Combat states and ranged/melee transitions adapted from PvPArena's IslandHunters.
final class HunterBrain {
    private enum Mode {
        IDLE(null), BOW("NomadeHunterBow"), SWORD("NomadeHunterSword"), DAGGERS("NomadeHunterDaggers"),
        SWORD_GUARD("NomadeHunterSwordGuard"), SHIELD_GUARD("NomadeHunterShieldGuard");

        final String slot;
        Mode(String slot) { this.slot = slot; }
        boolean melee() { return this != IDLE && this != BOW; }
        boolean guarding() { return this == SWORD_GUARD || this == SHIELD_GUARD; }
    }

    private Mode mode = Mode.IDLE;
    private Ref<EntityStore> combatTarget;
    private Vector3d lastSeen;
    private Vector3d patrol;
    private double nextThink;
    private double guardWait = 1.5;
    private double guardUntil;
    private double lostFor;
    private double patrolFor;
    private boolean raisedGuard;
    private Ref<EntityStore> tracked;
    private double trackingFor;
    private double nextTracking;
    private double nextBreak;
    private record Target(Ref<EntityStore> ref, boolean visible, double pressure) {}

    void tick(double dt, Ref<EntityStore> actor, Vector3dc position, Expedition active, CommandBuffer<EntityStore> buffer,
              double cadence, double vision) {
        nextThink -= dt * cadence;
        lostFor += dt;
        patrolFor -= dt;
        guardWait -= dt * cadence;
        guardUntil -= dt;
        trackingFor -= dt;
        nextTracking -= dt;
        nextBreak -= dt;
        if (nextThink > 0) return;
        var marked = MarkedEntitySupport.get(actor, buffer);
        var sight = PositionCache.get(actor, buffer);
        if (marked == null || sight == null) return;

        var selection = selectTarget(actor, position, sight, active, buffer, vision);
        var target = selection == null ? null : selection.ref;
        Vector3dc goal = null;
        double distance = Double.POSITIVE_INFINITY;
        if (target != null) {
            var observed = buffer.getComponent(target, TransformComponent.getComponentType()).getPosition();
            distance = position.distance(observed);
            goal = new Vector3d(observed);
            if (!selection.visible) {
                tryBreak(actor, position, observed, selection.pressure, active, buffer);
            }
            if (selection.visible && lastSeen != null && target.equals(combatTarget) && lostFor > .04 && lostFor < .8) {
                var lead = new Vector3d(observed).sub(lastSeen).div(lostFor);
                if (lead.lengthSquared() < 100) {
                    var ahead = new Vector3d(observed).fma(.45, lead);
                    var reachable = BlockPressure.findGround(active.world, (int) Math.floor(ahead.x),
                        (int) Math.floor(observed.y()), (int) Math.floor(ahead.z), 1);
                    if (reachable != null) goal = reachable;
                }
            }
            lastSeen = new Vector3d(observed);
            lostFor = 0;
            patrolFor = 0;
        } else if (lastSeen != null && lostFor < 12 && position.distanceSquared(lastSeen) > 4) {
            goal = lastSeen;
        } else {
            if (patrolFor <= 0 || patrol == null || position.distanceSquared(patrol) < 4) {
                patrol = patrol(active, position);
                patrolFor = 7;
            }
            goal = patrol;
        }
        updateCombat(actor, buffer, marked, selection != null && selection.visible ? target : null,
            selection != null && selection.visible ? distance : Double.POSITIVE_INFINITY);
        nextThink = target == null ? .52 : .16;
        marked.getStoredPosition(0).set(goal == null ? position : goal);
    }

    void clear(Ref<EntityStore> actor, Vector3dc position, CommandBuffer<EntityStore> buffer) {
        var marked = MarkedEntitySupport.get(actor, buffer);
        tracked = null;
        trackingFor = 0;
        if (marked == null) return;
        updateCombat(actor, buffer, marked, null, Double.POSITIVE_INFINITY);
        marked.getStoredPosition(0).set(position);
    }

    static boolean valid(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor) {
        if (ref == null || !ref.isValid() || !PositionCache.IS_VALID_PLAYER.test(ref, accessor)
            || accessor.getComponent(ref, DeathComponent.getComponentType()) != null) return false;
        var player = accessor.getComponent(ref, Player.getComponentType());
        return player != null && player.getGameMode() == GameMode.Adventure;
    }

    private Target selectTarget(Ref<EntityStore> actor, Vector3dc position, PositionCache sight,
                                Expedition active, CommandBuffer<EntityStore> buffer, double vision) {
        double best = Double.POSITIVE_INFINITY;
        Target visible = null;
        Target hidden = null;
        double hiddenDistance = Double.POSITIVE_INFINITY;
        var pursuit = active.config.hunter().pursuit();
        for (var player : active.players()) {
            var ref = player.ref().getReference();
            if (!active.hunterEngages(player) || !valid(ref, buffer) || ref.getStore() != actor.getStore()) continue;
            var transform = buffer.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null) continue;
            double distance = position.distance(transform.getPosition());
            double cost = distance - (distance <= 4.4 ? 10 : 0) - (ref.equals(combatTarget) ? 2 : 0);
            if (distance <= CreatureVision.distance(32, vision) && cost < best && sight.hasLineOfSight(actor, ref, buffer)) {
                best = cost;
                visible = new Target(ref, true, -1);
            }
            double exposed = active.beacon().distance(transform.getPosition().x(), transform.getPosition().z());
            double pressure = pursuit.pressure(exposed, active.config.beacon());
            if (pursuit.coordinateChance(pressure) > 0 && distance <= Math.max(96, active.config.creatures().radius())
                && (distance < hiddenDistance || ref.equals(tracked) && trackingFor > 0)) {
                hiddenDistance = ref.equals(tracked) && trackingFor > 0 ? -1 : distance;
                hidden = new Target(ref, false, pressure);
            }
        }
        if (visible != null) return visible;
        if (hidden == null) return null;
        if (hidden.ref.equals(tracked) && trackingFor > 0) return hidden;
        if (nextTracking > 0) return null;
        nextTracking = 10;
        if (ThreadLocalRandom.current().nextDouble() >= pursuit.coordinateChance(hidden.pressure)) return null;
        tracked = hidden.ref;
        trackingFor = 10;
        return hidden;
    }

    private void tryBreak(Ref<EntityStore> actor, Vector3dc position, Vector3dc goal, double pressure,
                          Expedition active, CommandBuffer<EntityStore> buffer) {
        if (nextBreak > 0) return;
        nextBreak = 2;
        if (ThreadLocalRandom.current().nextDouble() >= active.config.hunter().pursuit().breakChance(pressure)) return;
        var direction = new Vector3d(goal).sub(position);
        double distance = direction.length();
        if (distance < .5) return;
        direction.div(distance);
        var grid = active.world.getChunkStore();
        var chunks = grid.getStore();
        var step = new Vector3d();
        for (double length = .5; length <= Math.min(3, distance); length += .25) {
            step.set(position).fma(length, direction).add(0, .9, 0);
            var cell = BlockPressure.Cell.at(step);
            var section = grid.getChunkSectionReferenceAtBlock(cell.x(), cell.y(), cell.z());
            if (section == null || !section.isValid()) return;
            var blocks = chunks.getComponent(section, BlockSection.getComponentType());
            if (blocks == null) return;
            var block = BlockType.getAssetMap().getAsset(blocks.get(cell.x(), cell.y(), cell.z()));
            if (block == null || block.getMaterial() != BlockMaterial.Solid) continue;
            if (blocks.getFiller(cell.x(), cell.y(), cell.z()) != 0 || block.getBlockEntity() != null
                || block.getGathering() == null || block.getGathering().getBreaking() == null
                || block.getBench() != null || BlockPressure.isChest(block)
                || nearBlockEntity(active, cell)) return;
            var config = active.config;
            buffer.run(entities -> {
                if (!actor.isValid() || active.plugin.config != config || !section.isValid()) return;
                var current = chunks.getComponent(section, BlockSection.getComponentType());
                if (current != null && current.get(cell.x(), cell.y(), cell.z()) == BlockType.getAssetMap().getIndex(block.getId())
                    && !nearBlockEntity(active, cell)) {
                    BlockHarvestUtils.performBlockBreak(actor, ItemStack.EMPTY, new Vector3i(cell.x(), cell.y(), cell.z()),
                        section, entities, chunks);
                }
            });
            return;
        }
    }

    private static boolean nearBlockEntity(Expedition active, BlockPressure.Cell cell) {
        var grid = active.world.getChunkStore();
        var store = grid.getStore();
        for (int x = cell.x() - 1; x <= cell.x() + 1; x++) {
            for (int y = cell.y() - 1; y <= cell.y() + 1; y++) {
                for (int z = cell.z() - 1; z <= cell.z() + 1; z++) {
                    var section = grid.getChunkSectionReferenceAtBlock(x, y, z);
                    if (section == null || !section.isValid()) return true;
                    var components = store.getComponent(section, BlockComponentSection.getComponentType());
                    if (components != null && components.hasBlockComponents(ChunkUtil.indexBlock(x, y, z))) return true;
                }
            }
        }
        return false;
    }

    private void updateCombat(Ref<EntityStore> actor, CommandBuffer<EntityStore> buffer, MarkedEntitySupport marked,
                              Ref<EntityStore> target, double distance) {
        var hotbar = buffer.getComponent(actor, InventoryComponent.Hotbar.getComponentType());
        var utility = buffer.getComponent(actor, InventoryComponent.Utility.getComponentType());
        var melee = HunterEquipment.itemAt(hotbar, (short) 0);
        var shield = HunterEquipment.itemAt(utility, (short) 0);
        boolean daggers = !ItemStack.isEmpty(melee) && melee.getItemId().startsWith("Weapon_Daggers_");
        boolean hasShield = !ItemStack.isEmpty(shield) && shield.getItemId().startsWith("Weapon_Shield_");
        Mode next = Mode.IDLE;
        if (distance < (mode.melee() ? 7 : 4.4)) {
            next = daggers ? Mode.DAGGERS : Mode.SWORD;
            if (!mode.melee()) guardWait = 1.4;
            if (mode.guarding()) {
                var damage = buffer.getComponent(actor, DamageDataComponent.getComponentType());
                boolean guarding = damage != null && damage.getCurrentWielding() != null;
                if ((raisedGuard && !guarding) || guardUntil <= 0 || distance >= 3.1) {
                    guardUntil = 0;
                    guardWait = ThreadLocalRandom.current().nextDouble(2.15, 3.35);
                }
                raisedGuard |= guarding;
            }
            if (distance < 3.1 && (hasShield || !daggers)) {
                if (!mode.guarding() && guardWait <= 0) {
                    guardUntil = 1.65;
                    raisedGuard = false;
                }
                if (guardUntil > 0) next = hasShield ? Mode.SHIELD_GUARD : Mode.SWORD_GUARD;
            }
        } else if (distance <= 19 && !ItemStack.isEmpty(HunterEquipment.itemAt(hotbar, (short) 1))) {
            next = Mode.BOW;
        }
        var nextTarget = next == Mode.IDLE ? null : target;
        if (mode == next && java.util.Objects.equals(combatTarget, nextTarget)) return;
        if (mode == Mode.BOW && next.melee()) {
            var interactions = buffer.getComponent(actor, InteractionModule.get().getInteractionManagerComponent());
            if (interactions != null) {
                for (var chain : List.copyOf(interactions.getChains().values())) {
                    if ("Outlander_Hunter_Bow_Shoot".equals(chain.getInitialRootInteraction().getId())) interactions.cancelChains(chain);
                }
            }
        }
        if (mode.slot != null) marked.setMarkedEntity(mode.slot, null);
        if (next.slot != null) marked.setMarkedEntity(next.slot, nextTarget);
        if (hotbar != null && next != Mode.IDLE) hotbar.setActiveSlot((byte) (next == Mode.BOW ? 1 : 0), actor, buffer);
        if (utility != null && hasShield) utility.setActiveSlot(next.melee() ? (byte) 0 : InventoryComponent.INACTIVE_SLOT_INDEX, actor, buffer);
        if (!next.melee()) guardUntil = 0;
        mode = next;
        combatTarget = nextTarget;
    }

    private static Vector3d patrol(Expedition active, Vector3dc pos) {
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < 8; i++) {
            int x = (int) Math.floor(pos.x()) + random.nextInt(-12, 13);
            int z = (int) Math.floor(pos.z()) + random.nextInt(-12, 13);
            var point = BlockPressure.findGround(active.world, x, (int) Math.floor(pos.y()), z, 4);
            if (point != null && point.distanceSquared(pos) > 9) return point;
        }
        return null;
    }

    private static double cadence(NomadePlugin plugin, Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor) {
        var state = accessor.getComponent(ref, plugin.stats);
        return state == null ? 1 : state.factors.cadence();
    }

    static final class AttackBuilder extends BuilderActionAttack {
        private final NomadePlugin plugin;
        AttackBuilder(NomadePlugin plugin) { this.plugin = plugin; }

        @Override public ActionAttack build(BuilderSupport support) {
            return new ActionAttack(this, support) {
                private double rate = 1;

                @Override
                public boolean execute(Ref<EntityStore> ref, ExecutionSupport execution, InfoProvider target,
                                       double dt, Store<EntityStore> store) {
                    rate = cadence(plugin, ref, store);
                    return super.execute(ref, execution, target, dt, store);
                }

                @Override protected double newAimingTime() { return super.newAimingTime() / rate; }
                @Override protected double newAttackPause() { return super.newAttackPause() / rate; }
            };
        }
    }

    static final class StrafingBuilder extends BuilderBodyMotionMaintainDistance {
        private final NomadePlugin plugin;
        StrafingBuilder(NomadePlugin plugin) { this.plugin = plugin; }

        @Override public BodyMotionMaintainDistance build(BuilderSupport support) {
            return new BodyMotionMaintainDistance(this, support) {
                private double rate = 1;

                @Override
                public boolean computeSteering(Ref<EntityStore> ref, ExecutionSupport execution, InfoProvider target,
                                               double dt, Steering steering, ComponentAccessor<EntityStore> accessor) {
                    rate = cadence(plugin, ref, accessor);
                    return super.computeSteering(ref, execution, target, dt, steering, accessor);
                }

                @Override protected boolean tickStrafingDelay(double dt) {
                    return super.tickStrafingDelay(pauseStrafing ? dt * rate : dt);
                }
            };
        }
    }
}
